package com.wingman.app.ui.home

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.suggest.Suggestion
import com.wingman.app.domain.suggest.SuggestionSource
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class NoticedTextTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 10, 8, 18, 0, 0, 0, zone).toInstant()
    private fun at(d: Int, h: Int) = ZonedDateTime.of(2026, 10, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    private val airtel = Suggestion(
        id = 4,
        source = SuggestionSource.GMAIL,
        sourceKey = "gmail:abc",
        title = "Pay Airtel bill",
        kind = TaskKind.BILL,
        category = Category.BILLS,
        dueAt = at(18, 9),
        allDay = true,
        amount = "₹499",
        snippet = "Your Airtel bill · Amount due ₹499 by 18 Oct",
        createdAt = at(8, 10),
        fingerprint = "airtel-499",
        origin = "Airtel",
    )

    @Test
    fun `a Gmail bill reads like the mockup`() {
        val row = airtel.toNoticedRow(now, zone)
        assertEquals("Pay Airtel bill", row.title)
        assertEquals("From Gmail · Airtel · Due Sun 18 Oct · ₹499", row.meta)
        assertEquals(airtel.snippet, row.snippet)
    }

    @Test
    fun `a timed calendar item without amount or origin`() {
        val row = airtel.copy(source = SuggestionSource.CALENDAR, allDay = false, dueAt = at(10, 18), amount = null, origin = " ")
            .toNoticedRow(now, zone)
        assertEquals("From your calendar · Due Sat 10 Oct, 6 PM", row.meta)
    }

    @Test
    fun `no due date`() {
        val row = airtel.copy(source = SuggestionSource.SMS, dueAt = null, origin = "AX-HDFCBK").toNoticedRow(now, zone)
        assertEquals("From an SMS · AX-HDFCBK · ₹499", row.meta)
    }
}
