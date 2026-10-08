package com.wingman.app.ai.pipeline

import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.PipelineResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parity with the frozen Python pipelines on recorded model outputs, scored with the harness scorer's
 * port: the Kotlin outcome (pass / clarify / invalid / wrong) must equal the outcome the Python harness
 * recorded, case by case.
 *
 * - Live runs (v2 final + blind, v4 blind2) are replayed through [DefaultAiParser] with a fake engine:
 *   the retry must happen exactly when the Python retried, with the same errors fed back.
 * - Re-scored runs (v4 dev: the v2 runs' outputs re-scored by the v4 code, no model) take the last
 *   recorded attempt through [DefaultParsePipeline.interpret], as `run_testset.py --rescore` does.
 */
class ParityTest {
    private data class Row(val id: String, val python: String, val kotlin: String, val hinglish: Boolean, val problems: List<String>)

    private fun Row(rec: JsonObject, kotlin: String, problems: List<String>) = Row(
        rec.str("id")!!, rec.str("outcome")!!, kotlin,
        rec.array("tags").any { (it as JsonPrimitive).content == "hinglish" }, problems,
    )

    private fun replay(resultsFile: String, config: PipelineConfig): List<Row> = TestData.lines(resultsFile).map { rec ->
        val case = TestData.cases.getValue(rec.str("id")!!)
        val ctx = TestData.context(case)
        val attempts = rec.array("attempts").map { it.jsonObject }
        val engine = ReplayEngine(attempts)
        val outcome = runBlocking { DefaultAiParser(engine, DefaultParsePipeline(config), 2_000).parse(case.str("input")!!, ctx) }
        val problems = mutableListOf<String>()
        if (engine.prompts.size != attempts.size) problems += "model called ${engine.prompts.size} times, Python ${attempts.size}"
        if (attempts.size > 1 && engine.prompts.size > 1) {
            val expectedTail = PromptText.retryMessage(attempts[1].array("error_fed_back").map { (it as JsonPrimitive).content })
            if (!engine.prompts[1].user.endsWith(expectedTail)) {
                problems += "retry errors differ: Kotlin '${engine.prompts[1].user.substringAfterLast("\n\n")}' vs Python '$expectedTail'"
            }
        }
        val got = (outcome as? ParseOutcome.Actions)?.actions?.map(ActionJson::encode)
        Row(rec, HarnessScorer.score(case, got).outcome, problems)
    }

    private fun rescore(resultsFile: String, config: PipelineConfig): List<Row> = TestData.lines(resultsFile).map { rec ->
        val case = TestData.cases.getValue(rec.str("id")!!)
        val last = rec.array("attempts").last().jsonObject
        val got = if ((last["timeout"] as? JsonPrimitive)?.content == "true") {
            null
        } else {
            when (val r = DefaultParsePipeline(config).interpret(case.str("input")!!, TestData.context(case), last.str("raw")!!)) {
                is PipelineResult.Ok -> r.actions.map(ActionJson::encode)
                is PipelineResult.Invalid -> null
            }
        }
        Row(rec, HarnessScorer.score(case, got).outcome, emptyList())
    }

    private fun summary(name: String, rows: List<Row>): String {
        fun pct(xs: List<Row>, pick: (Row) -> String) =
            if (xs.isEmpty()) "n/a" else "%.1f%%".format(java.util.Locale.ROOT, 100.0 * xs.count { pick(it) == "pass" } / xs.size)
        fun counts(pick: (Row) -> String) =
            listOf("pass", "clarify", "invalid", "wrong").joinToString(" / ") { o -> "${rows.count { pick(it) == o }}" }
        val h = rows.filter { it.hinglish }
        return "PARITY $name (${rows.size} cases): Kotlin pass ${pct(rows) { it.kotlin }} [${counts { it.kotlin }}], " +
            "Python pass ${pct(rows) { it.python }} [${counts { it.python }}]; Hinglish (${h.size}) Kotlin ${pct(h) { it.kotlin }}, " +
            "Python ${pct(h) { it.python }}; outcome mismatches ${rows.count { it.kotlin != it.python }}"
    }

    private fun assertParity(name: String, rows: List<Row>, expectedCases: Int) {
        println(summary(name, rows))
        val bad = rows.filter { it.kotlin != it.python || it.problems.isNotEmpty() }
        bad.forEach { println("  ${it.id}: Python ${it.python}, Kotlin ${it.kotlin} ${it.problems}") }
        assertEquals(expectedCases, rows.size)
        assertTrue("parity broken for ${bad.map { it.id }}", bad.isEmpty())
    }

    @Test
    fun `v2 testset run (final) matches the Python case by case`() =
        assertParity("v2 testset", replay(TestData.FINAL_RESULTS, PipelineConfig.V2), 69)

    @Test
    fun `v2 blind run matches the Python case by case`() =
        assertParity("v2 blind", replay(TestData.BLIND_RESULTS, PipelineConfig.V2), 110)

    @Test
    fun `v4 testset re-score matches the Python case by case`() =
        assertParity("v4 testset (rescore)", rescore(TestData.V4_TESTSET_RESULTS, PipelineConfig.V4), 69)

    @Test
    fun `v4 blind re-score matches the Python case by case`() =
        assertParity("v4 blind (rescore)", rescore(TestData.V4_BLIND_RESULTS, PipelineConfig.V4), 110)

    /**
     * v4.1 (v4 + number words + title cleanup) has no Python twin: it must give the Python v4 outcome on every
     * recorded case except these, each of which is explained in NOTES.md ("v4.1").
     */
    private val v41Changes = mapOf<String, String>()

    private fun assertV41(name: String, rows: List<Row>) {
        println(summary(name, rows))
        val bad = rows.filter { (it.kotlin != it.python && v41Changes[it.id] != it.kotlin) || (it.id in v41Changes && it.kotlin == it.python) }
        rows.filter { it.kotlin != it.python }.forEach { println("  v4.1 changed ${it.id}: Python v4 ${it.python} -> Kotlin v4.1 ${it.kotlin} ${it.problems}") }
        assertTrue("unexpected v4.1 changes for ${bad.map { it.id }}", bad.isEmpty())
    }

    @Test
    fun `v41 keeps the v4 outcomes on the recorded runs except the listed changes`() {
        assertV41("v4.1 testset (rescore)", rescore(TestData.V4_TESTSET_RESULTS, PipelineConfig.V41))
        assertV41("v4.1 blind (rescore)", rescore(TestData.V4_BLIND_RESULTS, PipelineConfig.V41))
        TestData.V4_BLIND2_RESULTS?.let { assertV41("v4.1 blind2 (live replay)", replay(it, PipelineConfig.V41)) }
    }

    @Test
    fun `v4 blind2 live run matches the Python case by case`() {
        val file = TestData.V4_BLIND2_RESULTS ?: return println("PARITY v4 blind2: results not available yet")
        assertParity("v4 blind2", replay(file, PipelineConfig.V4), 110)
    }
}
