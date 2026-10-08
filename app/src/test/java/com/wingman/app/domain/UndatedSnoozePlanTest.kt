package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * v3: an undated task (a location reminder) snoozed with "Tomorrow 9 AM" gets one alarm at the snooze time, so the
 * snooze ends; before, `reminderPlan` returned nothing and the task stayed SNOOZED for ever.
 */
class UndatedSnoozePlanTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private fun at(d: Int, h: Int, min: Int = 0): Instant = ZonedDateTime.of(2026, 10, d, h, min, 0, 0, kolkata).toInstant()

    private val milk = Task(
        id = 7, title = "Buy milk", createdAt = 1, updatedAt = 1,
        lat = 12.97, lng = 77.59, radiusMeters = 150, locationTrigger = LocationTrigger.ARRIVE,
    )

    @Test
    fun `an undated task has no reminders`() {
        assertTrue(reminderPlan(milk, at(8, 14), kolkata).isEmpty())
    }

    @Test
    fun `snoozed until tomorrow 9 AM, one FIRST then`() {
        val snoozed = milk.copy(status = TaskStatus.SNOOZED, snoozedUntil = at(9, 9).toEpochMilli())
        assertEquals(
            listOf(PlannedReminder(ReminderSlot.FIRST, at(9, 9).toEpochMilli())),
            reminderPlan(snoozed, at(8, 14), kolkata),
        )
    }

    @Test
    fun `a snooze that passed unhandled is caught up a minute from now`() {
        val snoozed = milk.copy(status = TaskStatus.SNOOZED, snoozedUntil = at(9, 9).toEpochMilli())
        val now = at(9, 11)
        val plan = reminderPlan(snoozed, now, kolkata)
        assertEquals(1, plan.size)
        assertEquals(ReminderSlot.FIRST, plan[0].slot)
        assertTrue(plan[0].catchUp)
        assertEquals(now.toEpochMilli() + CATCH_UP_DELAY_MS, plan[0].at)
        // A catch-up already armed is kept, not pushed.
        val pending = now.toEpochMilli() + 30_000
        assertEquals(pending, reminderPlan(snoozed, now, kolkata, pendingCatchUp = pending)[0].at)
    }

    @Test
    fun `when it fires, the alarm is valid and the snooze ends`() {
        val snoozed = milk.copy(status = TaskStatus.SNOOZED, snoozedUntil = at(9, 9).toEpochMilli(), updatedAt = 5)
        assertEquals(AlarmDecision.FIRE, alarmDecision(snoozed, armedUpdatedAt = 5, armedDueAt = null, now = at(9, 9)))
        val after = snoozed.reminded(at(9, 9))
        assertEquals(TaskStatus.ACTIVE, after.status)
        assertEquals(null, after.snoozedUntil)
        assertTrue(reminderPlan(after, at(9, 9, 1), kolkata).isEmpty())
    }

    @Test
    fun `done and archived undated tasks still get nothing`() {
        val done = milk.copy(status = TaskStatus.DONE, snoozedUntil = at(9, 9).toEpochMilli())
        assertTrue(reminderPlan(done, at(8, 14), kolkata).isEmpty())
    }
}
