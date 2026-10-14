package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class MorningBriefTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    /** Thu 8 Oct 2026, 08:00 in Kolkata. */
    private val now: Instant = at(8, 8)

    private fun at(d: Int, h: Int = 9, min: Int = 0, month: Int = 10, zone: ZoneId = kolkata): Instant =
        ZonedDateTime.of(2026, month, d, h, min, 0, 0, zone).toInstant()

    private fun task(
        id: Long,
        title: String,
        due: Instant? = null,
        allDay: Boolean = false,
        importance: Int = Importance.NORMAL,
        status: TaskStatus = TaskStatus.ACTIVE,
        snoozedUntil: Instant? = null,
        kind: TaskKind = TaskKind.TASK,
    ) = Task(
        id = id,
        title = title,
        kind = kind,
        importance = importance,
        dueAt = due?.toEpochMilli(),
        allDay = allDay,
        status = status,
        snoozedUntil = snoozedUntil?.toEpochMilli(),
        createdAt = 0,
        updatedAt = 1,
    )

    private fun brief(vararg tasks: Task, at: Instant = now) = morningBrief(tasks.toList(), at, kolkata)

    @Test
    fun `the spec's example`() {
        val brief = brief(
            task(3, "Call the plumber", due = at(8, 18)),
            task(2, "Curd expires", due = at(8), allDay = true, kind = TaskKind.EXPIRY),
            task(1, "Pay rent", due = at(6), allDay = true, importance = Importance.HIGH, kind = TaskKind.BILL),
        )
        assertEquals("Morning! 3 things today", brief.title)
        assertEquals("Pay rent (2 days late), Curd expires, Call the plumber at 6 PM.", brief.body)
        assertEquals(3, brief.count)
        assertFalse(brief.allClear)
    }

    @Test
    fun `one thing, one day late`() {
        val brief = brief(task(1, "Pay rent", due = at(7), allDay = true))
        assertEquals("Morning! 1 thing today", brief.title)
        assertEquals("Pay rent (1 day late).", brief.body)
    }

    @Test
    fun `a timed task earlier today says when it was`() {
        val brief = brief(task(1, "Call Sam", due = at(8, 7, 30)))
        assertEquals("Call Sam (was 7:30 AM).", brief.body)
    }

    @Test
    fun `later this week and undated tasks aren't in it`() {
        val brief = brief(
            task(1, "Water bill", due = at(10)),
            task(2, "Learn guitar"),
            task(3, "Buy milk", due = at(8, 20)),
        )
        assertEquals("Morning! 1 thing today", brief.title)
        assertEquals("Buy milk at 8 PM.", brief.body)
    }

    @Test
    fun `more than four are summed up`() {
        val tasks = (1L..6L).map { task(it, "Thing $it", due = at(8, 9 + it.toInt())) }.toTypedArray()
        val brief = brief(*tasks)
        assertEquals("Morning! 6 things today", brief.title)
        assertEquals("Thing 1 at 10 AM, Thing 2 at 11 AM, Thing 3 at 12 PM, Thing 4 at 1 PM, and 2 more.", brief.body)
        assertEquals(6, brief.count)
    }

    @Test
    fun `all clear names tomorrow's first thing`() {
        val brief = brief(task(1, "Water bill", due = at(9, 10)), task(2, "Renew passport", due = at(20), allDay = true))
        assertEquals("Morning! All clear today", brief.title)
        assertEquals("Nothing due today. Tomorrow: Water bill at 10 AM.", brief.body)
        assertTrue(brief.allClear)
        assertEquals(0, brief.count)
    }

    @Test
    fun `all clear with nothing tomorrow either`() {
        val brief = brief(task(1, "Renew passport", due = at(20), allDay = true))
        assertEquals("Nothing due today. Enjoy it, I've got your back.", brief.body)
        assertEquals("Morning! All clear today", brief(at = now).title)
    }

    @Test
    fun `a snooze counts at its snooze time`() {
        val laterToday = brief(
            task(1, "Electricity bill", due = at(5), allDay = true, status = TaskStatus.SNOOZED, snoozedUntil = at(8, 15)),
        )
        assertEquals("Electricity bill at 3 PM.", laterToday.body)

        val tomorrow = brief(
            task(1, "Electricity bill", due = at(5), allDay = true, status = TaskStatus.SNOOZED, snoozedUntil = at(9, 9)),
        )
        assertEquals("Morning! All clear today", tomorrow.title)
        assertEquals("Nothing due today. Tomorrow: Electricity bill at 9 AM.", tomorrow.body)
    }

    @Test
    fun `a long title is shortened`() {
        val title = "Submit the quarterly expense report with every single receipt attached"
        val body = brief(task(1, title, due = at(8), allDay = true)).body
        assertEquals(BRIEF_TITLE_CHARS + 1, body.length) // shortened title + "."
        assertTrue(body.endsWith("…."))
    }

    @Test
    fun `the greeting follows the time it goes out`() {
        assertEquals("Afternoon! All clear today", brief(at = at(8, 13)).title)
        assertEquals("Evening! All clear today", brief(at = at(8, 18)).title)
        assertEquals("Morning!", briefGreeting(LocalTime.of(11, 59)))
        assertEquals("Afternoon!", briefGreeting(LocalTime.NOON))
        assertEquals("Evening!", briefGreeting(LocalTime.of(17, 0)))
    }

    // --- nextBriefAt ---

    private val eight = LocalTime.of(8, 0)

    @Test
    fun `before the time, today`() {
        assertEquals(at(8, 8), nextBriefAt(at(8, 7), kolkata, eight, lastPostedOn = null))
    }

    @Test
    fun `missed this morning, now, once`() {
        val late = at(8, 9, 30)
        assertEquals(late, nextBriefAt(late, kolkata, eight, lastPostedOn = LocalDate.of(2026, 10, 7)))
        assertEquals(at(9, 8), nextBriefAt(late, kolkata, eight, lastPostedOn = LocalDate.of(2026, 10, 8)))
    }

    @Test
    fun `too late to catch up, tomorrow`() {
        assertEquals(at(9, 8), nextBriefAt(at(8, 11, 1), kolkata, eight, lastPostedOn = null))
        assertEquals(at(9, 8), nextBriefAt(at(8, 23, 59), kolkata, eight, lastPostedOn = null))
    }

    @Test
    fun `exactly at the time and not sent yet, now`() {
        assertEquals(at(8, 8), nextBriefAt(at(8, 8), kolkata, eight, lastPostedOn = null))
    }

    // --- briefHandledDayOnChange ---

    @Test
    fun `switching on after today's time marks today handled, so a catch-up re-arm doesn't post it`() {
        val enabledAt = at(8, 8, 30)
        val handled = briefHandledDayOnChange(enabledAt, kolkata, eight)
        assertEquals(LocalDate.of(2026, 10, 8), handled)
        // App start, boot or the sweep re-arms with catch-up a little later: tomorrow, not now.
        assertEquals(at(9, 8), nextBriefAt(at(8, 9), kolkata, eight, lastPostedOn = handled))
        // Without the record, that re-arm would have posted it straight away (the bug).
        assertEquals(at(8, 9), nextBriefAt(at(8, 9), kolkata, eight, lastPostedOn = null))
    }

    @Test
    fun `a time still ahead today needs nothing recorded`() {
        assertEquals(null, briefHandledDayOnChange(at(8, 7), kolkata, eight))
        assertEquals(null, briefHandledDayOnChange(at(8, 7), kolkata, LocalTime.of(23, 59)))
    }

    @Test
    fun `a skip recorded on a settings change holds through a catch-up re-arm and a delivery`() {
        val oct8 = LocalDate.of(2026, 10, 8)
        // Switched on at 08:30 with an 08:00 brief: today is skipped, so the app-start re-arm at 09:00 says tomorrow.
        assertEquals(at(9, 8), nextBriefAt(at(8, 9), kolkata, eight, lastPostedOn = null, skippedOn = oct8))
        // A stray delivery for today (an old alarm) doesn't post either; one for yesterday still does.
        assertFalse(briefDelivery(at(8, 8), at(8, 8, 30), kolkata, lastPostedOn = null, skippedOn = oct8).post)
        assertTrue(briefDelivery(at(7, 22), at(8, 7), kolkata, lastPostedOn = null, skippedOn = oct8).post)
    }

    @Test
    fun `switched on late, then moved to later today, today's brief still goes out`() {
        val ten = LocalTime.of(10, 0)
        // 08:30: on, with 08:00 → skip 8 Oct. 09:30: moved to 10:00, still ahead → the skip is cleared (null).
        assertEquals(LocalDate.of(2026, 10, 8), briefHandledDayOnChange(at(8, 8, 30), kolkata, eight))
        val skip = briefHandledDayOnChange(at(8, 9, 30), kolkata, ten)
        assertEquals(null, skip)
        assertEquals(at(8, 10), nextBriefAt(at(8, 9, 30), kolkata, ten, lastPostedOn = null, skippedOn = skip))
        assertEquals(
            BriefDelivery(LocalDate.of(2026, 10, 8), post = true),
            briefDelivery(at(8, 10), at(8, 10), kolkata, lastPostedOn = null, skippedOn = skip),
        )
    }

    @Test
    fun `a brief that really went out today isn't sent again when the time moves later`() {
        val oct8 = LocalDate.of(2026, 10, 8)
        // Posted at 08:00, moved to 10:00 at 09:30 (no skip): armed for 10:00, but that delivery doesn't post.
        assertFalse(briefDelivery(at(8, 10), at(8, 10), kolkata, lastPostedOn = oct8, skippedOn = null).post)
        // And a catch-up re-arm after 10:00 goes to tomorrow.
        assertEquals(at(9, 10), nextBriefAt(at(8, 11), kolkata, LocalTime.of(10, 0), lastPostedOn = oct8))
    }

    @Test
    fun `exactly at the time counts as passed`() {
        assertEquals(LocalDate.of(2026, 10, 8), briefHandledDayOnChange(at(8, 8), kolkata, eight))
    }

    // --- briefDelivery ---

    @Test
    fun `an on-time delivery posts for its day`() {
        assertEquals(BriefDelivery(LocalDate.of(2026, 10, 8), post = true), briefDelivery(at(8, 8), at(8, 8, 0), kolkata, null))
    }

    @Test
    fun `a late delivery counts for the day it was set for, and doesn't use up today's`() {
        // A 22:00 brief held back by Doze until 07:00 the next morning.
        val late = briefDelivery(at(7, 22), at(8, 7), kolkata, lastPostedOn = LocalDate.of(2026, 10, 6))
        assertEquals(LocalDate.of(2026, 10, 7), late.day)
        assertTrue(late.post) // 9 hours late: still worth showing
        // Tonight's then goes out as usual.
        assertEquals(at(8, 22), nextBriefAt(at(8, 7), kolkata, LocalTime.of(22, 0), late.day))
    }

    @Test
    fun `more than 12 hours late is dropped`() {
        val stale = briefDelivery(at(7, 8), at(8, 8, 30), kolkata, null)
        assertEquals(LocalDate.of(2026, 10, 7), stale.day)
        assertFalse(stale.post)
    }

    @Test
    fun `a second delivery for the same day doesn't post again`() {
        assertFalse(briefDelivery(at(8, 8), at(8, 8, 1), kolkata, LocalDate.of(2026, 10, 8)).post)
    }

    @Test
    fun `no scheduled time, or one in the future after a clock change, means now`() {
        assertEquals(BriefDelivery(LocalDate.of(2026, 10, 8), post = true), briefDelivery(null, at(8, 9), kolkata, null))
        assertEquals(BriefDelivery(LocalDate.of(2026, 10, 8), post = true), briefDelivery(at(9, 8), at(8, 9), kolkata, null))
    }

    @Test
    fun `a time in a DST gap moves forward`() {
        val ny = ZoneId.of("America/New_York")
        // 8 Mar 2026: clocks jump from 02:00 to 03:00.
        val before = ZonedDateTime.of(2026, 3, 8, 1, 0, 0, 0, ny).toInstant()
        val expected = ZonedDateTime.of(2026, 3, 8, 3, 30, 0, 0, ny).toInstant()
        assertEquals(expected, nextBriefAt(before, ny, LocalTime.of(2, 30), lastPostedOn = null))
    }
}
