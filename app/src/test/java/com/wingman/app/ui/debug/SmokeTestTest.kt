package com.wingman.app.ui.debug

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.QueryFilter
import com.wingman.app.ai.TaskChanges
import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.TaskKind
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class SmokeTestTest {

    // Unit tests run in the module directory.
    private val cases = SmokeTest.parseCases(File("src/main/assets/ai/smoke.jsonl").readText())

    private fun case(id: String) = cases.single { it.id == id }

    @Test
    fun `the bundled set has about 15 cases covering every action`() {
        assertEquals(15, cases.size)
        val types = cases.flatMap { c -> c.expected.map { it.jsonObject.getValue("type").jsonPrimitive.content } }.toSet()
        assertEquals(
            setOf("create_task", "complete_task", "snooze_task", "update_task", "delete_task", "query", "clarify"),
            types,
        )
    }

    @Test
    fun `the context uses the case's clock in Kolkata and its tasks as all-day`() {
        val c = case("k01")
        val context = SmokeTest.context(c)
        assertEquals(LocalDateTime.of(2026, 10, 7, 14, 30).atZone(ZoneId.of("Asia/Kolkata")), context.now)
        val rent = context.activeTasks.single { it.id == 12L }
        assertEquals("Pay rent", rent.title)
        assertEquals(LocalDate.of(2026, 10, 5).atTime(9, 0).atZone(SmokeTest.ZONE).toInstant().toEpochMilli(), rent.dueAt)
        assertTrue(rent.allDay)
    }

    /** The scorer's self-check (like the harness's --dry-run): every expected answer scores as a pass. */
    @Test
    fun `expected answers pass`() {
        cases.forEach { c ->
            val verdict = SmokeTest.score(c, ParseOutcome.Actions(c.expected.map(::toAction), emptyList()))
            assertEquals("${c.id}: ${verdict.why}", SmokeOutcome.PASS, verdict.outcome)
        }
    }

    @Test
    fun `order of actions doesn't matter`() {
        val c = case("t01")
        val reversed = c.expected.map(::toAction).reversed()
        assertEquals(SmokeOutcome.PASS, SmokeTest.score(c, ParseOutcome.Actions(reversed, emptyList())).outcome)
    }

    @Test
    fun `a wrong task, date or filter is wrong`() {
        val wrongTask = SmokeTest.score(case("k01"), ParseOutcome.Actions(listOf(AiAction.CompleteTask(15)), emptyList()))
        assertEquals(SmokeOutcome.WRONG, wrongTask.outcome)
        assertEquals("taskId 15, expected 12", wrongTask.why)
        val wrongDate = SmokeTest.score(
            case("u01"),
            ParseOutcome.Actions(listOf(AiAction.UpdateTask(15, TaskChanges(due = LocalDate.of(2026, 10, 3)))), emptyList()),
        )
        assertEquals("changes.due 2026-10-03, expected \"2026-11-03\"", wrongDate.why)
        val extra = SmokeTest.score(
            case("u01"),
            ParseOutcome.Actions(
                listOf(AiAction.UpdateTask(15, TaskChanges(due = LocalDate.of(2026, 11, 3), importance = 3))),
                emptyList(),
            ),
        )
        assertEquals("unexpected change importance", extra.why)
        val filter = SmokeTest.score(case("q01"), ParseOutcome.Actions(listOf(AiAction.Query(QueryFilter.DUE_TODAY)), emptyList()))
        assertEquals(SmokeOutcome.WRONG, filter.outcome)
        val count = SmokeTest.score(case("t01"), ParseOutcome.Actions(listOf(AiAction.CompleteTask(12)), emptyList()))
        assertEquals("1 actions, expected 2", count.why)
    }

    @Test
    fun `any of the allowed values passes`() {
        // c06: category may be PERSONAL, OTHER or BILLS.
        val c = case("c06")
        val base = toAction(c.expected.single()) as AiAction.CreateTask
        listOf(Category.PERSONAL, Category.OTHER, Category.BILLS).forEach { category ->
            val verdict = SmokeTest.score(c, ParseOutcome.Actions(listOf(base.copy(category = category)), emptyList()))
            assertEquals(category.name, SmokeOutcome.PASS, verdict.outcome)
        }
        val health = SmokeTest.score(c, ParseOutcome.Actions(listOf(base.copy(category = Category.HEALTH)), emptyList()))
        assertEquals(SmokeOutcome.WRONG, health.outcome)
    }

    @Test
    fun `titles and importance don't count`() {
        val c = case("c02")
        val base = toAction(c.expected.single()) as AiAction.CreateTask
        val loose = base.copy(title = "See the dentist", importance = Importance.HIGH, notes = "bring reports")
        assertEquals(SmokeOutcome.PASS, SmokeTest.score(c, ParseOutcome.Actions(listOf(loose), emptyList())).outcome)
    }

    @Test
    fun `asking or falling back is safe, unless a question was expected`() {
        val ask = ParseOutcome.Actions(listOf(AiAction.Clarify("Which one?")), emptyList())
        assertEquals(SmokeOutcome.SAFE, SmokeTest.score(case("k01"), ask).outcome)
        assertEquals(SmokeOutcome.PASS, SmokeTest.score(case("a01"), ask).outcome)
        assertEquals(SmokeOutcome.SAFE, SmokeTest.score(case("k01"), ParseOutcome.Fallback("paid the rent", "timeout")).outcome)
        // Completing a bill when the user was vague is the bad case.
        assertEquals(SmokeOutcome.WRONG, SmokeTest.score(case("a01"), ParseOutcome.Actions(listOf(AiAction.CompleteTask(15)), emptyList())).outcome)
    }

    /** Expected JSON → action, taking the first option of each `$any`. */
    private fun toAction(element: JsonElement): AiAction {
        val o = element.jsonObject
        fun v(key: String): String? = o[key]?.let(::first)?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
        return when (o.getValue("type").jsonPrimitive.content) {
            "create_task" -> AiAction.CreateTask(
                title = v("title")!!,
                kind = TaskKind.valueOf(v("kind")!!),
                category = Category.valueOf(v("category")!!),
                importance = v("importance")?.toInt() ?: Importance.NORMAL,
                due = v("due")?.let(LocalDate::parse),
                time = v("time")?.let(LocalTime::parse),
                recurrence = v("recurrence"),
                leadDays = o["leadDays"]?.let(::first)?.takeUnless { it is JsonNull }?.jsonPrimitive?.intOrNull,
                notes = v("notes"),
            )
            "complete_task" -> AiAction.CompleteTask(o.getValue("taskId").jsonPrimitive.long)
            "delete_task" -> AiAction.DeleteTask(o.getValue("taskId").jsonPrimitive.long)
            "snooze_task" -> AiAction.SnoozeTask(o.getValue("taskId").jsonPrimitive.long, LocalDateTime.parse(v("until")!!))
            "update_task" -> {
                val c = o.getValue("changes").jsonObject
                fun cv(key: String): String? = c[key]?.let(::first)?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
                AiAction.UpdateTask(
                    o.getValue("taskId").jsonPrimitive.long,
                    TaskChanges(
                        due = cv("due")?.let(LocalDate::parse),
                        time = cv("time")?.let(LocalTime::parse),
                        importance = c["importance"]?.jsonPrimitive?.int,
                        recurrence = cv("recurrence"),
                    ),
                )
            }
            "query" -> AiAction.Query(QueryFilter.fromWire(v("filter")!!)!!)
            else -> AiAction.Clarify(v("question") ?: "?")
        }
    }

    private fun first(e: JsonElement): JsonElement =
        if (e is JsonObject && "\$any" in e) e.getValue("\$any").jsonArray.first() else e
}
