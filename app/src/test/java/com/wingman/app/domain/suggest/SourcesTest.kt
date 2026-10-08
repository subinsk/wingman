package com.wingman.app.domain.suggest

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** The non-extractor parts of suggestions: app allowlist, notification text, calendar events, the model helpers. */
class SourcesTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val now: Instant = ZonedDateTime.of(2026, 10, 8, 14, 0, 0, 0, kolkata).toInstant()

    private fun ms(d: Int, h: Int, min: Int = 0, m: Int = 10) = ZonedDateTime.of(2026, m, d, h, min, 0, 0, kolkata).toInstant().toEpochMilli()

    private fun utcMidnight(d: Int, m: Int = 10) = ZonedDateTime.of(2026, m, d, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    // ---- apps ----

    @Test
    fun `allowlist by scope`() {
        val own = "com.wingman.app"
        assertTrue(SourceApps.allowed("com.myairtelapp", NotificationScope.DEFAULT_APPS, own, socialCategory = false))
        assertTrue(SourceApps.allowed("com.snapwork.hdfc", NotificationScope.DEFAULT_APPS, own, false))
        assertFalse(SourceApps.allowed("com.example.game", NotificationScope.DEFAULT_APPS, own, false))
        assertTrue(SourceApps.allowed("com.example.game", NotificationScope.ALL_EXCEPT_MESSAGING, own, false))
        // Never: messaging, social, Wingman itself, the system.
        for (scope in NotificationScope.entries) {
            assertFalse(SourceApps.allowed("com.whatsapp", scope, own, false))
            assertFalse(SourceApps.allowed("com.google.android.apps.messaging", scope, own, false))
            assertFalse(SourceApps.allowed(own, scope, own, false))
            assertFalse(SourceApps.allowed("android", scope, own, false))
            assertFalse(SourceApps.allowed("com.android.systemui", scope, own, false))
        }
        assertFalse(SourceApps.allowed("com.example.chat", NotificationScope.ALL_EXCEPT_MESSAGING, own, socialCategory = true))
        assertTrue(SourceApps.DEFAULT.none { it in SourceApps.MESSAGING })
    }

    // ---- notification text ----

    @Test
    fun `redacted and empty notifications are skipped`() {
        assertTrue(NotificationContent.isRedacted(NotificationText("HDFC Bank", "Sensitive notification content hidden", null)))
        assertTrue(NotificationContent.isRedacted(NotificationText("HDFC Bank", "sensitive notification content hidden ", null)))
        assertTrue(NotificationContent.isRedacted(NotificationText("Messages", "Content hidden", null)))
        assertTrue(NotificationContent.isRedacted(NotificationText("Airtel", null, null)))
        assertTrue(NotificationContent.isRedacted(NotificationText("Airtel", "  ", null)))
        assertNull(NotificationContent.combined(NotificationText("HDFC", "Sensitive notification content hidden", null)))
        assertFalse(NotificationContent.isRedacted(NotificationText("Airtel", "Your bill is due", null)))
    }

    @Test
    fun `title and body are joined, big text preferred`() {
        assertEquals(
            "Airtel. Your bill of Rs 499 is due on 18-Oct",
            NotificationContent.combined(NotificationText("Airtel", "Your bill of Rs 499…", "Your bill of Rs 499 is due on 18-Oct")),
        )
        assertEquals("Airtel. Bill due. Pay now", NotificationContent.combined(NotificationText("Airtel", "Bill due", null, listOf("Pay now"))))
        // A title the body already starts with isn't repeated.
        assertEquals("Airtel bill due on 18 Oct", NotificationContent.combined(NotificationText("Airtel", "Airtel bill due on 18 Oct", null)))
        assertEquals("Bill due", NotificationContent.combined(NotificationText(null, "Bill due", null)))
        assertEquals(2_000, NotificationContent.combined(NotificationText("t", "x".repeat(5_000), null))!!.length)
    }

    // ---- calendar ----

    private fun event(
        title: String? = "Dentist",
        begin: Long = ms(10, 11),
        end: Long = ms(10, 12),
        allDay: Boolean = false,
        calendar: String? = "me@example.com",
        owner: String? = "me@example.com",
        rrule: String? = null,
        status: Int? = 1,
        attendee: Int? = 1,
        location: String? = null,
    ) = CalendarEvent(42, title, begin, end, allDay, location, calendar, owner, rrule, status, attendee)

    @Test
    fun `a timed event becomes a task at its start`() {
        val c = CalendarSuggestions.candidate(event(), now, kolkata)!!
        assertEquals(Candidate("Dentist", TaskKind.TASK, Category.HEALTH, ms(10, 11), allDay = false), c)
        assertEquals("cal:42:${ms(10, 11)}", CalendarSuggestions.sourceKey(event()))
    }

    @Test
    fun `an all-day event is due at 9 AM local on its UTC date`() {
        val c = CalendarSuggestions.candidate(
            event(title = "Passport appointment", begin = utcMidnight(12), end = utcMidnight(13), allDay = true),
            now,
            kolkata,
        )!!
        assertEquals(ms(12, 9), c.dueAt)
        assertTrue(c.allDay)
        assertEquals(Category.DOCUMENTS, c.category)
        // Today's all-day event still counts (it began at UTC midnight, before now).
        assertNotNull(CalendarSuggestions.candidate(event(begin = utcMidnight(8), end = utcMidnight(9), allDay = true), now, kolkata))
        // Yesterday's doesn't.
        assertNull(CalendarSuggestions.candidate(event(begin = utcMidnight(7), end = utcMidnight(8), allDay = true), now, kolkata))
    }

    @Test
    fun `calendar noise is skipped`() {
        assertNull(CalendarSuggestions.candidate(event(title = "  "), now, kolkata))
        assertNull(CalendarSuggestions.candidate(event(title = null), now, kolkata))
        assertNull(CalendarSuggestions.candidate(event(begin = ms(8, 13)), now, kolkata)) // already started
        assertNull(CalendarSuggestions.candidate(event(rrule = "FREQ=WEEKLY;BYDAY=MO"), now, kolkata))
        assertNull(CalendarSuggestions.candidate(event(status = 2), now, kolkata)) // cancelled
        assertNull(CalendarSuggestions.candidate(event(attendee = 2), now, kolkata)) // declined
        assertNull(
            CalendarSuggestions.candidate(
                event(title = "Diwali", allDay = true, begin = utcMidnight(20), end = utcMidnight(21), calendar = "Holidays in India",
                    owner = "en.indian#holiday@group.v.calendar.google.com"),
                now, kolkata,
            ),
        )
        assertNull(
            CalendarSuggestions.candidate(
                event(title = "Riya's birthday", allDay = true, begin = utcMidnight(20), end = utcMidnight(21), calendar = "Birthdays",
                    owner = "addressbook#contacts@group.v.calendar.google.com"),
                now, kolkata,
            ),
        )
        // A three-day trip.
        assertNull(CalendarSuggestions.candidate(event(title = "Goa", allDay = true, begin = utcMidnight(20), end = utcMidnight(23)), now, kolkata))
    }

    @Test
    fun `categories from keywords`() {
        fun cat(title: String, location: String? = null) =
            CalendarSuggestions.candidate(event(title = title, location = location), now, kolkata)!!.category
        assertEquals(Category.HEALTH, cat("Dr. Mehta check-up"))
        assertEquals(Category.HEALTH, cat("Follow-up", location = "Apollo hospital"))
        assertEquals(Category.WORK, cat("Sprint review"))
        assertEquals(Category.WORK, cat("Interview with Acme"))
        assertEquals(Category.BILLS, cat("Pay credit card"))
        assertEquals(Category.DOCUMENTS, cat("RTO licence renewal"))
        assertEquals(Category.PERSONAL, cat("Dinner with Riya"))
        assertEquals(80, CalendarSuggestions.candidate(event(title = "x".repeat(200)), now, kolkata)!!.title.length)
    }

    // ---- model helpers ----

    @Test
    fun `snippet is flattened and capped at 200`() {
        assertEquals("a b c", snippetOf("  a\n\n b\tc "))
        val long = snippetOf("word ".repeat(100))
        assertEquals(MAX_SNIPPET, long.length)
        assertTrue(long.endsWith("…"))
        assertEquals("x".repeat(200), snippetOf("x".repeat(200)))
    }

    @Test
    fun `with an amount the fingerprint is kind, day and amount, so SMS and app agree`() {
        val sms = Candidate("Pay bill", TaskKind.BILL, Category.BILLS, ms(18, 9), allDay = true, amount = "₹499")
        val app = sms.copy(title = "Pay Airtel bill", dueAt = ms(18, 9))
        assertEquals("BILL|2026-10-18|499", sms.fingerprint(kolkata))
        assertEquals(sms.fingerprint(kolkata), app.fingerprint(kolkata))
        assertEquals("BILL|2026-10-18|1240", sms.copy(amount = "₹1,240.00").fingerprint(kolkata))
        assertEquals("BILL|2026-10-18|1240", sms.copy(amount = "₹1,240").fingerprint(kolkata))
        assertEquals("BILL|undated|499", sms.copy(dueAt = null).fingerprint(kolkata))
        // A zero or digit-less amount falls back to the title.
        assertEquals("pay bill|2026-10-18", sms.copy(amount = "₹0").fingerprint(kolkata))
    }

    @Test
    fun `start-up scans are rate-limited`() {
        val h = 60 * 60_000L
        val now = 100 * h
        // Never scanned, or long ago: scan.
        assertTrue(shouldScanOnStart(now, lastSmsScan = 0, lastCalendarScan = 0, smsGranted = true, calendarGranted = false))
        assertTrue(shouldScanOnStart(now, now - 6 * h, now, smsGranted = true, calendarGranted = true))
        // Recently: no scan, whatever the receivers and geofences do.
        assertFalse(shouldScanOnStart(now, now - 5 * h, now - h, smsGranted = true, calendarGranted = true))
        // Only granted sources count.
        assertFalse(shouldScanOnStart(now, 0, 0, smsGranted = false, calendarGranted = false))
        assertTrue(shouldScanOnStart(now, now - h, 0, smsGranted = true, calendarGranted = true))
        assertFalse(shouldScanOnStart(now, 0, now - h, smsGranted = false, calendarGranted = true))
        // A clock moved back counts as old.
        assertTrue(shouldScanOnStart(now, now + h, now, smsGranted = true, calendarGranted = false))
    }

    @Test
    fun `fingerprint is the title's words and the local due day`() {
        val c = Candidate("Pay Airtel bill!", TaskKind.BILL, Category.BILLS, ms(18, 9), allDay = true)
        assertEquals("pay airtel bill|2026-10-18", c.fingerprint(kolkata))
        assertEquals("pay airtel bill|undated", c.copy(dueAt = null).fingerprint(kolkata))
        // 01:00 in Kolkata on the 18th is still the 17th in UTC: the local day counts.
        assertEquals("pay airtel bill|2026-10-18", c.copy(dueAt = ms(18, 1)).fingerprint(kolkata))
    }

    @Test
    fun `current means due today or later`() {
        val c = Candidate("x", TaskKind.BILL, Category.BILLS, ms(8, 9), allDay = true)
        assertTrue(c.isCurrent(now, kolkata)) // today 9 AM, now 2 PM: still today
        assertFalse(c.copy(dueAt = ms(7, 23)).isCurrent(now, kolkata))
        assertTrue(c.copy(dueAt = null).isCurrent(now, kolkata))
    }

    @Test
    fun `the task an Add makes`() {
        val s = Suggestion(
            id = 3, source = SuggestionSource.SMS, sourceKey = "sms:x", title = "Pay Airtel bill", kind = TaskKind.BILL,
            category = Category.BILLS, dueAt = ms(18, 9), allDay = true, amount = "₹499",
            snippet = "Your Airtel bill of Rs 499 is due on 18-Oct", createdAt = 1, fingerprint = "f", origin = "AX-AIRTEL",
        )
        val task = s.toTask(now)
        assertEquals("Pay Airtel bill", task.title)
        assertEquals(TaskKind.BILL, task.kind)
        assertEquals(ms(18, 9), task.dueAt)
        assertTrue(task.allDay)
        assertEquals(3 * 24 * 60, task.leadMinutes)
        assertEquals(TaskSource.SUGGESTION, task.source)
        assertEquals("Amount: ₹499\nNoticed in an SMS from AX-AIRTEL: Your Airtel bill of Rs 499 is due on 18-Oct", task.notes)
        assertEquals(s.snippet, task.sourceText)
        assertNull(task.recurrence)
        // Undated: never all-day; calendar origin wording.
        val event = s.copy(source = SuggestionSource.CALENDAR, dueAt = null, amount = null, origin = "Work", kind = TaskKind.TASK)
        val t2 = event.toTask(now)
        assertFalse(t2.allDay)
        assertEquals(0, t2.leadMinutes)
        assertEquals("Noticed in your calendar (Work): ${s.snippet}", t2.notes)
    }
}
