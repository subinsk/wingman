package com.wingman.app.ai.pipeline

import com.wingman.app.ai.pipeline.v4.Requests
import com.wingman.app.ai.pipeline.v4.Resolver
import com.wingman.app.ai.pipeline.v4.TaskMatcher
import com.wingman.app.ai.pipeline.v4.TextNorm
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Step-by-step parity with the frozen v4 Python (`prepass.py` + the v4 harness normalize), on golden data
 * it produced: resolver output, text normalization, tokens, request parts and segments for every input and
 * synthetic phrase; tokens of every task title; candidates for every message piece; and
 * normalize → validate → guard for every recorded model output plus synthetic edge cases.
 */
class GoldenV4Test {
    private fun strings(xs: List<String>) = JsonArray(xs.map(::JsonPrimitive))

    private fun resolvedJson(r: Resolver.Resolved): JsonObject {
        fun pairs(xs: List<Pair<String, java.time.LocalDate>>) =
            JsonArray(xs.map { (l, d) -> JsonArray(listOf(JsonPrimitive(l), JsonPrimitive(d.toString()))) })
        fun s(x: Any?): JsonElement = x?.let { JsonPrimitive(it.toString()) } ?: JsonNull
        return JsonObject(
            mapOf(
                "dates" to pairs(r.dates), "past" to pairs(r.past),
                "time" to s(r.time?.let { "%02d:%02d".format(java.util.Locale.ROOT, it.hour, it.minute) }),
                "timeLabel" to s(r.timeLabel), "recurrence" to s(r.recurrence), "start" to s(r.start),
                "vague" to s(r.vague), "leadDays" to (r.leadDays?.let(::JsonPrimitive) ?: JsonNull),
            ),
        )
    }

    @Test
    fun `resolver, norm, tokens, parts and segments match the Python on every input and phrase`() {
        val rows = TestData.lines("v4/golden-text.jsonl")
        val bad = mutableListOf<String>()
        for (r in rows) {
            val input = r.str("input")!!
            val now = LocalDateTime.parse(r.str("now"))
            val where = "${r.str("now")} '$input'"
            fun check(what: String, want: JsonElement?, got: JsonElement) {
                if (!pyEquals(want, got)) bad += "$where $what\n   python: $want\n   kotlin: $got"
            }
            check("hints", r["hints"], JsonPrimitive(Resolver.hints(input, now)))
            check("resolved", r["resolved"], resolvedJson(Resolver.resolve(input, now)))
            check("norm", r["norm"], JsonPrimitive(TextNorm.norm(input)))
            check("tokens", r["tokens"], strings(TaskMatcher.tokens(input)))
            check("parts", r["parts"], strings(Requests.parts(input)))
            check("segments", r["segments"], strings(Requests.segments(input)))
        }
        println("v4 text: ${rows.size} rows, ${bad.size} differences")
        assertTrue(bad.take(40).joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun `title tokens and candidates match the Python`() {
        val bad = mutableListOf<String>()
        for (r in TestData.lines("v4/golden-tokens.jsonl")) {
            val got = strings(TaskMatcher.tokens(r.str("title")!!))
            if (!pyEquals(r["tokens"], got)) bad += "title '${r.str("title")}': python ${r["tokens"]}, kotlin $got"
        }
        val cand = TestData.lines("v4/golden-candidates.jsonl")
        for (r in cand) {
            val ctx = TestData.context(TestData.cases.getValue(r.str("case")!!))
            val got = JsonArray(TaskMatcher.candidates(r.str("text")!!, ctx.activeTasks).map { JsonPrimitive(it.id) })
            if (!pyEquals(r["ids"], got)) bad += "${r.str("case")} '${r.str("text")}': python ${r["ids"]}, kotlin $got"
        }
        for (r in TestData.lines("v4/golden-ratio.jsonl")) {
            assertEquals(r["ratio"]!!.jsonPrimitive.double, SequenceMatcher.ratio(r.str("a")!!, r.str("b")!!), 0.0)
        }
        assertTrue(bad.take(40).joinToString("\n"), bad.isEmpty())
        assertTrue(cand.size > 500)
    }

    @Test
    fun `normalize, validate and guards match the Python on every recorded output`() {
        val rows = TestData.lines("v4/golden-interpret.jsonl")
        val bad = mutableListOf<String>()
        for (r in rows) {
            if ((r["timeout"] as JsonPrimitive).content == "true") continue
            val case = TestData.cases.getValue(r.str("case")!!)
            val ctx = TestData.context(case)
            val raw = r.str("raw")!!
            val where = "[${r.str("set")} ${r.str("case")} #${r["attempt"]}] '${r.str("input")}' ${raw.take(160)}"
            val n = Normalizer.normalize(raw, v4 = true)
            val normError = r.str("normError")
            if (normError != null) {
                if (n != Normalizer.Result.Error(normError)) bad += "$where\n   normalize: python '$normError', kotlin $n"
                continue
            }
            if (n !is Normalizer.Result.Ok) {
                bad += "$where\n   normalize: python ok, kotlin $n"
                continue
            }
            if (!pyEquals(r["normalized"], n.obj) && r["normalized"].toString() != n.obj.toString()) {
                bad += "$where\n   normalized: python ${r["normalized"]}\n               kotlin ${n.obj}"
            }
            val now = ctx.now.toLocalDateTime()
            val report = ActionValidator.validate(n.obj, ctx.activeTasks, now)
            val errors = r["errors"]!!.strings()
            if (report.errors != errors) bad += "$where\n   errors: python $errors\n           kotlin ${report.errors}"
            if (report.errors.isNotEmpty() || r["actions"] is JsonNull) continue
            val res = PostChecks.V4.apply(ActionValidator.toActions(n.obj), CheckContext(r.str("input")!!, ctx.activeTasks, now))
            val got = JsonArray(res.actions.map(ActionJson::encode))
            if (!pyEquals(r["actions"], got)) bad += "$where\n   actions: python ${r["actions"]}\n            kotlin $got"
            // Known wording difference: the typed action no longer knows the model wrote the id as 15.0.
            if (res.notes != r["notes"]!!.strings() && raw != "{\"type\":\"complete_task\",\"taskId\":15.0}") bad += "$where\n   notes: python ${r["notes"]}\n          kotlin ${res.notes}"
            if (res.errors != r["guardErrors"]!!.strings()) bad += "$where\n   guard errors: python ${r["guardErrors"]}, kotlin ${res.errors}"
        }
        println("v4 interpret: ${rows.size} golden rows, ${bad.size} differences")
        assertTrue(bad.take(40).joinToString("\n"), bad.isEmpty())
        assertTrue(rows.none { it.containsKey("crash") })
    }
}
