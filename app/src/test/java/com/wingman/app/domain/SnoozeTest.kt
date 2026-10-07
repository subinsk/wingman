package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class SnoozeTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    private fun instant(d: Int, h: Int, min: Int = 0, m: Int = 10, y: Int = 2026): Instant =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, kolkata).toInstant()

    @Test
    fun `snooze 1h is an hour from now`() {
        assertEquals(instant(7, 15, 30), Snooze.oneHour(instant(7, 14, 30)))
    }

    @Test
    fun `tomorrow 9 AM is always the next calendar day`() {
        assertEquals(instant(8, 9), Snooze.tomorrowMorning(instant(7, 14, 30), kolkata))
        // At 2 AM the button still says "Tomorrow", so it's not today's 9 AM.
        assertEquals(instant(8, 9), Snooze.tomorrowMorning(instant(7, 2), kolkata))
        assertEquals(instant(8, 9), Snooze.tomorrowMorning(instant(7, 23, 59), kolkata))
        // Month and year ends.
        assertEquals(instant(1, 9, m = 11), Snooze.tomorrowMorning(instant(31, 18), kolkata))
        assertEquals(instant(1, 9, m = 1, y = 2027), Snooze.tomorrowMorning(instant(31, 18, m = 12), kolkata))
    }

    @Test
    fun `remind me tonight is 8 PM until 8 PM, then tomorrow 9 AM`() {
        val afternoon = Snooze.tonight(instant(7, 14, 30), kolkata)
        assertEquals(instant(7, 20), afternoon.at)
        assertEquals("Remind me tonight", afternoon.label)

        assertEquals(instant(7, 20), Snooze.tonight(instant(7, 19, 59), kolkata).at)

        val atEight = Snooze.tonight(instant(7, 20), kolkata)
        assertEquals(instant(8, 9), atEight.at)
        assertEquals("Remind me tomorrow", atEight.label)

        assertEquals(instant(8, 9), Snooze.tonight(instant(7, 23, 30), kolkata).at)
    }

    @Test
    fun `tomorrow 9 AM is 9 AM local across a DST change`() {
        val ny = ZoneId.of("America/New_York")
        val sat = ZonedDateTime.of(2026, 10, 31, 22, 0, 0, 0, ny).toInstant()
        val result = Snooze.tomorrowMorning(sat, ny).atZone(ny)
        assertEquals(1, result.dayOfMonth)
        assertEquals(9, result.hour)
    }
}
