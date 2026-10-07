package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class TaskChangesTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    private fun instant(m: Int, d: Int, h: Int = 9, min: Int = 0, y: Int = 2026): Instant =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, kolkata).toInstant()

    private fun millis(m: Int, d: Int, h: Int = 9, min: Int = 0, y: Int = 2026) = instant(m, d, h, min, y).toEpochMilli()

    private val base = Task(
        id = 7,
        title = "Pay rent",
        kind = TaskKind.BILL,
        category = Category.BILLS,
        importance = Importance.HIGH,
        dueAt = millis(10, 5),
        allDay = true,
        recurrence = "MONTHLY:5",
        leadMinutes = 3 * 24 * 60,
        createdAt = 1,
        updatedAt = 1,
    )

    @Test
    fun `completing a recurring task moves it to the next due date and keeps it active`() {
        val doneAt = instant(10, 7, 20, 15)
        val after = base.afterCompletion(doneAt, kolkata)
        assertEquals(millis(11, 5), after.dueAt)
        assertEquals(TaskStatus.ACTIVE, after.status)
        assertEquals(doneAt.toEpochMilli(), after.updatedAt)
        assertEquals(base.createdAt, after.createdAt)
    }

    @Test
    fun `monthly on the 31st lands on 30 Nov`() {
        val task = base.copy(dueAt = millis(10, 31), recurrence = "MONTHLY:31")
        val after = task.afterCompletion(instant(10, 31, 10), kolkata)
        assertEquals(millis(11, 30), after.dueAt)
        // And on to 31 Dec, not 30 Dec.
        assertEquals(millis(12, 31), after.afterCompletion(instant(11, 30, 10), kolkata).dueAt)
    }

    @Test
    fun `completing clears a snooze`() {
        val snoozed = base.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 8))
        val after = snoozed.afterCompletion(instant(10, 7, 12), kolkata)
        assertEquals(TaskStatus.ACTIVE, after.status)
        assertNull(after.snoozedUntil)
    }

    @Test
    fun `a one-off task becomes DONE and keeps its due date`() {
        val oneOff = base.copy(recurrence = null, status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 8))
        val after = oneOff.afterCompletion(instant(10, 7, 12), kolkata)
        assertEquals(TaskStatus.DONE, after.status)
        assertEquals(oneOff.dueAt, after.dueAt)
        assertNull(after.snoozedUntil)
    }

    @Test
    fun `a recurring task without a date or with a broken rule is treated as one-off`() {
        assertEquals(TaskStatus.DONE, base.copy(dueAt = null).afterCompletion(instant(10, 7), kolkata).status)
        assertEquals(TaskStatus.DONE, base.copy(recurrence = "BOGUS").afterCompletion(instant(10, 7), kolkata).status)
    }

    @Test
    fun `new task from a draft`() {
        val now = instant(10, 7, 14, 30)
        val draft = TaskDraft(
            title = "  Call mom ", notes = "  ", dueDate = LocalDate.of(2026, 10, 11),
            recurrence = "WEEKLY:SUN", leadMinutes = 60,
        )
        val task = draft.toNewTask(validateDraft(draft, now, kolkata), now)
        assertEquals("Call mom", task.title)
        assertNull(task.notes)
        assertEquals(true, task.allDay)
        assertEquals(millis(10, 11), task.dueAt)
        assertEquals(60, task.leadMinutes)
        assertEquals(TaskStatus.ACTIVE, task.status)
        assertEquals(TaskSource.MANUAL, task.source)
    }

    @Test
    fun `editing a timed task stores allDay false`() {
        val now = instant(10, 7, 14, 30)
        val draft = TaskDraft(title = "Plumber", dueDate = LocalDate.of(2026, 10, 7), dueTime = LocalTime.of(18, 0))
        val edited = base.withDraft(draft, validateDraft(draft, now, kolkata), now)
        assertEquals(false, edited.allDay)
        assertEquals(millis(10, 7, 18), edited.dueAt)
        assertEquals(now.toEpochMilli(), edited.updatedAt)
        assertEquals(base.createdAt, edited.createdAt)
        assertEquals(base.id, edited.id)
    }

    @Test
    fun `moving the due time of a snoozed task clears the snooze`() {
        val now = instant(10, 7, 14, 30)
        val snoozed = base.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 8))
        val moved = TaskDraft(title = "Pay rent", dueDate = LocalDate.of(2026, 10, 9), recurrence = "MONTHLY:5")
        val edited = snoozed.withDraft(moved, validateDraft(moved, now, kolkata), now)
        assertEquals(TaskStatus.ACTIVE, edited.status)
        assertNull(edited.snoozedUntil)

        val sameDue = TaskDraft(title = "Rent!", dueDate = LocalDate.of(2026, 10, 5), recurrence = "MONTHLY:5")
        val renamed = snoozed.withDraft(sameDue, validateDraft(sameDue, now, kolkata), now)
        assertEquals(TaskStatus.SNOOZED, renamed.status)
        assertEquals(millis(10, 8), renamed.snoozedUntil)
    }

    @Test
    fun `editing a done task keeps it done`() {
        val now = instant(10, 7, 14, 30)
        val done = base.copy(recurrence = null, status = TaskStatus.DONE)
        val draft = TaskDraft(title = "Paid rent", dueDate = LocalDate.of(2026, 10, 5))
        assertEquals(TaskStatus.DONE, done.withDraft(draft, validateDraft(draft, now, kolkata), now).status)
    }

    @Test
    fun `a second complete on the same row is refused`() {
        assertTrue(base.canComplete(expectedUpdatedAt = base.updatedAt))
        val after = base.afterCompletion(instant(10, 7, 12), kolkata)
        // The second tap still carries the updatedAt the screen showed before the first one landed.
        assertFalse(after.canComplete(expectedUpdatedAt = base.updatedAt))
        assertTrue(after.canComplete(expectedUpdatedAt = after.updatedAt))
    }

    @Test
    fun `done and archived tasks can't be completed`() {
        assertFalse(base.copy(status = TaskStatus.DONE).canComplete(null))
        assertFalse(base.copy(status = TaskStatus.ARCHIVED).canComplete(null))
        assertTrue(base.copy(status = TaskStatus.SNOOZED).canComplete(null))
    }

    @Test
    fun `undo restores due, status and snooze when nothing changed since`() {
        val before = base.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 8))
        val after = before.afterCompletion(instant(10, 7, 12), kolkata)
        val undoAt = instant(10, 7, 12, 1)
        val restored = after.undoCompletion(before, after, undoAt)!!
        assertEquals(before.dueAt, restored.dueAt)
        assertEquals(TaskStatus.SNOOZED, restored.status)
        assertEquals(millis(10, 8), restored.snoozedUntil)
        assertEquals(undoAt.toEpochMilli(), restored.updatedAt)
    }

    @Test
    fun `undo keeps fields that completing didn't touch`() {
        val after = base.afterCompletion(instant(10, 7, 12), kolkata)
        val restored = after.undoCompletion(base.copy(title = "Old title"), after, instant(10, 7, 13))!!
        assertEquals("Pay rent", restored.title)
    }

    @Test
    fun `undo leaves a task alone if it changed after completing`() {
        val after = base.afterCompletion(instant(10, 7, 12), kolkata)
        val editedLater = after.copy(title = "Pay rent (new flat)", updatedAt = after.updatedAt + 5_000)
        assertNull(editedLater.undoCompletion(base, after, instant(10, 7, 13)))
    }

    @Test
    fun `reopen puts a done task back to active`() {
        val done = base.copy(recurrence = null, status = TaskStatus.DONE, snoozedUntil = millis(10, 8))
        val reopenedAt = instant(10, 8, 10)
        val open = done.reopened(reopenedAt)
        assertEquals(TaskStatus.ACTIVE, open.status)
        assertNull(open.snoozedUntil)
        assertEquals(done.dueAt, open.dueAt)
        assertEquals(reopenedAt.toEpochMilli(), open.updatedAt)
    }
}
