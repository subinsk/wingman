package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime

class RecurrenceTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    private fun at(y: Int, m: Int, d: Int, h: Int = 9, min: Int = 0, zone: ZoneId = kolkata) =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone)

    private fun rule(text: String) = requireNotNull(Recurrence.parse(text)) { "should parse: $text" }

    // --- parse / format ---

    @Test
    fun `valid rules round-trip through parse and format`() {
        listOf(
            "DAILY",
            "WEEKLY:MON",
            "WEEKLY:MON,THU",
            "WEEKLY:SUN",
            "WEEKLY:MON,TUE,WED,THU,FRI,SAT,SUN",
            "MONTHLY:1",
            "MONTHLY:5",
            "MONTHLY:29",
            "MONTHLY:31",
            "MONTHLY:LAST",
            "YEARLY:03-15",
            "YEARLY:01-01",
            "YEARLY:12-31",
            "YEARLY:02-29",
        ).forEach { assertEquals(it, rule(it).format()) }
    }

    @Test
    fun `parse builds the right rule`() {
        assertEquals(Recurrence.Daily, rule("DAILY"))
        assertEquals(Recurrence.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)), rule("WEEKLY:MON,THU"))
        assertEquals(Recurrence.Monthly(5), rule("MONTHLY:5"))
        assertEquals(Recurrence.MonthlyLast, rule("MONTHLY:LAST"))
        assertEquals(Recurrence.Yearly(MonthDay.of(3, 15)), rule("YEARLY:03-15"))
    }

    @Test
    fun `anything else is rejected`() {
        listOf(
            "", "daily", "Daily", " DAILY", "DAILY ", "HOURLY", "WEEKLY", "WEEKLY:", "WEEKLY:MON,",
            "WEEKLY:,MON", "WEEKLY:MON THU", "WEEKLY:MON, THU", "WEEKLY:mon", "WEEKLY:MONDAY", "WEEKLY:FOO",
            "WEEKLY:THU,MON", "WEEKLY:MON,MON", "WEEKLY:MON,TUE,WED,THU,FRI,SAT,SUN,MON",
            "MONTHLY", "MONTHLY:", "MONTHLY:0", "MONTHLY:32", "MONTHLY:05", "MONTHLY:-1", "MONTHLY:last",
            "MONTHLY:5,6", "MONTHLY:1.5",
            "YEARLY", "YEARLY:", "YEARLY:3-15", "YEARLY:03-5", "YEARLY:00-10", "YEARLY:13-01", "YEARLY:02-30",
            "YEARLY:04-31", "YEARLY:03-00", "YEARLY:2026-03-15", "YEARLY:03/15",
        ).forEach {
            assertNull("should reject '$it'", Recurrence.parse(it))
            assertFalse(Recurrence.isValid(it))
        }
    }

    @Test
    fun `weekly formats in Mon to Sun order whatever order it was built in`() {
        val weekly = Recurrence.Weekly(setOf(DayOfWeek.SUNDAY, DayOfWeek.THURSDAY, DayOfWeek.MONDAY))
        assertEquals("WEEKLY:MON,THU,SUN", weekly.format())
        assertEquals(weekly, rule(weekly.format()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `monthly day out of range can't be built`() {
        Recurrence.Monthly(32)
    }

    // --- next occurrence ---

    @Test
    fun `monthly on the 31st falls back to shorter months without drifting`() {
        val monthly = rule("MONTHLY:31")
        var due = at(2026, 10, 31)
        val expected = listOf(
            at(2026, 11, 30), at(2026, 12, 31), at(2027, 1, 31), at(2027, 2, 28), at(2027, 3, 31), at(2027, 4, 30),
        )
        expected.forEach {
            due = monthly.occurrenceAfter(due)
            assertEquals(it, due)
        }
    }

    @Test
    fun `monthly on the 29th uses 29 Feb in a leap year and 28 Feb otherwise`() {
        val monthly = rule("MONTHLY:29")
        assertEquals(at(2027, 2, 28), monthly.occurrenceAfter(at(2027, 1, 29)))
        assertEquals(at(2027, 3, 29), monthly.occurrenceAfter(at(2027, 2, 28)))
        assertEquals(at(2028, 2, 29), monthly.occurrenceAfter(at(2028, 1, 29)))
    }

    @Test
    fun `monthly on day N is in the same month when N is still ahead`() {
        assertEquals(at(2026, 10, 20), rule("MONTHLY:20").occurrenceAfter(at(2026, 10, 7)))
        assertEquals(at(2026, 11, 5), rule("MONTHLY:5").occurrenceAfter(at(2026, 10, 5)))
    }

    @Test
    fun `last day of the month`() {
        val last = rule("MONTHLY:LAST")
        assertEquals(at(2027, 2, 28), last.occurrenceAfter(at(2027, 1, 31)))
        assertEquals(at(2027, 3, 31), last.occurrenceAfter(at(2027, 2, 28)))
        assertEquals(at(2028, 2, 29), last.occurrenceAfter(at(2028, 1, 31)))
        assertEquals(at(2026, 10, 31), last.occurrenceAfter(at(2026, 10, 7)))
        assertEquals(at(2027, 1, 31), last.occurrenceAfter(at(2026, 12, 31)))
    }

    @Test
    fun `yearly on 29 Feb gives 28 Feb in non-leap years`() {
        val leap = rule("YEARLY:02-29")
        assertEquals(at(2029, 2, 28), leap.occurrenceAfter(at(2028, 2, 29)))
        assertEquals(at(2030, 2, 28), leap.occurrenceAfter(at(2029, 2, 28)))
        assertEquals(at(2028, 2, 29), leap.occurrenceAfter(at(2027, 2, 28)))
        assertEquals(at(2028, 2, 29), leap.occurrenceAfter(at(2028, 2, 28)))
    }

    @Test
    fun `yearly moves to next year once the date has passed`() {
        val yearly = rule("YEARLY:03-15")
        assertEquals(at(2027, 3, 15), yearly.occurrenceAfter(at(2026, 10, 7)))
        assertEquals(at(2028, 3, 15), yearly.occurrenceAfter(at(2027, 3, 15)))
        assertEquals(at(2027, 3, 15), yearly.occurrenceAfter(at(2027, 3, 14)))
    }

    @Test
    fun `weekly picks the next listed day`() {
        val monThu = rule("WEEKLY:MON,THU")
        // 7 Oct 2026 is a Wednesday.
        assertEquals(at(2026, 10, 8), monThu.occurrenceAfter(at(2026, 10, 7)))
        assertEquals(at(2026, 10, 12), monThu.occurrenceAfter(at(2026, 10, 8)))
        assertEquals(at(2026, 10, 14), rule("WEEKLY:WED").occurrenceAfter(at(2026, 10, 7)))
    }

    @Test
    fun `daily keeps the time of day`() {
        assertEquals(at(2026, 10, 8, 18, 30), rule("DAILY").occurrenceAfter(at(2026, 10, 7, 18, 30)))
    }

    @Test
    fun `time of day survives a DST change`() {
        val newYork = ZoneId.of("America/New_York")
        // Clocks go forward on 8 Mar 2026.
        val next = rule("DAILY").occurrenceAfter(at(2026, 3, 7, 9, 0, newYork))
        assertEquals(at(2026, 3, 8, 9, 0, newYork), next)
        assertEquals(9, next.hour)
    }

    @Test
    fun `first occurrence on or after a date`() {
        val oct7 = LocalDate.of(2026, 10, 7)
        assertEquals(LocalDate.of(2026, 11, 5), rule("MONTHLY:5").firstOccurrenceOnOrAfter(oct7))
        assertEquals(oct7, rule("MONTHLY:7").firstOccurrenceOnOrAfter(oct7))
        assertEquals(LocalDate.of(2026, 10, 31), rule("MONTHLY:31").firstOccurrenceOnOrAfter(oct7))
        assertEquals(LocalDate.of(2026, 11, 30), rule("MONTHLY:31").firstOccurrenceOnOrAfter(LocalDate.of(2026, 11, 1)))
        assertEquals(LocalDate.of(2026, 10, 31), rule("MONTHLY:LAST").firstOccurrenceOnOrAfter(oct7))
        assertEquals(oct7, rule("WEEKLY:WED").firstOccurrenceOnOrAfter(oct7))
        assertEquals(LocalDate.of(2026, 10, 8), rule("WEEKLY:MON,THU").firstOccurrenceOnOrAfter(oct7))
        assertEquals(LocalDate.of(2027, 3, 15), rule("YEARLY:03-15").firstOccurrenceOnOrAfter(oct7))
        assertEquals(oct7, rule("DAILY").firstOccurrenceOnOrAfter(oct7))
        assertTrue(rule("MONTHLY:7").matches(oct7))
        assertFalse(rule("MONTHLY:8").matches(oct7))
    }

    // --- next due after completing ---

    @Test
    fun `rent due on the 5th and paid on the 7th moves to the 5th of next month`() {
        val next = rule("MONTHLY:5").nextDueAfterCompletion(at(2026, 10, 5), at(2026, 10, 7, 20, 15))
        assertEquals(at(2026, 11, 5), next)
    }

    @Test
    fun `paying early still moves to the next occurrence after the due one`() {
        val next = rule("MONTHLY:5").nextDueAfterCompletion(at(2026, 10, 5), at(2026, 10, 3, 12, 0))
        assertEquals(at(2026, 11, 5), next)
    }

    @Test
    fun `paying very late skips the missed occurrences`() {
        val next = rule("MONTHLY:5").nextDueAfterCompletion(at(2026, 10, 5), at(2026, 12, 10, 12, 0))
        assertEquals(at(2027, 1, 5), next)
    }

    @Test
    fun `paying late on a due day after the due time skips that day too`() {
        val next = rule("MONTHLY:5").nextDueAfterCompletion(at(2026, 10, 5), at(2026, 11, 5, 10, 0))
        assertEquals(at(2026, 12, 5), next)
    }

    @Test
    fun `paying late on a due day before the due time keeps that day`() {
        val next = rule("MONTHLY:5").nextDueAfterCompletion(at(2026, 10, 5), at(2026, 11, 5, 8, 0))
        assertEquals(at(2026, 11, 5), next)
    }

    @Test
    fun `completion exactly at the next occurrence moves past it`() {
        val next = rule("DAILY").nextDueAfterCompletion(at(2026, 10, 6, 18, 0), at(2026, 10, 7, 18, 0))
        assertEquals(at(2026, 10, 8, 18, 0), next)
    }

    @Test
    fun `daily task done late today before its time lands later today`() {
        val next = rule("DAILY").nextDueAfterCompletion(at(2026, 10, 1, 18, 0), at(2026, 10, 7, 10, 0))
        assertEquals(at(2026, 10, 7, 18, 0), next)
    }

    @Test
    fun `monthly 31st completed on time lands on 30 Nov`() {
        val next = rule("MONTHLY:31").nextDueAfterCompletion(at(2026, 10, 31), at(2026, 10, 31, 9, 30))
        assertEquals(at(2026, 11, 30), next)
    }

    @Test
    fun `completion time in another zone is compared as an instant`() {
        val utcCompletion = at(2026, 10, 7, 14, 45, ZoneId.of("UTC")) // 20:15 in Kolkata
        val next = rule("MONTHLY:5").nextDueAfterCompletion(at(2026, 10, 5), utcCompletion)
        assertEquals(at(2026, 11, 5), next)
        assertEquals(kolkata, next.zone)
    }

    // --- descriptions ---

    @Test
    fun `descriptions read naturally`() {
        assertEquals("Every day", rule("DAILY").describe())
        assertEquals("Every Mon and Thu", rule("WEEKLY:MON,THU").describe())
        assertEquals("Every Mon, Wed and Fri", rule("WEEKLY:MON,WED,FRI").describe())
        assertEquals("Every Sunday", rule("WEEKLY:SUN").describe())
        assertEquals("Every weekday", rule("WEEKLY:MON,TUE,WED,THU,FRI").describe())
        assertEquals("Every day", rule("WEEKLY:MON,TUE,WED,THU,FRI,SAT,SUN").describe())
        assertEquals("Every month on the 20th", rule("MONTHLY:20").describe())
        assertEquals("Every month on the 1st", rule("MONTHLY:1").describe())
        assertEquals("Last day of every month", rule("MONTHLY:LAST").describe())
        assertEquals("Every year on 15 Mar", rule("YEARLY:03-15").describe())
        assertEquals("Every year on 29 Feb", rule("YEARLY:02-29").describe())
    }

    @Test
    fun `ordinals`() {
        val expected = mapOf(
            1 to "1st", 2 to "2nd", 3 to "3rd", 4 to "4th", 10 to "10th", 11 to "11th", 12 to "12th",
            13 to "13th", 21 to "21st", 22 to "22nd", 23 to "23rd", 24 to "24th", 30 to "30th", 31 to "31st",
        )
        expected.forEach { (n, text) -> assertEquals(text, Recurrence.ordinal(n)) }
    }
}
