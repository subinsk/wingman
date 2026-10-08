package com.wingman.app.suggest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The dedupe keys sources hand to the inbox. */
class SuggestionKeysTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private fun ms(d: Int, h: Int, m: Int = 10) = ZonedDateTime.of(2026, m, d, h, 0, 0, 0, kolkata).toInstant().toEpochMilli()

    @Test
    fun `a dated notification is keyed by title and due day, whenever it's posted`() {
        val a = SuggestionIngest.candidateKey("Pay Airtel bill", ms(18, 9), postedAt = ms(8, 10), zone = kolkata)
        val b = SuggestionIngest.candidateKey("Pay Airtel bill", ms(18, 9), postedAt = ms(12, 10), zone = kolkata)
        assertEquals("pay-airtel-bill:2026-10-18", a)
        assertEquals(a, b)
    }

    @Test
    fun `an undated notification is keyed by the day it was posted`() {
        val oct = SuggestionIngest.candidateKey("Pay LIC premium", null, postedAt = ms(8, 10), zone = kolkata)
        assertEquals("pay-lic-premium:undated-2026-10-08", oct)
        // Next month's nudge isn't blocked by this month's key.
        assertNotEquals(oct, SuggestionIngest.candidateKey("Pay LIC premium", null, postedAt = ms(8, 10, m = 11), zone = kolkata))
    }

    @Test
    fun `sms keys match between the receiver and the inbox scan`() {
        val body = "Your Airtel bill of Rs 499 is due on 18-Oct-2026"
        assertEquals(
            SuggestionIngest.smsKey("AX-AIRTEL", 1_791_416_186_000, body),
            SuggestionIngest.smsKey("ax-airtel", 1_791_416_186_000, "  $body\n"),
        )
        assertNotEquals(
            SuggestionIngest.smsKey("AX-AIRTEL", 1_791_416_186_000, body),
            SuggestionIngest.smsKey("AX-AIRTEL", 1_791_416_187_000, body),
        )
        assertEquals(true, SuggestionIngest.smsKey("+91 98765-43210", 5, "x").startsWith("sms:919876543210:5:"))
    }
}
