package com.wingman.app.domain.suggest

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Backend items B23–B29: exact message text → expected due date, amount or reject. "Today" is Thu 8 Oct 2026,
 * 10:00 IST unless a test says otherwise.
 */
class SuggestionExtractorFixesTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 8)
    private val oct8 = at(2026, 10, 8)

    private fun at(y: Int, m: Int, d: Int, h: Int = 10): Instant = ZonedDateTime.of(y, m, d, h, 0, 0, 0, kolkata).toInstant()

    private fun x(text: String, received: Instant = oct8, hint: String? = null): Candidate? =
        SuggestionExtractor.extract(text, received, kolkata, trustedSender = true, senderHint = hint)

    private fun expect(
        text: String,
        title: String,
        date: LocalDate,
        amount: String? = null,
        received: Instant = oct8,
        hint: String? = null,
    ): Candidate {
        val c = x(text, received, hint)
        assertNotNull("expected a candidate for: $text", c)
        c!!
        assertEquals("title of: $text", title, c.title)
        assertEquals("kind of: $text", TaskKind.BILL, c.kind)
        assertEquals("category of: $text", Category.BILLS, c.category)
        assertEquals("amount of: $text", amount, c.amount)
        val due = Instant.ofEpochMilli(c.dueAt!!).atZone(kolkata)
        assertEquals("date of: $text", date, due.toLocalDate())
        assertEquals("time of: $text", LocalTime.of(9, 0), due.toLocalTime())
        return c
    }

    private fun none(text: String, received: Instant = oct8) = assertNull("expected null for: $text", x(text, received))

    /** The only date [DateFinder] sees in [text], checked for its text, value and year-less-ness. */
    private fun onlyDate(text: String, written: String, date: LocalDate, explicitYear: Boolean = false) {
        val hits = DateFinder.find(text, today)
        assertEquals("dates in: $text", 1, hits.size)
        val h = hits.single()
        assertEquals("date text in: $text", written, text.substring(h.start, h.end).trimEnd('.'))
        assertEquals("date in: $text", date, h.date)
        assertEquals("explicit year in: $text", explicitYear, h.explicitYear)
    }

    // ---- B23 Year-less dates: last, this or next year; past tense never rolls forward ---------------------------

    @Test
    fun `B23 a year-less date takes the year in the window`() {
        // This year.
        expect("Your Airtel bill of Rs 499 is due on 18 Oct", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        // Last year: 30 Dec seen on 5 Jan.
        expect("Your Airtel bill of Rs 499 is due on 30 Dec", "Pay Airtel bill", LocalDate.of(2026, 12, 30), "₹499", received = at(2027, 1, 5))
        // Next year: 5 Jan seen on 20 Dec.
        expect("Your Airtel bill of Rs 499 is due on 05 Jan", "Pay Airtel bill", LocalDate.of(2027, 1, 5), "₹499", received = at(2026, 12, 20))
        // Window edges: 60 days back stays this year, 61 days back is next year (today + 304).
        assertEquals(LocalDate.of(2026, 8, 9), DateFinder.yearless(today, 8, 9))
        assertEquals(LocalDate.of(2027, 8, 8), DateFinder.yearless(today, 8, 8))
        // Seen a day later, 9 Aug this year is 61 days back, so it's next year's.
        assertEquals(LocalDate.of(2027, 8, 9), DateFinder.yearless(today.plusDays(1), 8, 9))
    }

    @Test
    fun `B23 after a past-tense anchor the date never rolls forward`() {
        // 20 Oct is 12 days ahead, but each anchor says it has gone by: last year's 20 Oct.
        val lastYear = LocalDate.of(2025, 10, 20)
        expect("Your Jio plan expired on 20 Oct. Recharge now.", "Recharge Jio", lastYear)
        expect("Your Netflix subscription ended on 20 Oct.", "Renew Netflix", lastYear)
        expect("Your LIC policy lapsed on 20 Oct", "Renew LIC policy", lastYear)
        expect("Your Airtel bill of Rs 499 was due on 20 Oct", "Pay Airtel bill", lastYear, "₹499")
        expect("Your Airtel connection was deactivated on 20 Oct", "Recharge Airtel", lastYear)
        expect("Your Tata Play connection was disconnected on 20 Oct", "Recharge Tata Play", lastYear)
        expect("Your Jio services were suspended on 20 Oct", "Recharge Jio", lastYear)
        // A recent past date stays where it is (it would otherwise be 2027, 64 days back being outside the window).
        expect("Your Jio plan expired on 05 Aug", "Recharge Jio", LocalDate.of(2026, 8, 5))
        // And the past candidate is then hidden.
        assertFalse(x("Your Jio plan expired on 20 Oct. Recharge now.")!!.isCurrent(oct8, kolkata))
    }

    @Test
    fun `B23 future tense still rolls forward`() {
        expect("Your Jio plan expires on 20 Oct", "Recharge Jio", LocalDate.of(2026, 10, 20))
        expect("Your Airtel connection will be deactivated on 20 Oct", "Recharge Airtel", LocalDate.of(2026, 10, 20))
        expect("Your Jio services will be suspended on 05 Jan", "Recharge Jio", LocalDate.of(2027, 1, 5), received = at(2026, 12, 20))
    }

    // ---- B24 A 2-digit "year" that is really the next number --------------------------------------------------

    @Test
    fun `B24 the required phrases have no year`() {
        onlyDate("due on 18 Oct. 10 GB data", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("05 Nov. 36% p.a.", "05 Nov", LocalDate.of(2026, 11, 5))
        onlyDate("valid till 18 Oct 28 days", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("18 Oct. 24x7 support", "18 Oct", LocalDate.of(2026, 10, 18))
        // NOT_TIME words without a full stop too.
        onlyDate("due on 18 Oct 10 GB data", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("due on 18 Oct 10GB", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("due on 18 Oct 50 MB left", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("05 Nov 36% p.a.", "05 Nov", LocalDate.of(2026, 11, 5))
        onlyDate("valid till 18 Oct 12 months", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("valid till 18 Oct 1 day", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("18 Oct 24x7 support", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("Oct 18 24x7 support", "Oct 18", LocalDate.of(2026, 10, 18))
    }

    @Test
    fun `B24 the required phrases in whole messages`() {
        expect("Your Airtel bill of Rs 499 is due on 18 Oct. 10 GB data added to your plan.", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        expect("Your EMI of Rs 4,500 is due on 05 Nov. 36% p.a. interest on late payment.", "Pay loan EMI", LocalDate.of(2026, 11, 5), "₹4,500")
        expect("Jio: Your plan is valid till 18 Oct 28 days pack", "Recharge Jio", LocalDate.of(2026, 10, 18))
        expect("Your Airtel bill of Rs 499 is due on 18 Oct. 24x7 support on 121.", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
    }

    @Test
    fun `B24 an impossible 2-digit year falls back to the year-less date, not a reject`() {
        // "45" would be 2045 and "99" 2099, both implausible: each keeps the year-less date.
        onlyDate("due on 18 Oct 45 min of talk time", "18 Oct", LocalDate.of(2026, 10, 18))
        onlyDate("due on 18 Oct 99 SMS left", "18 Oct", LocalDate.of(2026, 10, 18))
        expect("Your Airtel bill of Rs 499 is due on 18 Oct 99 SMS left", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        // A real 2-digit year still counts, with or without a hyphen.
        onlyDate("due on 18-Oct-26", "18-Oct-26", LocalDate.of(2026, 10, 18), explicitYear = true)
        onlyDate("due on 18 Oct 26", "18 Oct 26", LocalDate.of(2026, 10, 18), explicitYear = true)
        // A 4-digit year may still follow a full stop.
        onlyDate("due on 18 Oct. 2026", "18 Oct. 2026", LocalDate.of(2026, 10, 18), explicitYear = true)
    }

    // ---- B25 Conditional phrases and balance lines aren't past transactions ---------------------------------------

    @Test
    fun `B25 warnings about bounces and non-payment are not transactions`() {
        expect(
            "Your EMI of Rs 4,500 is due on 05 Nov. Maintain sufficient balance to avoid cheque bounce charges.",
            "Pay loan EMI", LocalDate.of(2026, 11, 5), "₹4,500",
        )
        expect(
            "Your Airtel bill of Rs 499 is due on 18 Oct. If payment is not received, services will be barred.",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        expect(
            "Your EMI of Rs 4,500 is due on 05 Nov. In case of cheque bounce, Rs 500 will be levied.",
            "Pay loan EMI", LocalDate.of(2026, 11, 5), "₹4,500",
        )
        expect(
            "Pay EMI of Rs 4,500 by 05 Nov failing which the EMI may bounce.",
            "Pay loan EMI", LocalDate.of(2026, 11, 5), "₹4,500",
        )
        expect(
            "Your Airtel bill of Rs 499 is due on 18 Oct. Late fee applies if not paid by the due date.",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        assertFalse(Filters.isPastTransaction("EMI due 05 Nov. Keep balance to avoid bounce charges."))
        assertFalse(Filters.isPastTransaction("Bill due 18 Oct. If payment is not received by 18 Oct, services may be barred."))
        assertTrue(Filters.isPastTransaction("Your EMI of Rs 4,500 due on 05-Oct bounced."))
    }

    @Test
    fun `B25 an available limit only rejects without due wording`() {
        expect(
            "HDFC Bank Credit Card XX1234: Total due Rs 5,000. Available limit Rs 45,000. Pay by 05 Nov",
            "Pay HDFC credit card bill", LocalDate.of(2026, 11, 5), "₹5,000",
        )
        none("Available limit on HDFC Bank Credit Card XX1234 is Rs 45,000 as on 08 Oct")
        none("Avl Lmt Rs 45,000 on HDFC Bank Credit Card XX1234 as of 08 Oct")
        assertTrue(Filters.isPastTransaction("Available balance in a/c XX12 is Rs 10,000 as on 08-Oct"))
        assertFalse(Filters.isPastTransaction("Card XX12 Total due Rs 5,000 by 05 Nov. Available limit Rs 45,000"))
    }

    // ---- B26 24/7 and 24/365 ------------------------------------------------------------------------------------

    @Test
    fun `B26 24 by 7 and 24 by 365 are never dates`() {
        assertTrue(DateFinder.find("Support 24/7", today).isEmpty())
        assertTrue(DateFinder.find("Pay 24/7.", today).isEmpty())
        assertTrue(DateFinder.find("open 24/365", today).isEmpty())
        assertTrue(DateFinder.find("open 24/7/365", today).isEmpty())
        // A bill whose only "date" is 24/7 stays undated.
        val c = x("Your Airtel bill is due. Pay 24/7 on the Airtel Thanks app")!!
        assertEquals("Pay Airtel bill", c.title)
        assertNull(c.dueAt)
        // The real date wins, 24/7 is ignored.
        expect(
            "Your Airtel bill of Rs 499 is due on 18 Oct. Customer care available 24/7.",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        // 24/07 is still 24 July.
        assertEquals(LocalDate.of(2027, 7, 24), DateFinder.find("due 24/07", today).single().date)
    }

    // ---- B27 Zero or credit amounts -----------------------------------------------------------------------------

    @Test
    fun `B27 nothing due rejects`() {
        none("Your Airtel bill of Rs 0.00 due on 18 Oct")
        none("Your Airtel bill: Rs 0.00 due by 18 Oct")
        none("HDFC Bank Credit Card XX1234: Total due: -Rs 500. Payment due by 05 Nov")
        none("ICICI Bank Credit Card XX5678: Total amount due Rs -1,250.00, due by 05 Nov")
        none("SBI Card XX9876: Total due Rs 1,250.00 Cr. Pay by 05 Nov")
        none("Your BESCOM bill amount Rs 320 (Cr) is due on 20 Oct")
        none("Your Airtel postpaid account has a credit balance of Rs 200. Your bill is due on 18 Oct.")
    }

    @Test
    fun `B27 a positive amount is not mistaken for a credit`() {
        expect(
            "Credit balance of Rs 200 adjusted. Amount due Rs 299 is due on 18 Oct.",
            "Pay bill", LocalDate.of(2026, 10, 18), "₹299",
        )
        expect("Amt Due-Rs 1,234 for your Airtel bill, due on 18 Oct", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹1,234")
        expect("Your Airtel bill Amount Due :- Rs 1,234. Due date 18 Oct", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹1,234")
        expect(
            "HDFC Bank Credit Card XX1234: Total due Rs 5,000. Available credit balance Rs 45,000. Pay by 05 Nov",
            "Pay HDFC credit card bill", LocalDate.of(2026, 11, 5), "₹5,000",
        )
        assertEquals(DueAmount("₹500", nothingDue = true), Amounts.due("Total due: -Rs 500"))
        assertEquals(DueAmount("₹500", nothingDue = true), Amounts.due("Rs -500 is due"))
        assertEquals(DueAmount("₹500", nothingDue = true), Amounts.due("Total due Rs 500 (credit)"))
        assertEquals(DueAmount("₹0", nothingDue = true), Amounts.due("Rs 0.00 due"))
        assertEquals(DueAmount("₹1,234", nothingDue = false), Amounts.due("Amt Due-Rs 1,234"))
        assertEquals(DueAmount("₹1,234", nothingDue = false), Amounts.due("Amount Due :- Rs 1,234"))
        assertEquals(DueAmount("₹5,000", nothingDue = false), Amounts.due("Total due Rs 5,000 credit card XX1234"))
        assertTrue(Amounts.saysCreditBalance("Your account has a credit balance of Rs 200"))
        assertFalse(Amounts.saysCreditBalance("Available credit balance Rs 45,000"))
    }

    // ---- B28 The SMS and the app notification of one bill dedupe ----------------------------------------------

    @Test
    fun `B28 sms and app notification of the same bill share a fingerprint`() {
        val sms = expect(
            "Dear customer, your bill of Rs 499.00 is due on 18-Oct-2026. Ignore if paid.",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499", hint = "AX-AIRTEL",
        )
        val app = expect(
            "Airtel Thanks. Your Airtel bill of ₹499 is due on 18 Oct",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499", hint = "Airtel Thanks",
        )
        assertEquals("BILL|2026-10-18|499", sms.fingerprint(kolkata))
        assertEquals(sms.fingerprint(kolkata), app.fingerprint(kolkata))
        // An SMS whose sender gives no brand ("Pay bill") still matches the app's "Pay Airtel bill".
        val bare = expect(
            "Dear customer, your bill of Rs 499.00 is due on 18-Oct-2026.",
            "Pay bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        assertEquals(app.fingerprint(kolkata), bare.fingerprint(kolkata))
        // Another amount or another day is another bill.
        val other = expect("Your Airtel bill of Rs 599 is due on 18 Oct", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹599")
        assertNotEquals(app.fingerprint(kolkata), other.fingerprint(kolkata))
        val later = expect("Your Airtel bill of Rs 499 is due on 19 Oct", "Pay Airtel bill", LocalDate.of(2026, 10, 19), "₹499")
        assertNotEquals(app.fingerprint(kolkata), later.fingerprint(kolkata))
    }

    // ---- B29 OTP safety boilerplate --------------------------------------------------------------------------

    @Test
    fun `B29 a bill reminder with an otp safety line is not an otp`() {
        expect(
            "Your Airtel bill of Rs 499 is due on 18 Oct. Never share your OTP or PIN with anyone, call 1800 103 4444 for help.",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        expect(
            "LIC premium of Rs 12,000 is due on 28/10/2026. Please do not share your OTP with anyone.",
            "Pay LIC premium", LocalDate.of(2026, 10, 28), "₹12,000",
        )
        expect(
            "HDFC Bank Credit Card XX1234: Total due Rs 5,000, payment due by 05 Nov. OTP is confidential, never share it.",
            "Pay HDFC credit card bill", LocalDate.of(2026, 11, 5), "₹5,000",
        )
        expect(
            "Your Airtel bill of Rs 499 is due on 18 Oct. Don't share OTP with callers posing as Airtel staff.",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        assertFalse(Filters.isOtp("Bill due 18 Oct. Do not share your OTP with anyone."))
        assertFalse(Filters.isOtp("Bill due 18 Oct. Never share OTP/PIN, call 1860 267 6161."))
    }

    @Test
    fun `B29 a real otp is still an otp`() {
        none("Do not share OTP 482913 with anyone. Your bill of Rs 499 is due on 18 Oct.")
        none("Never share 482913 with anyone, it is your OTP for the Airtel bill due on 18 Oct")
        none("482913 is your OTP for the Airtel bill payment due on 18 Oct. Never share your OTP.")
        assertTrue(Filters.isOtp("Do not share this OTP: 4455"))
        assertTrue(Filters.isOtp("Your OTP is 4455"))
    }
}
