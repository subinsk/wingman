package com.wingman.app.ai.pipeline

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Step-by-step parity against golden data produced by the frozen Python (`prepass.py`, `run_testset.py`;
 * see NOTES.md "M4 pipeline" for the generator): hints for every input plus synthetic phrases, the
 * rendered user turn for every case, and normalize → validate → post-checks for every recorded model
 * output plus synthetic edge cases.
 */
class GoldenTest {
    @Test
    fun `hints match the Python for every input and synthetic phrase`() {
        val rows = TestData.lines("golden-hints.jsonl")
        val bad = rows.mapNotNull { r ->
            val got = Hints.hints(r.str("input")!!, LocalDateTime.parse(r.str("now")))
            if (got == r.str("hints")) null else "${r.str("now")} '${r.str("input")}'\n   python: ${r.str("hints")}\n   kotlin: $got"
        }
        println("hints: ${rows.size - bad.size}/${rows.size} identical")
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun `rendered user turn matches the Python for every case`() {
        val rows = TestData.lines("golden-render.jsonl")
        // Deliberate difference: a timed task's due is "2026-10-14 19:00" as prompt.md documents; the harness
        // pasted the case file's "2026-10-14T19:00".
        val timed = Regex("""(\| \d{4}-\d{2}-\d{2})T(\d{2}:\d{2})$""", RegexOption.MULTILINE)
        val bad = rows.mapNotNull { r ->
            val case = TestData.cases.getValue(r.str("id")!!)
            val got = ContextRenderer.render(PromptText.USER_TEMPLATE, case.str("input")!!, TestData.context(case))
            val want = timed.replace(r.str("user")!!, "$1 $2")
            if (got == want) null else "${r.str("id")}\n--- python\n$want\n--- kotlin\n$got"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
        assertEquals(179, rows.size)
    }

    @Test
    fun `system prompt is the frozen prompt md block verbatim`() {
        val md = TestData.text("prompt.md").replace("\r\n", "\n")
        val blocks = Regex("```(system|user)\n(.*?)\n```", RegexOption.DOT_MATCHES_ALL).findAll(md)
            .associate { it.groupValues[1] to it.groupValues[2] }
        assertEquals(blocks["system"], PromptText.SYSTEM)
        assertEquals(blocks["user"], PromptText.USER_TEMPLATE)
        assertTrue(md.contains("Version: **v2**"))
    }

    /** Known, documented differences in note wording only (the typed action no longer knows the id was 15.0). */
    private val noteDeviations = setOf("{\"type\":\"complete_task\",\"taskId\":15.0}")

    @Test
    fun `normalize, validate and post-checks match the Python on every recorded output`() {
        val rows = TestData.lines("golden-interpret.jsonl")
        val bad = mutableListOf<String>()
        for (r in rows) {
            val case = TestData.cases.getValue(r.str("case")!!)
            val ctx = TestData.context(case)
            val input = r.str("input")!!
            val raw = r.str("raw")!!
            val where = "[${r.str("set")} ${r.str("case")} #${r["attempt"]}] ${raw.take(120)}"
            if ((r["timeout"] as JsonPrimitive).content == "true") continue
            val n = Normalizer.normalize(raw)
            val normError = r.str("normError")
            if (normError != null) {
                if (n != Normalizer.Result.Error(normError)) bad += "$where\n   normalize: python '$normError', kotlin $n"
                continue
            }
            if (n !is Normalizer.Result.Ok) {
                bad += "$where\n   normalize: python ok, kotlin $n"
                continue
            }
            // NaN never equals itself; compare those rows by text.
            if (!pyEquals(r["normalized"], n.obj) && r["normalized"].toString() != n.obj.toString()) bad += "$where\n   normalized: python ${r["normalized"]}, kotlin ${n.obj}"
            val report = ActionValidator.validate(n.obj, ctx.activeTasks, ctx.now.toLocalDateTime())
            val errors = r["errors"]!!.strings()
            val warnings = r["warnings"]!!.strings()
            if (report.errors != errors) bad += "$where\n   errors: python $errors\n           kotlin ${report.errors}"
            if (report.warnings != warnings) bad += "$where\n   warnings: python $warnings, kotlin ${report.warnings}"
            val actions = r["actions"]
            if (actions is JsonNull || report.errors.isNotEmpty()) continue
            val (out, notes) = PostChecks.V2.apply(
                ActionValidator.toActions(n.obj),
                CheckContext(input, ctx.activeTasks, ctx.now.toLocalDateTime()),
            )
            val got = JsonArray(out.map(ActionJson::encode))
            if (!pyEquals(actions, got)) bad += "$where\n   actions: python $actions\n            kotlin $got"
            val wantNotes = r["notes"]!!.strings()
            if (notes != wantNotes && raw !in noteDeviations) bad += "$where\n   notes: python $wantNotes, kotlin $notes"
        }
        println("interpret: ${rows.size} golden rows, ${bad.size} differences")
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
        assertTrue(rows.size > 250)
    }

    @Test
    fun `golden data covers every recorded attempt`() {
        val rows = TestData.lines("golden-interpret.jsonl")
        val attempts = listOf(TestData.FINAL_RESULTS, TestData.BLIND_RESULTS)
            .sumOf { f -> TestData.lines(f).sumOf { it.array("attempts").size } }
        assertEquals(attempts, rows.count { it.str("set") == "final" || it.str("set") == "blind" })
        assertTrue(rows.none { it.containsKey("crash") })
    }
}
