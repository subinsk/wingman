package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class PriorityTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    /** Wed 7 Oct 2026, 14:30 in Kolkata. */
    private val now: Instant = ZonedDateTime.of(2026, 10, 7, 14, 30, 0, 0, kolkata).toInstant()

    private fun local(d: Int, h: Int = 9, min: Int = 0, month: Int = 10) =
        ZonedDateTime.of(2026, month, d, h, min, 0, 0, kolkata).toInstant().toEpochMilli()

    private fun task(
        id: Long,
        importance: Int = Importance.NORMAL,
        dueAt: Long?,
        status: TaskStatus = TaskStatus.ACTIVE,
        snoozedUntil: Long? = null,
    ) = Task(
        id = id,
        title = "Task $id",
        importance = importance,
        dueAt = dueAt,
        status = status,
        snoozedUntil = snoozedUntil,
        createdAt = 0,
        updatedAt = 0,
    )

    private fun urgency(dueAt: Long?, allDay: Boolean = false) = Priority.urgency(dueAt, allDay, now, kolkata)

    @Test
    fun `spec example - overdue rent beats curd expiring today`() {
        val rent = task(1, importance = Importance.HIGH, dueAt = local(5))
        val curd = task(2, importance = Importance.NORMAL, dueAt = local(7, 21))
        assertEquals(30.0, Priority.score(rent, now, kolkata), 0.0)
        assertEquals(12.0, Priority.score(curd, now, kolkata), 0.0)
        assertEquals(listOf(rent, curd), Priority.sort(listOf(curd, rent), now, kolkata))
    }

    @Test
    fun `bucket boundaries use local calendar days`() {
        assertEquals(Priority.OVERDUE, urgency(local(7, 14, 29)), 0.0)
        assertEquals(Priority.OVERDUE, urgency(local(1)), 0.0)
        assertEquals(Priority.TODAY, urgency(now.toEpochMilli()), 0.0) // exactly now isn't overdue yet
        assertEquals(Priority.TODAY, urgency(local(7, 14, 31)), 0.0)
        assertEquals(Priority.TODAY, urgency(local(7, 23, 59)), 0.0)
        assertEquals(Priority.WITHIN_3_DAYS, urgency(local(8, 0, 0)), 0.0)
        assertEquals(Priority.WITHIN_3_DAYS, urgency(local(10, 23, 59)), 0.0)
        assertEquals(Priority.WITHIN_7_DAYS, urgency(local(11, 0, 0)), 0.0)
        assertEquals(Priority.WITHIN_7_DAYS, urgency(local(14, 23, 59)), 0.0)
        assertEquals(Priority.LATER, urgency(local(15, 0, 0)), 0.0)
        assertEquals(Priority.LATER, urgency(local(1, month = 12)), 0.0)
        assertEquals(Priority.NO_DATE, urgency(null), 0.0)
    }

    @Test
    fun `days are counted in the given zone, not UTC`() {
        // 8 Oct 00:30 in Kolkata is still 7 Oct in UTC.
        val justAfterMidnight = local(8, 0, 30)
        assertEquals(Priority.WITHIN_3_DAYS, Priority.urgency(justAfterMidnight, false, now, kolkata), 0.0)
        assertEquals(Priority.TODAY, Priority.urgency(justAfterMidnight, false, now, ZoneId.of("UTC")), 0.0)
    }

    @Test
    fun `overdue always sorts above non-overdue even with a lower score`() {
        val lowOverdue = task(1, importance = Importance.LOW, dueAt = local(7, 14, 0)) // 1 × 10 = 10
        val highToday = task(2, importance = Importance.HIGH, dueAt = local(7, 18)) // 3 × 6 = 18
        assertEquals(listOf(lowOverdue, highToday), Priority.sort(listOf(highToday, lowOverdue), now, kolkata))
    }

    @Test
    fun `higher score first among non-overdue tasks`() {
        val normalTomorrow = task(1, importance = Importance.NORMAL, dueAt = local(8)) // 8
        val highNextWeek = task(2, importance = Importance.HIGH, dueAt = local(13)) // 6
        val lowToday = task(3, importance = Importance.LOW, dueAt = local(7, 20)) // 6
        val highUndated = task(4, importance = Importance.HIGH, dueAt = null) // 1.5
        val sorted = Priority.sort(listOf(highUndated, lowToday, highNextWeek, normalTomorrow), now, kolkata)
        // lowToday and highNextWeek tie on 6; the earlier due one wins.
        assertEquals(listOf(normalTomorrow, lowToday, highNextWeek, highUndated), sorted)
    }

    @Test
    fun `ties break by earlier due, undated last, then id`() {
        val later = task(1, dueAt = local(9, 18))
        val earlier = task(2, dueAt = local(9, 10))
        val sameAsEarlier = task(3, dueAt = local(9, 10))
        assertEquals(listOf(earlier, sameAsEarlier, later), Priority.sort(listOf(later, sameAsEarlier, earlier), now, kolkata))

        // Overdue normal (20) vs overdue normal: the older one first.
        val older = task(4, dueAt = local(1))
        val newer = task(5, dueAt = local(6))
        assertEquals(listOf(older, newer), Priority.sort(listOf(newer, older), now, kolkata))

        val undatedA = task(6, importance = Importance.HIGH, dueAt = null) // 1.5
        val laterLow = task(7, importance = Importance.LOW, dueAt = local(30)) // 1
        val undatedB = task(8, importance = Importance.HIGH, dueAt = null)
        assertEquals(listOf(undatedA, undatedB, laterLow), Priority.sort(listOf(undatedB, laterLow, undatedA), now, kolkata))
    }

    @Test
    fun `a pending snooze is scored at the snooze time`() {
        val snoozed = task(
            1, importance = Importance.HIGH, dueAt = local(5),
            status = TaskStatus.SNOOZED, snoozedUntil = local(8, 9),
        )
        assertFalse(Priority.isOverdue(snoozed, now, kolkata))
        assertEquals(12.0, Priority.score(snoozed, now, kolkata), 0.0) // 3 × 4
        assertEquals(local(8, 9), snoozed.effectiveDueAt(now))
    }

    @Test
    fun `an expired snooze falls back to the due time`() {
        val expired = task(
            1, importance = Importance.HIGH, dueAt = local(5),
            status = TaskStatus.SNOOZED, snoozedUntil = local(7, 10),
        )
        assertTrue(Priority.isOverdue(expired, now, kolkata))
        assertEquals(30.0, Priority.score(expired, now, kolkata), 0.0)
    }

    @Test
    fun `snoozedUntil is ignored unless the task is SNOOZED`() {
        val active = task(1, dueAt = local(5), status = TaskStatus.ACTIVE, snoozedUntil = local(9))
        assertEquals(local(5), active.effectiveDueAt(now))
        assertTrue(Priority.isOverdue(active, now, kolkata))
    }

    @Test
    fun `spec example with an all-day curd - today all day long, not overdue at 09 00`() {
        val rent = task(1, importance = Importance.HIGH, dueAt = local(5)).copy(allDay = true)
        val curd = task(2, importance = Importance.NORMAL, dueAt = local(7, 9)).copy(allDay = true)
        // 14:30, well past the 09:00 anchor: still "today".
        assertFalse(Priority.isOverdue(curd, now, kolkata))
        assertEquals(12.0, Priority.score(curd, now, kolkata), 0.0)
        assertEquals(30.0, Priority.score(rent, now, kolkata), 0.0)
        assertEquals(listOf(rent, curd), Priority.sort(listOf(curd, rent), now, kolkata))
    }

    @Test
    fun `all-day tasks are overdue from the day after`() {
        assertEquals(Priority.TODAY, urgency(local(7, 9), allDay = true), 0.0)
        assertEquals(Priority.OVERDUE, urgency(local(6, 9), allDay = true), 0.0)
        val endOfDay = ZonedDateTime.of(2026, 10, 7, 23, 59, 0, 0, kolkata).toInstant()
        assertFalse(isPastDue(local(7, 9), allDay = true, endOfDay, kolkata))
        val nextMorning = ZonedDateTime.of(2026, 10, 8, 0, 0, 0, 0, kolkata).toInstant()
        assertTrue(isPastDue(local(7, 9), allDay = true, nextMorning, kolkata))
        // A timed task is overdue the moment its time passes.
        assertTrue(isPastDue(local(7, 9), allDay = false, now, kolkata))
    }

    @Test
    fun `a pending snooze on an all-day task is treated as timed`() {
        val snoozed = task(1, dueAt = local(5), status = TaskStatus.SNOOZED, snoozedUntil = local(7, 15))
            .copy(allDay = true)
        assertFalse(snoozed.effectiveAllDay(now))
        assertFalse(Priority.isOverdue(snoozed, now, kolkata))
        val later = ZonedDateTime.of(2026, 10, 7, 16, 0, 0, 0, kolkata).toInstant()
        // Snooze over: back to the all-day due date (5 Oct), which is overdue.
        assertTrue(Priority.isOverdue(snoozed, later, kolkata))
        assertTrue(snoozed.effectiveAllDay(later))
    }
}
