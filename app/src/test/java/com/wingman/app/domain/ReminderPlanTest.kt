package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderPlanTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    private fun instant(m: Int, d: Int, h: Int = 9, min: Int = 0, sec: Int = 0, zone: ZoneId = kolkata): Instant =
        ZonedDateTime.of(2026, m, d, h, min, sec, 0, zone).toInstant()

    private fun millis(m: Int, d: Int, h: Int = 9, min: Int = 0, sec: Int = 0, zone: ZoneId = kolkata) =
        instant(m, d, h, min, sec, zone).toEpochMilli()

    private val day = 24 * 60

    /** Pay rent, due all-day Sat 10 Oct, 3-day lead, created long before. */
    private val rent = Task(
        id = 1,
        title = "Pay rent",
        kind = TaskKind.BILL,
        category = Category.BILLS,
        importance = Importance.NORMAL,
        dueAt = millis(10, 10),
        allDay = true,
        leadMinutes = 3 * day,
        createdAt = millis(9, 1),
        updatedAt = millis(9, 1),
    )

    private fun plan(task: Task, now: Instant, zone: ZoneId = kolkata) = reminderPlan(task, now, zone)

    private fun r(slot: ReminderSlot, at: Long) = PlannedReminder(slot, at)

    /** A catch-up of a missed reminder. */
    private fun c(slot: ReminderSlot, at: Long) = PlannedReminder(slot, at, catchUp = true)

    @Test
    fun `finished and undated tasks get nothing`() {
        val now = instant(10, 7)
        assertEquals(emptyList<PlannedReminder>(), plan(rent.copy(status = TaskStatus.DONE), now))
        assertEquals(emptyList<PlannedReminder>(), plan(rent.copy(status = TaskStatus.ARCHIVED), now))
        assertEquals(emptyList<PlannedReminder>(), plan(rent.copy(dueAt = null), now))
    }

    @Test
    fun `first reminder at due minus lead, then the nag the day after it's due`() {
        val result = plan(rent, instant(10, 6, 20))
        assertEquals(listOf(r(ReminderSlot.FIRST, millis(10, 7)), r(ReminderSlot.NAG, millis(10, 11))), result)
    }

    @Test
    fun `importance 3 gets a second alarm at the due time`() {
        val result = plan(rent.copy(importance = Importance.HIGH), instant(10, 6, 20))
        assertEquals(
            listOf(
                r(ReminderSlot.FIRST, millis(10, 7)),
                r(ReminderSlot.DUE, millis(10, 10)),
                r(ReminderSlot.NAG, millis(10, 11)),
            ),
            result,
        )
    }

    @Test
    fun `importance 3 with no lead has one alarm at the due time`() {
        val task = rent.copy(importance = Importance.HIGH, leadMinutes = 0)
        val result = plan(task, instant(10, 6, 20))
        assertEquals(listOf(r(ReminderSlot.FIRST, millis(10, 10)), r(ReminderSlot.NAG, millis(10, 11))), result)
    }

    @Test
    fun `a missed lead reminder is caught up a minute from now`() {
        // Phone was off at 09:00 on 7 Oct; it's 11:00 now and the task hasn't been touched since September.
        val now = instant(10, 7, 11)
        val result = plan(rent, now)
        assertEquals(
            listOf(c(ReminderSlot.FIRST, now.toEpochMilli() + CATCH_UP_DELAY_MS), r(ReminderSlot.NAG, millis(10, 11))),
            result,
        )
    }

    @Test
    fun `a catch-up is never later than the due time`() {
        val task = rent.copy(dueAt = millis(10, 7, 18), allDay = false, leadMinutes = 60)
        val now = instant(10, 7, 17, 59, 30)
        assertEquals(c(ReminderSlot.FIRST, millis(10, 7, 18)), plan(task, now).first())
    }

    @Test
    fun `created inside the lead window - reminded at the due time, not straight away`() {
        // Spec example: created an hour before it's due, with a 1-day lead.
        val now = instant(10, 7, 17)
        val task = rent.copy(
            dueAt = millis(10, 7, 18), allDay = false, leadMinutes = day,
            createdAt = now.toEpochMilli(), updatedAt = now.toEpochMilli(),
        )
        assertEquals(
            listOf(r(ReminderSlot.FIRST, millis(10, 7, 18)), r(ReminderSlot.NAG, millis(10, 8))),
            plan(task, now),
        )
    }

    @Test
    fun `a bill added inside its lead window still gets a reminder on the due day`() {
        val now = instant(10, 9, 15)
        val task = rent.copy(createdAt = now.toEpochMilli(), updatedAt = now.toEpochMilli())
        assertEquals(r(ReminderSlot.FIRST, millis(10, 10)), plan(task, now).first())
    }

    @Test
    fun `already reminded inside the window - nothing until the nag`() {
        val task = rent.copy(lastRemindedAt = millis(10, 7))
        assertEquals(listOf(r(ReminderSlot.NAG, millis(10, 11))), plan(task, instant(10, 8, 12)))
    }

    @Test
    fun `edited after the lead reminder - one more the next morning`() {
        val task = rent.copy(lastRemindedAt = millis(10, 7), updatedAt = millis(10, 8, 10))
        assertEquals(r(ReminderSlot.FIRST, millis(10, 9)), plan(task, instant(10, 8, 12)).first())
    }

    @Test
    fun `overdue - one nag a day at 9 AM, starting the day after it was due`() {
        val task = rent.copy(dueAt = millis(10, 5), lastRemindedAt = millis(10, 7))
        assertEquals(listOf(r(ReminderSlot.NAG, millis(10, 8))), plan(task, instant(10, 7, 14, 30)))
        // Before 9 AM, today's nag is still ahead.
        assertEquals(
            listOf(r(ReminderSlot.NAG, millis(10, 7))),
            plan(task.copy(lastRemindedAt = millis(10, 6)), instant(10, 7, 8)),
        )
    }

    @Test
    fun `a missed nag is caught up once`() {
        val now = instant(10, 7, 14, 30)
        val task = rent.copy(dueAt = millis(10, 5), lastRemindedAt = millis(10, 6))
        assertEquals(listOf(c(ReminderSlot.NAG, now.toEpochMilli() + CATCH_UP_DELAY_MS)), plan(task, now))
        // After it fires, the next one is tomorrow 9 AM.
        val fired = Instant.ofEpochMilli(now.toEpochMilli() + CATCH_UP_DELAY_MS)
        assertEquals(listOf(r(ReminderSlot.NAG, millis(10, 8))), plan(task.reminded(fired), fired))
    }

    @Test
    fun `an overdue task added today isn't nagged until tomorrow`() {
        val now = instant(10, 7, 14, 30)
        val task = rent.copy(dueAt = millis(10, 5), createdAt = now.toEpochMilli(), updatedAt = now.toEpochMilli())
        assertEquals(listOf(r(ReminderSlot.NAG, millis(10, 8))), plan(task, now))
    }

    @Test
    fun `a task due this morning isn't nagged the same day`() {
        val task = rent.copy(dueAt = millis(10, 7, 8), allDay = false, leadMinutes = 0, lastRemindedAt = millis(10, 7, 8))
        assertEquals(listOf(r(ReminderSlot.NAG, millis(10, 8))), plan(task, instant(10, 7, 8, 30)))
    }

    @Test
    fun `a missed due alarm of an important task is caught up`() {
        val now = instant(10, 7, 19)
        val task = rent.copy(
            importance = Importance.HIGH, dueAt = millis(10, 7, 18), allDay = false, leadMinutes = 60,
            lastRemindedAt = millis(10, 7, 17),
        )
        assertEquals(
            listOf(c(ReminderSlot.DUE, now.toEpochMilli() + CATCH_UP_DELAY_MS), r(ReminderSlot.NAG, millis(10, 8))),
            plan(task, now),
        )
    }

    @Test
    fun `a normal task whose lead reminder fired isn't pinged again when it goes overdue`() {
        val task = rent.copy(dueAt = millis(10, 7, 18), allDay = false, leadMinutes = 60, lastRemindedAt = millis(10, 7, 17))
        assertEquals(listOf(r(ReminderSlot.NAG, millis(10, 8))), plan(task, instant(10, 7, 19)))
    }

    @Test
    fun `snoozed - first at the snooze time, due and nag after it`() {
        val task = rent.copy(
            importance = Importance.HIGH, status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 7, 20),
        )
        assertEquals(
            listOf(
                r(ReminderSlot.FIRST, millis(10, 7, 20)),
                r(ReminderSlot.DUE, millis(10, 10)),
                r(ReminderSlot.NAG, millis(10, 11)),
            ),
            plan(task, instant(10, 7, 12)),
        )
    }

    @Test
    fun `snoozed past the due time drops the due alarm`() {
        val task = rent.copy(
            importance = Importance.HIGH, dueAt = millis(10, 7, 18), allDay = false,
            status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 7, 20),
        )
        assertEquals(
            listOf(r(ReminderSlot.FIRST, millis(10, 7, 20)), r(ReminderSlot.NAG, millis(10, 8))),
            plan(task, instant(10, 7, 17)),
        )
    }

    @Test
    fun `overdue bill snoozed to tomorrow 9 AM - nag starts the day after`() {
        val task = rent.copy(dueAt = millis(10, 5), status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 8))
        assertEquals(
            listOf(r(ReminderSlot.FIRST, millis(10, 8)), r(ReminderSlot.NAG, millis(10, 9))),
            plan(task, instant(10, 7, 14)),
        )
    }

    @Test
    fun `a snooze that ended without firing is caught up`() {
        val now = instant(10, 7, 21)
        val task = rent.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 7, 20))
        assertEquals(c(ReminderSlot.FIRST, now.toEpochMilli() + CATCH_UP_DELAY_MS), plan(task, now).first())
    }

    @Test
    fun `everything planned is in the future and sorted`() {
        val now = instant(10, 7, 11)
        val tasks = listOf(
            rent, rent.copy(importance = 3), rent.copy(dueAt = millis(10, 1)), rent.copy(leadMinutes = 0),
            rent.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 7, 10)),
        )
        tasks.forEach { task ->
            val result = plan(task, now)
            assertTrue(result.all { it.at > now.toEpochMilli() })
            assertEquals(result.sortedBy { it.at }, result)
            assertEquals(result.size, result.map { it.slot }.toSet().size)
        }
    }

    @Test
    fun `nag stays at 9 AM local across a DST change`() {
        val ny = ZoneId.of("America/New_York")
        // US DST ends Sun 1 Nov 2026.
        val task = rent.copy(dueAt = millis(10, 31, zone = ny), leadMinutes = 0, lastRemindedAt = millis(10, 31, zone = ny))
        val nag = plan(task, instant(10, 31, 12, zone = ny), ny).single()
        val local = Instant.ofEpochMilli(nag.at).atZone(ny)
        assertEquals(LocalTime.of(9, 0), local.toLocalTime())
        assertEquals(1, local.dayOfMonth)
    }

    @Test
    fun `a recurring task's next occurrence gets its lead reminder normally`() {
        // Completed on 7 Oct; reminded on 7 Oct for the October occurrence; next due 10 Nov.
        val task = rent.copy(dueAt = millis(11, 10), updatedAt = millis(10, 7, 12), lastRemindedAt = millis(10, 7))
        assertEquals(r(ReminderSlot.FIRST, millis(11, 7)), plan(task, instant(10, 7, 12)).first())
    }

    /** Fires every planned alarm in order (re-planning at random-ish sweep times too) and lists what fired. */
    private fun simulate(start: Task, from: Instant, until: Instant, sweepEveryHours: Long? = null): List<Pair<ReminderSlot, Long>> {
        var task = start
        var now = from
        var nextSweep = sweepEveryHours?.let { from.plusSeconds(it * 3600) }
        val fired = mutableListOf<Pair<ReminderSlot, Long>>()
        while (true) {
            val next = reminderPlan(task, now, kolkata).firstOrNull()
            val alarmAt = next?.at?.let(Instant::ofEpochMilli)
            if (nextSweep != null && (alarmAt == null || nextSweep < alarmAt) && nextSweep < until) {
                now = nextSweep
                nextSweep = nextSweep.plusSeconds(sweepEveryHours!! * 3600)
                continue
            }
            if (next == null || alarmAt!! > until) break
            now = alarmAt
            fired += next.slot to next.at
            task = task.reminded(now)
        }
        return fired
    }

    @Test
    fun `a whole bill cycle fires once per slot and once a day while overdue`() {
        val task = rent.copy(importance = Importance.HIGH)
        val expected = listOf(
            ReminderSlot.FIRST to millis(10, 7),
            ReminderSlot.DUE to millis(10, 10),
            ReminderSlot.NAG to millis(10, 11),
            ReminderSlot.NAG to millis(10, 12),
            ReminderSlot.NAG to millis(10, 13),
        )
        assertEquals(expected, simulate(task, instant(10, 1), instant(10, 13, 12)))
        // Rescheduling every 5 hours (sweeps, app starts, boots) changes nothing.
        assertEquals(expected, simulate(task, instant(10, 1), instant(10, 13, 12), sweepEveryHours = 5))
    }

    @Test
    fun `alarm decisions`() {
        val now = instant(10, 7)
        val armed = rent.updatedAt
        val due = rent.dueAt
        assertEquals(AlarmDecision.FIRE, alarmDecision(rent, armed, due, now))
        assertEquals(AlarmDecision.STALE, alarmDecision(null, armed, due, now))
        assertEquals(AlarmDecision.STALE, alarmDecision(rent.copy(status = TaskStatus.DONE), armed, due, now))
        assertEquals(AlarmDecision.STALE, alarmDecision(rent.copy(updatedAt = armed + 1), armed, due, now))
        assertEquals(AlarmDecision.STALE, alarmDecision(rent, armed, due!! + 1, now))
        val snoozedLater = rent.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 7, 10))
        assertEquals(AlarmDecision.STALE, alarmDecision(snoozedLater, armed, due, now))
        val snoozeEnds = rent.copy(status = TaskStatus.SNOOZED, snoozedUntil = now.toEpochMilli())
        assertEquals(AlarmDecision.FIRE, alarmDecision(snoozeEnds, armed, due, now))
        val justReminded = rent.copy(lastRemindedAt = now.toEpochMilli() - 10_000)
        assertEquals(AlarmDecision.DUPLICATE, alarmDecision(justReminded, armed, due, now))
        val remindedEarlier = rent.copy(lastRemindedAt = now.toEpochMilli() - DUPLICATE_WINDOW_MS)
        assertEquals(AlarmDecision.FIRE, alarmDecision(remindedEarlier, armed, due, now))
    }

    @Test
    fun `reminded ends a finished snooze but leaves updatedAt alone otherwise`() {
        val at = instant(10, 7, 20)
        val active = rent.reminded(at)
        assertEquals(at.toEpochMilli(), active.lastRemindedAt)
        assertEquals(rent.updatedAt, active.updatedAt)

        val snoozed = rent.copy(status = TaskStatus.SNOOZED, snoozedUntil = at.toEpochMilli())
        val woken = snoozed.reminded(at)
        assertEquals(TaskStatus.ACTIVE, woken.status)
        assertNull(woken.snoozedUntil)
        assertEquals(at.toEpochMilli(), woken.updatedAt)
        assertEquals(at.toEpochMilli(), woken.lastRemindedAt)

        // "Fire now" from the debug screen while a snooze is still pending keeps the snooze.
        val stillSnoozed = rent.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 8)).reminded(at)
        assertEquals(TaskStatus.SNOOZED, stillSnoozed.status)
    }

    @Test
    fun `snoozing needs an open task and a future time`() {
        val now = instant(10, 7, 12)
        val until = instant(10, 7, 13)
        val snoozed = rent.snoozed(until, now)!!
        assertEquals(TaskStatus.SNOOZED, snoozed.status)
        assertEquals(until.toEpochMilli(), snoozed.snoozedUntil)
        assertEquals(now.toEpochMilli(), snoozed.updatedAt)
        assertNull(rent.copy(status = TaskStatus.DONE).snoozed(until, now))
        assertNull(rent.snoozed(now, now))
    }

    @Test
    fun `long lead added late - reminded the next morning, not on the due day`() {
        // A passport with a 30-day lead, added 25 days before it expires.
        val added = millis(10, 7, 14)
        val passport = rent.copy(
            title = "Passport", dueAt = millis(11, 1), leadMinutes = 30 * day, createdAt = added, updatedAt = added,
        )
        assertEquals(r(ReminderSlot.FIRST, millis(10, 8)), plan(passport, instant(10, 7, 14)).first())
        // A bill with a 3-day lead, added two days before it's due.
        val bill = rent.copy(dueAt = millis(10, 9), createdAt = added, updatedAt = added)
        assertEquals(r(ReminderSlot.FIRST, millis(10, 8)), plan(bill, instant(10, 7, 14)).first())
    }

    @Test
    fun `long lead added just before 9 AM - never an instant ping`() {
        val added = millis(10, 7, 8, 30)
        val task = rent.copy(dueAt = millis(10, 20), leadMinutes = 30 * day, createdAt = added, updatedAt = added)
        assertEquals(r(ReminderSlot.FIRST, millis(10, 8)), plan(task, instant(10, 7, 8, 30)).first())
    }

    @Test
    fun `lead window reminder doesn't move as time passes`() {
        val added = millis(10, 7, 14)
        val task = rent.copy(dueAt = millis(10, 8, 18), allDay = false, createdAt = added, updatedAt = added)
        val atCreation = plan(task, instant(10, 7, 14)).first()
        // Late that evening the due time is under a day away, but the rule was decided at the edit.
        assertEquals(atCreation, plan(task, instant(10, 7, 23)).first())
        assertEquals(r(ReminderSlot.FIRST, millis(10, 8)), atCreation)
    }

    @Test
    fun `lead window reminder that was missed is caught up`() {
        val added = millis(10, 7, 14)
        val task = rent.copy(dueAt = millis(10, 20), leadMinutes = 30 * day, createdAt = added, updatedAt = added)
        // The phone was off at 09:00 on the 8th.
        val now = instant(10, 8, 11)
        assertEquals(c(ReminderSlot.FIRST, now.toEpochMilli() + CATCH_UP_DELAY_MS), plan(task, now).first())
    }

    @Test
    fun `lead window rule - due within a day of the edit means the due time`() {
        assertEquals(millis(10, 8, 9), leadWindowReminder(millis(10, 7, 10), millis(10, 8, 9), kolkata))
        assertEquals(millis(10, 8), leadWindowReminder(millis(10, 7, 8), millis(10, 9), kolkata))
        // Never later than the due time itself.
        assertEquals(millis(10, 8, 9), leadWindowReminder(millis(10, 7, 8, 30), millis(10, 8, 9), kolkata))
    }

    @Test
    fun `a pending catch-up keeps its time instead of moving forward`() {
        val now = instant(10, 7, 11)
        val pending = now.toEpochMilli() + 20_000
        assertEquals(c(ReminderSlot.FIRST, pending), plan(rent, now, pendingCatchUp = pending).first())
        // One that's already past, or further away than a catch-up ever is, is ignored.
        val fresh = c(ReminderSlot.FIRST, now.toEpochMilli() + CATCH_UP_DELAY_MS)
        assertEquals(fresh, plan(rent, now, pendingCatchUp = now.toEpochMilli() - 1).first())
        assertEquals(fresh, plan(rent, now, pendingCatchUp = now.toEpochMilli() + 10 * CATCH_UP_DELAY_MS).first())
        // Re-planning 30 s later doesn't push it out.
        val later = now.plusSeconds(30)
        val first = plan(rent, now).first()
        assertEquals(first, plan(rent, later, pendingCatchUp = first.at).first())
    }

    private fun plan(task: Task, now: Instant, pendingCatchUp: Long?) = reminderPlan(task, now, kolkata, pendingCatchUp)

    @Test
    fun `only each task's earliest alarm is armed, soonest first, capped`() {
        val plans = listOf(
            1L to listOf(r(ReminderSlot.FIRST, 300), r(ReminderSlot.NAG, 900)),
            2L to listOf(r(ReminderSlot.NAG, 100)),
            3L to emptyList(),
            4L to listOf(r(ReminderSlot.DUE, 200), r(ReminderSlot.NAG, 250)),
        )
        assertEquals(
            listOf(2L to r(ReminderSlot.NAG, 100), 4L to r(ReminderSlot.DUE, 200), 1L to r(ReminderSlot.FIRST, 300)),
            earliestAlarms(plans, limit = 10),
        )
        assertEquals(listOf(2L to r(ReminderSlot.NAG, 100), 4L to r(ReminderSlot.DUE, 200)), earliestAlarms(plans, limit = 2))
    }

    @Test
    fun `notification buttons only apply to the occurrence that was shown`() {
        val shownDue = rent.dueAt
        assertTrue(rent.matchesShownReminder(shownDue))
        assertTrue(rent.copy(status = TaskStatus.SNOOZED).matchesShownReminder(shownDue))
        // Second tap on Done: a recurring task has moved to next month.
        val nextMonth = rent.copy(recurrence = "MONTHLY:10").afterCompletion(instant(10, 10, 10), kolkata)
        assertEquals(millis(11, 10), nextMonth.dueAt)
        assertFalse(nextMonth.matchesShownReminder(shownDue))
        // A one-off task is already done.
        assertFalse(rent.copy(status = TaskStatus.DONE).matchesShownReminder(shownDue))
        // An undated task (debug "fire now") matches its own null.
        assertTrue(rent.copy(dueAt = null).matchesShownReminder(null))
    }
}
