package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Undo for edits, snoozes, reopens and adds (M5). */
class TaskRevertTest {

    private val before = Task(
        id = 7,
        title = "Pay rent",
        kind = TaskKind.BILL,
        category = Category.BILLS,
        importance = Importance.HIGH,
        dueAt = 1_000_000,
        allDay = true,
        recurrence = "MONTHLY:5",
        leadMinutes = 3 * 24 * 60,
        createdAt = 10,
        updatedAt = 100,
    )
    private val now = Instant.ofEpochMilli(5_000)

    @Test
    fun `an edit is undone back to the old fields with a fresh updatedAt`() {
        val after = before.copy(title = "Pay the rent", importance = Importance.LOW, notes = "cash", updatedAt = 200)
        val reverted = after.revertTo(before, after, now)!!
        assertEquals("Pay rent", reverted.title)
        assertEquals(Importance.HIGH, reverted.importance)
        assertNull(reverted.notes)
        assertEquals(5_000, reverted.updatedAt)
        assertEquals(7, reverted.id)
    }

    @Test
    fun `a snooze is undone back to active with no snooze`() {
        val after = before.copy(status = TaskStatus.SNOOZED, snoozedUntil = 9_000, updatedAt = 200)
        val reverted = after.revertTo(before, after, now)!!
        assertEquals(TaskStatus.ACTIVE, reverted.status)
        assertNull(reverted.snoozedUntil)
    }

    @Test
    fun `a reopen is undone back to done`() {
        val done = before.copy(status = TaskStatus.DONE, updatedAt = 150)
        val reopened = done.reopened(Instant.ofEpochMilli(200))
        assertEquals(TaskStatus.DONE, reopened.revertTo(done, reopened, now)!!.status)
    }

    @Test
    fun `a later change wins over undo`() {
        val after = before.copy(title = "Pay the rent", updatedAt = 200)
        val changedAgain = after.copy(title = "Rent", updatedAt = 300)
        assertNull(changedAgain.revertTo(before, after, now))
    }

    @Test
    fun `the stored row keeps its creation time and reminder bookkeeping`() {
        val after = before.copy(title = "Pay the rent", updatedAt = 200)
        val stored = after.copy(lastRemindedAt = 4_000, createdAt = 10)
        val reverted = stored.revertTo(before.copy(lastRemindedAt = null, createdAt = 99), after, now)!!
        assertEquals(4_000L, reverted.lastRemindedAt)
        assertEquals(10L, reverted.createdAt)
    }

    @Test
    fun `undo never moves one task onto another`() {
        val after = before.copy(updatedAt = 200)
        val other = after.copy(id = 8)
        assertNull(other.revertTo(before, after, now))
    }

    @Test
    fun `a task just added can be taken back until something changes it`() {
        val added = before.copy(createdAt = 100, updatedAt = 100)
        assertTrue(added.untouchedSinceAdded())
        assertFalse(added.copy(updatedAt = 101).untouchedSinceAdded())
        // Being reminded doesn't count as a change.
        assertTrue(added.copy(lastRemindedAt = 150).untouchedSinceAdded())
        assertFalse(added.copy(status = TaskStatus.DONE).untouchedSinceAdded())
    }

    @Test
    fun `a form edit is saved onto the stored row when nothing changed it`() {
        val stored = before.copy(status = TaskStatus.SNOOZED, snoozedUntil = 9_000, lastRemindedAt = 4_000)
        val saved = stored.editedIfUnchanged(100, 7_000) { it.copy(title = "Pay the rent", createdAt = 1, id = 99) }!!
        assertEquals("Pay the rent", saved.title)
        // Status, snooze and bookkeeping are the stored row's, never the form's copy.
        assertEquals(TaskStatus.SNOOZED, saved.status)
        assertEquals(9_000L, saved.snoozedUntil)
        assertEquals(4_000L, saved.lastRemindedAt)
        assertEquals(7L, saved.id)
        assertEquals(10L, saved.createdAt)
        assertEquals(7_000L, saved.updatedAt)
    }

    @Test
    fun `a form edit is refused when the task changed while the form was open`() {
        // Done from a reminder moved the rent to next month and bumped updatedAt.
        val movedOn = before.copy(dueAt = 2_000_000, updatedAt = 150)
        assertNull(movedOn.editedIfUnchanged(100, 7_000) { it.copy(title = "Pay the rent") })
    }
}
