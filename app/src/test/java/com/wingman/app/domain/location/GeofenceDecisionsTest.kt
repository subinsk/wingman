package com.wingman.app.domain.location

import com.wingman.app.domain.AlarmDecision
import com.wingman.app.domain.Importance
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.PlannedReminder
import com.wingman.app.domain.ReminderSlot
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.alarmDecision
import com.wingman.app.domain.reminded
import com.wingman.app.domain.reminderPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** v3 review fixes for geofences: which writes sync (B20), when a cold start forces (B19), what a ping writes (B22). */
class GeofenceDecisionsTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private fun at(d: Int, h: Int, min: Int = 0, s: Int = 0): Instant =
        ZonedDateTime.of(2026, 10, d, h, min, s, 0, kolkata).toInstant()

    private fun placed(id: Long, status: TaskStatus = TaskStatus.ACTIVE, snoozedUntil: Long? = null) = Task(
        id = id, title = "Buy milk", status = status, snoozedUntil = snoozedUntil, createdAt = 1, updatedAt = 1,
        locationLabel = "DMart", lat = 12.97, lng = 77.59, radiusMeters = 150, locationTrigger = LocationTrigger.ARRIVE,
    )

    private val plain = Task(id = 9, title = "Call mom", createdAt = 1, updatedAt = 1)

    @Test
    fun `a delete always syncs, even before the add's own sync registered the fence (Undo right after add)`() {
        assertTrue(fenceChangeMatters(saved = null, registeredIds = emptySet()))
        assertTrue(fenceChangeMatters(saved = null, registeredIds = setOf("task:3")))
    }

    @Test
    fun `a saved task syncs when it has a place or had a fence`() {
        assertTrue(fenceChangeMatters(placed(4), emptySet()))
        // The place was removed in an edit: its old fence must go.
        assertTrue(fenceChangeMatters(plain.copy(id = 4), setOf("task:4")))
        // Nothing to do for an ordinary task that never had a fence.
        assertFalse(fenceChangeMatters(plain, setOf("task:4")))
        assertFalse(fenceChangeMatters(plain, emptySet()))
    }

    @Test
    fun `a cold start forces a re-add only when the sentinel is gone and fences were registered`() {
        assertTrue(forceFenceSyncOnStart(sentinelGone = true, knownRegistered = true))
        // Alarm, receiver and notification cold starts with the fences intact: a plain sync.
        assertFalse(forceFenceSyncOnStart(sentinelGone = false, knownRegistered = true))
        // Nothing registered as far as we know: a plain sync adds whatever is missing anyway.
        assertFalse(forceFenceSyncOnStart(sentinelGone = true, knownRegistered = false))
        assertFalse(forceFenceSyncOnStart(sentinelGone = false, knownRegistered = false))
    }

    @Test
    fun `a ping writes nothing to an active task, only an elapsed snooze ends`() {
        val now = at(10, 12).toEpochMilli()
        assertFalse(locationPingEndsSnooze(placed(1), now))
        assertTrue(locationPingEndsSnooze(placed(1, TaskStatus.SNOOZED, snoozedUntil = now - 1), now))
        assertTrue(locationPingEndsSnooze(placed(1, TaskStatus.SNOOZED, snoozedUntil = now), now))
        assertTrue(locationPingEndsSnooze(placed(1, TaskStatus.SNOOZED, snoozedUntil = null), now))
        // (A snooze still ahead never gets here: shouldNotifyFence refuses it.)
        assertFalse(locationPingEndsSnooze(placed(1, TaskStatus.SNOOZED, snoozedUntil = now + 60_000), now))
    }

    @Test
    fun `the due-time reminder still fires after a ping half a minute earlier`() {
        val task = placed(2).copy(dueAt = at(10, 18).toEpochMilli(), importance = Importance.HIGH, leadMinutes = 60)
        val ping = at(10, 17, 59, 30)
        val dueAlarm = at(10, 18)
        assertFalse(locationPingEndsSnooze(task, ping.toEpochMilli()))
        // The ping wrote nothing: the DUE alarm fires.
        assertEquals(AlarmDecision.FIRE, alarmDecision(task, armedUpdatedAt = 1, armedDueAt = task.dueAt, now = dueAlarm))
        // Had it been recorded as the task's reminder, the DUE alarm would be dropped as a duplicate.
        assertEquals(
            AlarmDecision.DUPLICATE,
            alarmDecision(task.reminded(ping), armedUpdatedAt = 1, armedDueAt = task.dueAt, now = dueAlarm),
        )
    }

    @Test
    fun `a missed lead reminder is still caught up after a ping`() {
        // Due 18:00 with a 60-minute lead; the 17:00 alarm was missed (phone off). A ping at 17:10 writes nothing,
        // so the re-plan at 17:11 still catches the lead reminder up.
        val task = placed(3).copy(dueAt = at(10, 18).toEpochMilli(), leadMinutes = 60, createdAt = at(8, 10).toEpochMilli(), updatedAt = at(8, 10).toEpochMilli())
        val replan = at(10, 17, 11)
        val plan = reminderPlan(task, replan, kolkata)
        assertEquals(PlannedReminder(ReminderSlot.FIRST, replan.toEpochMilli() + 60_000, catchUp = true), plan.first())
        // Recording the ping as lastRemindedAt would have swallowed it.
        assertTrue(reminderPlan(task.reminded(at(10, 17, 10)), replan, kolkata).none { it.slot == ReminderSlot.FIRST })
    }
}
