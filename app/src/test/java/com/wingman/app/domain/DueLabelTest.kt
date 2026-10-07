package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class DueLabelTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    private fun instant(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Instant =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, kolkata).toInstant()

    private fun millis(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = instant(y, m, d, h, min).toEpochMilli()

    /** Wed 7 Oct 2026, 14:30. */
    private val now = instant(2026, 10, 7, 14, 30)

    private fun label(dueAt: Long?, allDay: Boolean = false, at: Instant = now) = dueLabel(dueAt, allDay, at, kolkata)

    @Test
    fun `no date`() {
        val result = label(null)
        assertEquals("No date", result.text)
        assertFalse(result.isOverdue)
    }

    @Test
    fun `overdue earlier today has no day count`() {
        val result = label(millis(2026, 10, 7, 14, 29))
        assertEquals(DueLabel("Overdue", "overdue", isOverdue = true), result)
    }

    @Test
    fun `overdue on earlier days counts calendar days`() {
        assertEquals(DueLabel("Overdue 2d", "2 days late", true), label(millis(2026, 10, 5, 9), allDay = true))
        assertEquals(DueLabel("Overdue 1d", "1 day late", true), label(millis(2026, 10, 6, 23, 59)))
        // Just after midnight, something due late last night is one day overdue.
        assertEquals("Overdue 1d", label(millis(2026, 10, 6, 23, 0), at = instant(2026, 10, 7, 0, 30)).text)
        assertEquals("Overdue 30d", label(millis(2026, 9, 7, 9)).text)
    }

    @Test
    fun `due exactly now is not overdue`() {
        val result = label(now.toEpochMilli())
        assertFalse(result.isOverdue)
        assertEquals("Today 2:30 PM", result.text)
    }

    @Test
    fun `today`() {
        assertEquals(DueLabel("Today 6 PM", "today at 6 PM", false), label(millis(2026, 10, 7, 18)))
        assertEquals("Today 6:45 PM", label(millis(2026, 10, 7, 18, 45)).text)
        assertEquals(DueLabel("Today 9 PM", "tonight at 9 PM", false), label(millis(2026, 10, 7, 21)))
        assertEquals("Today 11:59 PM", label(millis(2026, 10, 7, 23, 59)).text)
        // All-day today, before 09:00.
        assertEquals(
            DueLabel("Today", "today", false),
            label(millis(2026, 10, 7, 9), allDay = true, at = instant(2026, 10, 7, 8, 0)),
        )
    }

    @Test
    fun `tomorrow`() {
        assertEquals(DueLabel("Tomorrow 9 AM", "tomorrow at 9 AM", false), label(millis(2026, 10, 8, 9)))
        assertEquals("Tomorrow 12:05 AM", label(millis(2026, 10, 8, 0, 5)).text)
        assertEquals(DueLabel("Tomorrow", "tomorrow", false), label(millis(2026, 10, 8, 9), allDay = true))
    }

    @Test
    fun `in N days from 2 up to 6`() {
        assertEquals(DueLabel("In 2 days", "in 2 days", false), label(millis(2026, 10, 9, 9)))
        assertEquals("In 3 days", label(millis(2026, 10, 10, 9), allDay = true).text)
        assertEquals("In 6 days", label(millis(2026, 10, 13, 23, 59)).text)
    }

    @Test
    fun `a week or more shows the date`() {
        assertEquals(DueLabel("Wed 14 Oct", "due Wed 14 Oct", false), label(millis(2026, 10, 14, 0, 0)))
        assertEquals("Fri 30 Oct", label(millis(2026, 10, 30, 9), allDay = true).text)
        assertEquals("Thu 31 Dec", label(millis(2026, 12, 31, 9)).text)
    }

    @Test
    fun `another year adds the year`() {
        assertEquals("Fri 8 Jan 2027", label(millis(2027, 1, 8, 9)).text)
    }

    @Test
    fun `task label uses a pending snooze as a timed due`() {
        val task = Task(
            id = 1, title = "Pay rent", dueAt = millis(2026, 10, 5, 9), allDay = true,
            status = TaskStatus.SNOOZED, snoozedUntil = millis(2026, 10, 7, 18),
            createdAt = 0, updatedAt = 0,
        )
        assertEquals("Today 6 PM", task.dueLabel(now, kolkata).text)
        val expired = task.copy(snoozedUntil = millis(2026, 10, 7, 10))
        assertTrue(expired.dueLabel(now, kolkata).isOverdue)
        assertEquals("Overdue 2d", expired.dueLabel(now, kolkata).text)
    }

    @Test
    fun `clock and day formats`() {
        assertEquals("9 AM", formatClock(java.time.LocalTime.of(9, 0)))
        assertEquals("12 PM", formatClock(java.time.LocalTime.NOON))
        assertEquals("12:30 AM", formatClock(java.time.LocalTime.of(0, 30)))
        val today = java.time.LocalDate.of(2026, 10, 7)
        assertEquals("Mon 5 Oct", formatDay(java.time.LocalDate.of(2026, 10, 5), today))
        assertEquals("Sun 5 Oct 2025", formatDay(java.time.LocalDate.of(2025, 10, 5), today))
    }

    @Test
    fun `an all-day task is today all day and overdue from the next day`() {
        // 14:30, past the 09:00 anchor.
        assertEquals(DueLabel("Today", "today", false), label(millis(2026, 10, 7, 9), allDay = true))
        assertEquals(
            DueLabel("Today", "today", false),
            label(millis(2026, 10, 7, 9), allDay = true, at = instant(2026, 10, 7, 23, 59)),
        )
        assertEquals(
            DueLabel("Overdue 1d", "1 day late", true),
            label(millis(2026, 10, 7, 9), allDay = true, at = instant(2026, 10, 8, 0, 1)),
        )
    }
}
