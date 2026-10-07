package com.wingman.app.ai.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** The spec's conventions and the documented deviations. Full parity with the Python is in [GoldenTest]. */
class HintsTest {
    private val wed = LocalDateTime.of(2026, 10, 7, 14, 30) // Wed 7 Oct 2026

    private fun h(text: String, now: LocalDateTime = wed) = Hints.hints(text, now)

    @Test
    fun `relative days in English and Hinglish`() {
        assertEquals("tomorrow/kal = 2026-10-08", h("call the plumber tomorrow"))
        assertEquals("tomorrow/kal = 2026-10-08; 4 baje = 16:00", h("electrician kal 4 baje aayega"))
        assertEquals("kal (past) = 2026-10-06", h("kal bill bhar diya"))
        assertEquals("parso = 2026-10-09", h("parso party hai"))
        assertEquals("today = 2026-10-07; tonight = 21:00", h("tonight take out the trash"))
        assertEquals("in 3 days = 2026-10-10", h("renew in 3 days"))
        assertEquals("5 din baad = 2026-10-12", h("5 din baad bill"))
    }

    @Test
    fun `weekday names mean the first one after today`() {
        assertEquals("wednesday = 2026-10-14", h("wednesday wala kaam"))
        assertEquals("friday = 2026-10-09", h("movie on friday"))
        assertEquals("satrday = 2026-10-10", h("satrday cleaning"))
    }

    @Test
    fun `day of month, month names and numeric dates`() {
        assertEquals("the 20th = 2026-10-20", h("rent on the 20th"))
        assertEquals("the 5th = 2026-11-05", h("pay on the 5th")) // already past this month
        assertEquals("5 tarikh = 2026-11-05", h("agle mahine ki 5 tarikh"))
        assertEquals("15 november = 2026-11-15", h("15 november wedding"))
        assertEquals("15/01/2027 = 2027-01-15", h("visa 15/01/2027"))
        assertEquals("end of month = 2026-10-31", h("report by end of month"))
    }

    @Test
    fun `times follow the prompt's conventions`() {
        assertEquals("5 pm = 17:00", h("call at 5 pm"))
        assertEquals("8 baje = 08:00", h("subah 8 baje yoga"))
        assertEquals("10 baje = 22:00", h("raat 10 baje dawai"))
        assertEquals("5 baje = 17:00", h("5 baje")) // a bare hour 1-7 is PM
        assertEquals("evening = 18:00", h("evening tea"))
    }

    @Test
    fun `repeat rules and their first due date`() {
        assertEquals("first due = 2026-10-07; 9 baje = 21:00; repeats = DAILY", h("roz raat 9 baje vitamin"))
        assertEquals("first due = 2026-10-10; 6 pm = 18:00; repeats = WEEKLY:TUE,SAT", h("badminton every saturday and tuesday at 6 pm"))
        assertEquals("first due = 2026-10-25; repeats = MONTHLY:25", h("pay maid salary on the 25th of every month"))
        assertEquals("first due = 2026-10-31; repeats = MONTHLY:LAST", h("rent on the last day of every month"))
        assertEquals("12 august = 2027-08-12; repeats = YEARLY:08-12", h("mom's birthday every year on 12 august"))
    }

    @Test
    fun `values drop past dates and keep one time and one rule`() {
        val v = Hints.values("kal bill bhar diya", wed)
        assertEquals(emptyList<LocalDate>(), v.dates)
        val w = Hints.values("roz raat 9 baje vitamin", wed)
        assertEquals(listOf(LocalDate.of(2026, 10, 7)), w.dates)
        assertEquals(LocalTime.of(21, 0), w.time)
        assertEquals("DAILY", w.recurrence)
    }

    @Test
    fun `impossible values are skipped where the Python would crash (deviation)`() {
        assertEquals("", h("on the 0th"))
        assertEquals("", h("visa 15/13/2027"))
        assertEquals("", h("in 99999999999 days"))
        assertEquals("repeats = MONTHLY:0", h("0th of every month")) // Python: crash computing the first due
    }

    @Test
    fun `values never hand code an invalid time or rule (deviation)`() {
        assertEquals("10:75 am = 10:75", h("10:75 am"))
        assertNull(Hints.values("10:75 am", wed).time)
        assertNull(Hints.values("0th of every month", wed).recurrence)
        assertEquals("31 feb = 2027-02-28; repeats = YEARLY:02-31", h("every year on 31 feb"))
        assertNull(Hints.values("every year on 31 feb", wed).recurrence)
    }

    @Test
    fun `first occurrence on or after today`() {
        val today = LocalDate.of(2026, 10, 7)
        assertEquals(today, Hints.firstOccurrence("DAILY", today))
        assertEquals(LocalDate.of(2026, 10, 13), Hints.firstOccurrence("WEEKLY:TUE", today))
        assertEquals(LocalDate.of(2026, 10, 11), Hints.firstOccurrence("WEEKLY:TUE,SUN", today))
        assertEquals(LocalDate.of(2026, 11, 5), Hints.firstOccurrence("MONTHLY:5", today))
        assertEquals(LocalDate.of(2026, 10, 31), Hints.firstOccurrence("MONTHLY:31", today))
        assertEquals(LocalDate.of(2026, 11, 30), Hints.firstOccurrence("MONTHLY:31", LocalDate.of(2026, 11, 1)))
        assertEquals(LocalDate.of(2027, 3, 15), Hints.firstOccurrence("YEARLY:03-15", today))
        assertEquals(LocalDate.of(2027, 2, 28), Hints.firstOccurrence("YEARLY:02-29", today))
        assertNull(Hints.firstOccurrence("HOURLY", today))
    }
}
