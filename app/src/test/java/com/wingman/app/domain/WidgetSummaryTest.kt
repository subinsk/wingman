package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class WidgetSummaryTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    /** Wed 7 Oct 2026, 14:30 in Kolkata. */
    private val now: Instant = at(7, 14, 30)

    private fun at(d: Int, h: Int = 9, min: Int = 0, month: Int = 10, zone: ZoneId = kolkata): Instant =
        ZonedDateTime.of(2026, month, d, h, min, 0, 0, zone).toInstant()

    private fun local(d: Int, h: Int = 9, min: Int = 0, month: Int = 10) = at(d, h, min, month).toEpochMilli()

    private fun task(
        id: Long,
        dueAt: Long? = null,
        allDay: Boolean = false,
        importance: Int = Importance.NORMAL,
        status: TaskStatus = TaskStatus.ACTIVE,
        snoozedUntil: Long? = null,
        title: String = "Task $id",
    ) = Task(
        id = id,
        title = title,
        importance = importance,
        dueAt = dueAt,
        allDay = allDay,
        status = status,
        snoozedUntil = snoozedUntil,
        createdAt = 0,
        updatedAt = 100 + id,
    )

    private fun summary(vararg tasks: Task, at: Instant = now) = widgetSummary(tasks.toList(), at, kolkata)

    // --- Top 5 ---

    @Test
    fun `shows the top five by priority score, overdue first`() {
        val tasks = listOf(
            task(1, dueAt = local(20)), // later
            task(2, dueAt = local(5), importance = Importance.LOW), // overdue, low importance
            task(3, dueAt = local(7, 18)), // today 6 PM
            task(4, dueAt = null), // undated
            task(5, dueAt = local(9), importance = Importance.HIGH), // in 2 days, important
            task(6, dueAt = local(7, 21), importance = Importance.HIGH), // tonight, important
            task(7, dueAt = local(8, 10)), // tomorrow
        )
        val rows = widgetSummary(tasks, now, kolkata).rows
        // 2 (overdue), 6 (3 × 6 = 18), then 3 and 5 tie at 12 and the earlier due wins, then 7 (2 × 4 = 8).
        assertEquals(listOf(2L, 6L, 3L, 5L, 7L), rows.map { it.taskId })
    }

    @Test
    fun `fewer than five tasks shows them all, none shows none`() {
        assertEquals(2, summary(task(1, dueAt = local(8)), task(2)).rows.size)
        assertEquals(emptyList<WidgetRow>(), summary().rows)
    }

    @Test
    fun `the row limit can be lowered for short widgets`() {
        val tasks = (1L..5L).map { task(it, dueAt = local(8, it.toInt())) }
        assertEquals(listOf(1L, 2L), widgetSummary(tasks, now, kolkata, maxRows = 2).rows.map { it.taskId })
    }

    @Test
    fun `rows carry title, label and the occurrence the tap sends back`() {
        val row = summary(task(1, dueAt = local(7, 18), title = "Call the plumber")).rows.single()
        assertEquals(WidgetRow(1, "Call the plumber", "Today 6 PM", DueTone.SOON, local(7, 18)), row)
    }

    @Test
    fun `labels follow DueLabel, undated tasks get none`() {
        val labels = summary(
            task(1, dueAt = local(5)),
            task(2, dueAt = local(7, 18)),
            task(3, dueAt = local(10)),
            task(4, dueAt = local(16)),
            task(5),
        ).rows.associate { it.taskId to it.label }
        assertEquals("Overdue 2d", labels[1])
        assertEquals("Today 6 PM", labels[2])
        assertEquals("In 3 days", labels[3])
        assertEquals("Fri 16 Oct", labels[4])
        assertEquals("", labels[5])
    }

    // --- Status line ---

    @Test
    fun `status wording`() {
        assertEquals("All clear today", widgetStatus(0))
        assertEquals("1 thing needs you", widgetStatus(1))
        assertEquals("2 things need you", widgetStatus(2))
        assertEquals("12 things need you", widgetStatus(12))
    }

    @Test
    fun `needs you counts overdue and due today, nothing later`() {
        val tasks = listOf(
            task(1, dueAt = local(5)), // overdue
            task(2, dueAt = local(7, 10)), // earlier today: overdue
            task(3, dueAt = local(7, 18)), // later today
            task(4, dueAt = local(7), allDay = true), // all-day today (its 09:00 has passed, still today)
            task(5, dueAt = local(8, 0, 0)), // tomorrow just after midnight
            task(6), // undated
            task(7, dueAt = local(6), allDay = true), // all-day yesterday: overdue
        )
        assertEquals(5, needsYouCount(tasks, now, kolkata))
        assertEquals("5 things need you", widgetSummary(tasks, now, kolkata).status)
    }

    @Test
    fun `needs you counts every task, not just the five shown`() {
        val tasks = (1L..8L).map { task(it, dueAt = local(it.toInt().coerceAtMost(6))) }
        val summary = widgetSummary(tasks, now, kolkata)
        assertEquals(5, summary.rows.size)
        assertEquals("8 things need you", summary.status)
    }

    @Test
    fun `nothing today or overdue is all clear`() {
        assertEquals("All clear today", summary(task(1, dueAt = local(9)), task(2)).status)
        assertEquals("All clear today", summary().status)
    }

    @Test
    fun `a snoozed overdue task counts at its snooze time`() {
        val toTomorrow = task(1, dueAt = local(5), status = TaskStatus.SNOOZED, snoozedUntil = local(8, 9))
        val toTonight = task(2, dueAt = local(5), status = TaskStatus.SNOOZED, snoozedUntil = local(7, 20))
        assertEquals(1, needsYouCount(listOf(toTomorrow, toTonight), now, kolkata))
        // A snooze that has ended (alarm not handled yet) is overdue again.
        val ended = task(3, dueAt = local(5), status = TaskStatus.SNOOZED, snoozedUntil = local(7, 14))
        assertEquals(1, needsYouCount(listOf(ended), now, kolkata))
    }

    // --- Tone ---

    @Test
    fun `tone per row`() {
        assertEquals(DueTone.OVERDUE, task(1, dueAt = local(5)).dueTone(now, kolkata))
        assertEquals(DueTone.OVERDUE, task(1, dueAt = local(7, 14, 29)).dueTone(now, kolkata))
        assertEquals(DueTone.OVERDUE, task(1, dueAt = local(6), allDay = true).dueTone(now, kolkata))
        assertEquals(DueTone.SOON, task(1, dueAt = now.toEpochMilli()).dueTone(now, kolkata))
        assertEquals(DueTone.SOON, task(1, dueAt = local(7, 18)).dueTone(now, kolkata))
        assertEquals(DueTone.SOON, task(1, dueAt = local(7), allDay = true).dueTone(now, kolkata))
        assertEquals(DueTone.SOON, task(1, dueAt = local(8, 23, 59)).dueTone(now, kolkata))
        assertEquals(DueTone.LATER, task(1, dueAt = local(9, 0, 0)).dueTone(now, kolkata))
        assertEquals(DueTone.LATER, task(1, dueAt = local(30)).dueTone(now, kolkata))
        assertEquals(DueTone.LATER, task(1).dueTone(now, kolkata))
    }

    @Test
    fun `a snoozed overdue task takes the tone of its snooze`() {
        val snoozed = task(1, dueAt = local(5), status = TaskStatus.SNOOZED, snoozedUntil = local(7, 15, 30))
        assertEquals(DueTone.SOON, snoozed.dueTone(now, kolkata))
        assertEquals("Today 3:30 PM", snoozed.toWidgetRow(now, kolkata).label)
    }

    // --- Next label change ---

    private val margin = Duration.ofSeconds(5)

    @Test
    fun `with nothing timed, there's no change during the day`() {
        assertEquals(null, summary().nextChangeAt)
        assertEquals(null, summary(task(1), task(2, dueAt = local(9), allDay = true)).nextChangeAt)
    }

    @Test
    fun `a timed task due later today changes when it turns overdue`() {
        val tasks = listOf(task(1, dueAt = local(7, 18)), task(2, dueAt = local(7, 16)))
        assertEquals(at(7, 16).plus(margin), nextLabelChange(tasks, now))
        assertEquals(at(7, 16).plus(margin), widgetSummary(tasks, now, kolkata).nextChangeAt)
    }

    @Test
    fun `due times already past don't count, later days do`() {
        val tasks = listOf(task(1, dueAt = local(7, 10)), task(2, dueAt = local(8, 10)))
        assertEquals(at(8, 10).plus(margin), nextLabelChange(tasks, now))
    }

    @Test
    fun `a due time exactly now still counts, it hasn't passed yet`() {
        val tasks = listOf(task(1, dueAt = now.toEpochMilli()))
        assertEquals(now.plus(margin), nextLabelChange(tasks, now))
    }

    @Test
    fun `a snooze ending changes the widget`() {
        val snoozed = task(1, dueAt = local(20), status = TaskStatus.SNOOZED, snoozedUntil = local(7, 15))
        assertEquals(at(7, 15).plus(margin), nextLabelChange(listOf(snoozed), now))
    }

    @Test
    fun `a snoozed all-day task changes when its snooze ends`() {
        val snoozed =
            task(1, dueAt = local(5), allDay = true, status = TaskStatus.SNOOZED, snoozedUntil = local(7, 20))
        assertEquals(at(7, 20).plus(margin), nextLabelChange(listOf(snoozed), now))
    }

    // --- Ring tap guard ---

    @Test
    fun `a ring tap applies while the task is open on the occurrence the row showed`() {
        val rent = task(1, dueAt = local(5))
        assertEquals(true, rent.canCompleteFromWidget(local(5)))
        val snoozed = rent.copy(status = TaskStatus.SNOOZED, snoozedUntil = local(7, 20))
        assertEquals(true, snoozed.canCompleteFromWidget(local(5)))
        assertEquals(true, task(2).canCompleteFromWidget(null)) // undated
    }

    @Test
    fun `bookkeeping that bumps updatedAt doesn't refuse the tap`() {
        // A reminder firing after a snooze puts the task back to ACTIVE and bumps updatedAt; same occurrence.
        val reminded = task(1, dueAt = local(5)).copy(updatedAt = 999, lastRemindedAt = local(7, 14))
        assertEquals(true, reminded.canCompleteFromWidget(local(5)))
    }

    @Test
    fun `a ring tap is refused once the task moved on or finished`() {
        val rent = task(1, dueAt = local(5))
        assertEquals(false, rent.copy(dueAt = local(5, month = 11)).canCompleteFromWidget(local(5))) // next month
        assertEquals(false, rent.copy(status = TaskStatus.DONE).canCompleteFromWidget(local(5)))
        assertEquals(false, rent.canCompleteFromWidget(null))
    }

    @Test
    fun `midnight run is today's if it's still ahead`() {
        assertEquals(at(7, 0, 1), nextMidnightRun(at(7, 0, 0), kolkata))
        assertEquals(at(8, 0, 1), nextMidnightRun(at(7, 0, 1), kolkata))
        assertEquals(at(8, 0, 1), nextMidnightRun(at(7, 23, 59), kolkata))
        assertEquals(at(1, 0, 1, month = 11), nextMidnightRun(at(31, 22), kolkata))
    }

    @Test
    fun `midnight run follows the zone it's computed in`() {
        val london = ZoneId.of("Europe/London")
        // 14:30 in Kolkata is 10:00 in London; London's next 00:01 is 4:31 AM in Kolkata.
        val next = nextMidnightRun(now, london)
        assertEquals(ZonedDateTime.of(2026, 10, 8, 0, 1, 0, 0, london).toInstant(), next)
        assertEquals(ZonedDateTime.of(2026, 10, 8, 4, 31, 0, 0, kolkata).toInstant(), next)
    }

    @Test
    fun `a midnight skipped by DST moves the run past the gap`() {
        // Santiago springs forward at 00:00 on 6 Sep 2026: 00:00–00:59 don't exist.
        val santiago = ZoneId.of("America/Santiago")
        val evening = ZonedDateTime.of(2026, 9, 5, 22, 0, 0, 0, santiago).toInstant()
        val next = nextMidnightRun(evening, santiago).atZone(santiago)
        assertEquals(6, next.dayOfMonth)
        assertEquals(1, next.hour)
        assertEquals(1, next.minute)
    }
}
