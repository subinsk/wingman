package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.TaskChanges
import com.wingman.app.ai.TaskRef
import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** The frozen v2 guards, one unit at a time. Parity on recorded outputs is in [GoldenTest]. */
class PostChecksTest {
    private val now = LocalDateTime.of(2026, 10, 7, 14, 30)
    private val tasks = listOf(
        TaskRef(12, "Pay rent", null, true),
        TaskRef(15, "Electricity bill", null, true),
        TaskRef(21, "Curd expires", null, true),
        TaskRef(23, "Mobile recharge", null, true),
        TaskRef(34, "Water bill", null, true),
    )

    private fun run(text: String, vararg actions: AiAction) = PostChecks.V2.apply(actions.toList(), CheckContext(text, tasks, now))

    private fun create(
        kind: TaskKind = TaskKind.TASK,
        category: Category = Category.OTHER,
        due: LocalDate? = null,
        time: LocalTime? = null,
        recurrence: String? = null,
        leadDays: Int? = null,
    ) = AiAction.CreateTask("X", kind, category, 2, due, time, recurrence, leadDays, null)

    @Test
    fun `task reference needs a distinctive shared word`() {
        val clarify = AiAction.Clarify(TaskReferenceCheck.QUESTION)
        assertEquals(listOf(clarify), run("bill paid", AiAction.CompleteTask(15)).actions)
        assertEquals(listOf(AiAction.CompleteTask(15)), run("light bill paid", AiAction.CompleteTask(15)).actions)
        assertEquals(listOf(AiAction.CompleteTask(15)), run("bijli ka bill bhar diya", AiAction.CompleteTask(15)).actions)
        assertEquals(listOf(AiAction.DeleteTask(21)), run("dahi khatam", AiAction.DeleteTask(21)).actions)
        assertEquals(listOf(AiAction.CompleteTask(12)), run("rnt paid", AiAction.CompleteTask(12)).actions)
        assertEquals(listOf(AiAction.CompleteTask(23)), run("recharj ho gaya", AiAction.CompleteTask(23)).actions) // fuzzy
        val (out, notes) = run("paid the broadband bill", AiAction.CompleteTask(34))
        assertEquals(listOf(clarify), out)
        assertEquals(listOf("complete_task 34 (Water bill) has no word in common with the message -> clarify"), notes)
    }

    @Test
    fun `several clarifies collapse into one`() {
        val (out, _) = run("gym wala task hata do", AiAction.DeleteTask(12), AiAction.DeleteTask(15))
        assertEquals(listOf(AiAction.Clarify(TaskReferenceCheck.QUESTION)), out)
    }

    @Test
    fun `a BILL is always BILLS and leadDays needs a lead-time word`() {
        val (out, notes) = run("pay gas bill", create(kind = TaskKind.BILL, leadDays = 2))
        val a = out.single() as AiAction.CreateTask
        assertEquals(Category.BILLS, a.category)
        assertEquals(null, a.leadDays)
        assertEquals(listOf("category set to BILLS (every BILL is BILLS)", "leadDays dropped (no lead time in the message)"), notes)
        val kept = run("remind me 2 days before", create(leadDays = 2)).actions.single() as AiAction.CreateTask
        assertEquals(2, kept.leadDays)
    }

    @Test
    fun `a repeating task with no due gets its first occurrence`() {
        val a = run("water the plants", create(recurrence = "MONTHLY:LAST")).actions.single() as AiAction.CreateTask
        assertEquals(LocalDate.of(2026, 10, 31), a.due)
    }

    @Test
    fun `code fills due, time and recurrence it resolved`() {
        val (out, notes) = run("gym every tuesday and saturday at 6 pm", create(recurrence = "WEEKLY:TUE"))
        val a = out.single() as AiAction.CreateTask
        assertEquals("WEEKLY:TUE,SAT", a.recurrence)
        assertEquals(LocalDate.of(2026, 10, 10), a.due)
        assertEquals(LocalTime.of(18, 0), a.time)
        assertTrue("recurrence/due from hints" in notes)
    }

    @Test
    fun `an update only gets the fields it already changes`() {
        val upd = AiAction.UpdateTask(12, TaskChanges(due = LocalDate.of(2026, 10, 27)))
        val out = run("move rent to the 28th at 5 pm", upd).actions.single() as AiAction.UpdateTask
        assertEquals(TaskChanges(due = LocalDate.of(2026, 10, 28)), out.changes)
    }

    @Test
    fun `snooze until comes from the one resolved date, 09 00 without a time`() {
        val s = AiAction.SnoozeTask(12, LocalDateTime.of(2026, 10, 10, 18, 0))
        assertEquals(LocalDateTime.of(2026, 10, 9, 9, 0), (run("remind me about rent on friday", s).actions.single() as AiAction.SnoozeTask).until)
        assertEquals(LocalDateTime.of(2026, 10, 9, 18, 0), (run("remind me about rent friday 6 pm", s).actions.single() as AiAction.SnoozeTask).until)
    }

    @Test
    fun `nothing is filled with two dates or two targets`() {
        val milk = create(due = LocalDate.of(2026, 10, 7))
        val out = run("milk tomorrow and bread on friday", milk).actions.single() as AiAction.CreateTask
        assertEquals(LocalDate.of(2026, 10, 7), out.due)
        val two = run("milk tomorrow and bread tomorrow", milk, milk).actions
        assertEquals(listOf(milk, milk), two)
    }

    @Test
    fun `difflib ratio matches Python`() {
        assertEquals(2.0 * 3 / 7, SequenceMatcher.ratio("rnt", "rent"), 1e-12)
        assertEquals(0.0, SequenceMatcher.ratio("abc", "xyz"), 0.0)
        assertEquals(1.0, SequenceMatcher.ratio("", ""), 0.0)
        // Python: SequenceMatcher(None, "recharge", "recharj").ratio() == 0.8
        assertEquals(0.8, SequenceMatcher.ratio("recharge", "recharj"), 1e-12)
        // Tie-breaking: "abcd" vs "bcda" -> 0.75 in Python (longest block "bcd").
        assertEquals(0.75, SequenceMatcher.ratio("abcd", "bcda"), 1e-12)
    }
}
