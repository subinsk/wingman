package com.wingman.app.domain.suggest

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime

/** Review findings: year inference, 2-digit years, conditional phrases, 24/7, zero amounts, sender hints, OTP footers. */
class SuggestionExtractorReviewTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    /** Thu 8 Oct 2026, 10:00 IST. */
    private val oct8 = at(2026, 10, 8)

    private fun at(y: Int, m: Int, d: Int, h: Int = 10): Instant = ZonedDateTime.of(y, m, d, h, 0, 0, 0, kolkata).toInstant()

    private fun x(text: String, received: Instant = oct8, trusted: Boolean = true, hint: String? = null): Candidate? =
        SuggestionExtractor.extract(text, received, kolkata, trusted, hint)

    private fun expect(
        text: String,
        title: String,
        date: LocalDate,
        amount: String? = null,
        received: Instant = oct8,
        trusted: Boolean = true,
        hint: String? = null,
        kind: TaskKind = TaskKind.BILL,
        category: Category = Category.BILLS,
        time: LocalTime? = null,
    ) {
        val c = x(text, received, trusted, hint)
        assertNotNull("expected a candidate for: $text", c)
        c!!
        assertEquals("title of: $text", title, c.title)
        assertEquals("kind of: $text", kind, c.kind)
        assertEquals("category of: $text", category, c.category)
        assertEquals("amount of: $text", amount, c.amount)
        val due = Instant.ofEpochMilli(c.dueAt!!).atZone(kolkata)
        assertEquals("date of: $text", date, due.toLocalDate())
        assertEquals("time of: $text", time ?: LocalTime.of(9, 0), due.toLocalTime())
        assertEquals("allDay of: $text", time == null, c.allDay)
    }

    private fun none(text: String, received: Instant = oct8, trusted: Boolean = true, hint: String? = null) =
        assertNull("expected null for: $text", x(text, received, trusted, hint))

    // ---- 1. Year inference -----------------------------------------------------------------------------------

    @Test
    fun `a year-less date can be last year's`() {
        expect("Jio: Your plan expired on 30 Dec. Recharge now.", "Recharge Jio", LocalDate.of(2026, 12, 30), received = at(2027, 1, 5))
        expect("Your Airtel bill of Rs 499 is due on 30 Dec", "Pay Airtel bill", LocalDate.of(2026, 12, 30), "₹499", received = at(2027, 1, 5))
    }

    @Test
    fun `past-tense anchors never roll forward`() {
        expect("Your Airtel bill of Rs 499 was due on 05 Aug", "Pay Airtel bill", LocalDate.of(2026, 8, 5), "₹499")
        expect("Your Jio plan expired on 05 Jan", "Recharge Jio", LocalDate.of(2026, 1, 5), received = at(2026, 12, 20))
        // A past candidate is then hidden by isCurrent.
        val c = x("Your Airtel bill of Rs 499 was due on 05 Aug")!!
        assertEquals(false, c.isCurrent(oct8, kolkata))
    }

    @Test
    fun `a lapsed message keeps a recent date in the past`() {
        expect("LIC lapsed, premium due on 10 Jul", "Renew LIC policy", LocalDate.of(2026, 7, 10))
    }

    @Test
    fun `future tense still rolls forward`() {
        expect("Your Jio plan expires on 05 Jan", "Recharge Jio", LocalDate.of(2027, 1, 5), received = at(2026, 12, 20))
        expect("Your Jio services will be suspended on 05 Jan", "Recharge Jio", LocalDate.of(2027, 1, 5), received = at(2026, 12, 20))
        // No past wording: "05 Aug" on 8 Oct is 64 days back, so next August (inside the 60/305-day window).
        expect("Your Airtel bill of Rs 499 is due on 05 Aug", "Pay Airtel bill", LocalDate.of(2027, 8, 5), "₹499")
    }

    @Test
    fun `yearless window`() {
        val today = LocalDate.of(2026, 10, 8)
        assertEquals(LocalDate.of(2026, 8, 9), DateFinder.yearless(today, 8, 9)) // 60 days back
        assertEquals(LocalDate.of(2027, 8, 8), DateFinder.yearless(today, 8, 8)) // 61 days back -> next year
        assertEquals(LocalDate.of(2026, 12, 30), DateFinder.yearless(LocalDate.of(2027, 1, 5), 12, 30))
        assertEquals(LocalDate.of(2027, 1, 5), DateFinder.yearless(LocalDate.of(2026, 12, 20), 1, 5))
        assertEquals(LocalDate.of(2026, 1, 5), DateFinder.lastOnOrBefore(LocalDate.of(2026, 12, 20), MonthDay.of(1, 5)))
        assertEquals(LocalDate.of(2025, 12, 30), DateFinder.lastOnOrBefore(LocalDate.of(2026, 10, 8), MonthDay.of(12, 30)))
    }

    // ---- 2. 2-digit years don't swallow the next number --------------------------------------------------------

    @Test
    fun `the number after a date is not its year`() {
        expect("Your Airtel bill of Rs 499 is due on 18 Oct. 10 GB data added.", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        expect(
            "EMI of Rs 4,500 is due on 05 Nov. 36% p.a. interest on late payment.",
            "Pay loan EMI", LocalDate.of(2026, 11, 5), "₹4,500",
        )
        expect("Your Jio plan is valid till 18 Oct 28 days pack", "Recharge Jio", LocalDate.of(2026, 10, 18))
        expect("Your Airtel bill of Rs 499 is due on 18 Oct. 24x7 support on 121.", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        expect("Your Airtel bill of Rs 499 is due on 18 Oct 24x7 support", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        expect("Your Airtel bill of Rs 499 is due on 18 Oct 10 GB", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
    }

    @Test
    fun `an implausible 2-digit year falls back to the year-less date`() {
        expect("Your Airtel bill of Rs 499 is due on 18 Oct 45 minutes of talk time left", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        val hit = DateFinder.find("due 18 Oct 45 min", LocalDate.of(2026, 10, 8)).single()
        assertEquals(LocalDate.of(2026, 10, 18), hit.date)
        assertEquals("18 Oct", "due 18 Oct 45 min".substring(hit.start, hit.end))
    }

    @Test
    fun `real 2-digit years still work`() {
        expect("Your Airtel bill of Rs 499 is due on 18-Oct-26", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        expect("Your Airtel bill of Rs 499 is due on 18 Oct 26", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        expect("Your Airtel bill of Rs 499 is due on 18/Oct/26", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        expect("Your Airtel bill of Rs 499 is due on 18 Oct '26", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
        expect("Your Airtel bill of Rs 499 is due on 18 Oct, 2026", "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499")
    }

    // ---- 3. Conditional phrases aren't transactions ------------------------------------------------------------

    @Test
    fun `warnings about bounces and non-payment`() {
        expect(
            "EMI of Rs 4,500 will be debited on 05-Nov. Maintain sufficient balance to avoid bounce charges.",
            "Pay loan EMI", LocalDate.of(2026, 11, 5), "₹4,500",
        )
        expect(
            "Your Airtel bill of Rs 499 is due on 18 Oct. If payment is not received by 18 Oct, services may be barred.",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        expect(
            "HDFC Bank Credit Card XX1234: Total due Rs 5,000, due by 05 Nov. Available limit Rs 45,000",
            "Pay HDFC credit card bill", LocalDate.of(2026, 11, 5), "₹5,000",
        )
    }

    @Test
    fun `real transactions are still rejected`() {
        none("Rs 500 debited from a/c XX12 on 07-Oct-26. Avl Bal Rs 10,000")
        none("Available balance in a/c XX12 is Rs 10,000 as on 08-Oct")
        none("Your EMI of Rs 4,500 due on 05-Oct bounced. Pay now to avoid charges.")
        none("Payment of Rs 499 received for your Airtel bill. Thank you!")
    }

    // ---- 4. 24/7 ---------------------------------------------------------------------------------------------

    @Test
    fun `24 by 7 is not 24 July`() {
        expect(
            "Your Airtel bill of Rs 499 is due on 18 Oct. Pay 24/7 on Airtel Thanks app",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        val today = LocalDate.of(2026, 10, 8)
        assertTrue(DateFinder.find("Support 24/7", today).isEmpty())
        assertTrue(DateFinder.find("24/365", today).isEmpty())
        assertEquals(MonthDay.of(7, 24), MonthDay.from(DateFinder.find("24/07", today).single().date))
    }

    // ---- 5. Zero or credit amounts -----------------------------------------------------------------------------

    @Test
    fun `nothing due is not a bill`() {
        none("HDFC Bank Credit Card XX1234: Total Amt Due Rs 0.00, Min Amt Due Rs 0.00. Due date 05-Nov-26")
        none("ICICI Bank Credit Card XX5678: Total due Rs 1,250.00 Cr. Payment due by 05 Nov")
        none("Your Airtel bill of Rs 0 is due on 18 Oct")
    }

    // ---- 6. Sender hints ---------------------------------------------------------------------------------------

    @Test
    fun `the sender names the provider when the text doesn't`() {
        val bill = "Your bill of Rs 499 is due on 18 Oct"
        expect(bill, "Pay bill", LocalDate.of(2026, 10, 18), "₹499")
        expect(bill, "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499", hint = "AX-AIRTEL")
        expect(bill, "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499", hint = "Airtel Thanks")
        expect(bill, "Pay Jio bill", LocalDate.of(2026, 10, 18), "₹499", hint = "JD-JIOINF-S")
        expect(bill, "Pay Jio bill", LocalDate.of(2026, 10, 18), "₹499", hint = "MyJio")
        expect(bill, "Pay electricity bill", LocalDate.of(2026, 10, 18), "₹499", hint = "BZ-BESCOM")
        expect("Your postpaid bill of Rs 499 is due on 18 Oct", "Pay Vi bill", LocalDate.of(2026, 10, 18), "₹499", hint = "VM-VICARE")
        expect("Your plan expires on 20 Oct. Recharge now.", "Recharge plan", LocalDate.of(2026, 10, 20))
        expect("Your plan expires on 20 Oct. Recharge now.", "Recharge Jio", LocalDate.of(2026, 10, 20), hint = "JD-JIOINF-S")
        expect("Your pack expires on 20 Oct. Recharge now.", "Recharge Tata Play", LocalDate.of(2026, 10, 20), hint = "TATAPL")
        expect(
            "Credit Card XX1234 statement: Total due Rs 5,000, due by 05 Nov",
            "Pay HDFC credit card bill", LocalDate.of(2026, 11, 5), "₹5,000", hint = "VM-HDFCBK",
        )
        expect(
            "EMI of Rs 4,500 for loan a/c XX123 is due on 05-11-2026",
            "Pay HDFC loan EMI", LocalDate.of(2026, 11, 5), "₹4,500", hint = "VM-HDFCBK",
        )
        expect(
            "EMI of Rs 2,999 is due on 02-Nov",
            "Pay Bajaj Finance EMI", LocalDate.of(2026, 11, 2), "₹2,999", hint = "VK-BAJAJF",
        )
        expect(
            "Your premium of Rs 12,000 is due on 28/10/2026",
            "Pay LIC premium", LocalDate.of(2026, 10, 28), "₹12,000", hint = "LICIND",
        )
        expect(
            "Your sample collection is scheduled for tomorrow 7-8 AM",
            "Thyrocare sample collection", LocalDate.of(2026, 10, 9), hint = "VM-THYROC",
            kind = TaskKind.TASK, category = Category.HEALTH, time = LocalTime.of(7, 0),
        )
    }

    @Test
    fun `the hint never overrides the text`() {
        expect("Your Jio bill of Rs 399 is due on 15 Oct", "Pay Jio bill", LocalDate.of(2026, 10, 15), "₹399", hint = "AX-AIRTEL")
        expect("Your internet bill of Rs 700 is due on 18 Oct", "Pay broadband bill", LocalDate.of(2026, 10, 18), "₹700", hint = "AX-AIRTEL")
        expect(
            "ICICI Bank Credit Card XX5678: Total due Rs 8,456 due by 25 Oct",
            "Pay ICICI credit card bill", LocalDate.of(2026, 10, 25), "₹8,456", hint = "VM-HDFCBK",
        )
        expect("Bajaj Finance: Your EMI of Rs 2,999 is due on 02-Nov", "Pay Bajaj Finance EMI", LocalDate.of(2026, 11, 2), "₹2,999", hint = "VM-HDFCBK")
    }

    @Test
    fun `the hint never makes an untrusted message trusted`() {
        // A personal number can't carry a brand hint, and even if one is passed it doesn't name the bill.
        expect("Your bill of Rs 499 is due on 18 Oct", "Pay bill", LocalDate.of(2026, 10, 18), "₹499", trusted = false, hint = "AX-AIRTEL")
        none("the bill is due on 18 Oct", trusted = false, hint = "AX-AIRTEL")
        none("Your sample collection is scheduled for tomorrow 7-8 AM", trusted = false, hint = "VM-THYROC")
        none("Your plan expires on 20 Oct. Recharge now.", trusted = false, hint = "JD-JIOINF-S")
        // A phone number as the hint changes nothing.
        expect("Your bill of Rs 499 is due on 18 Oct", "Pay bill", LocalDate.of(2026, 10, 18), "₹499", hint = "+919876543210")
    }

    @Test
    fun `hint words`() {
        assertEquals("Airtel", hintWords("AX-AIRTEL"))
        assertEquals("Airtel", hintWords("VM-AIRTL"))
        assertEquals("Jio", hintWords("JD-JIOINF-S"))
        assertEquals("HDFC", hintWords("VM-HDFCBK"))
        assertEquals("ICICI", hintWords("AD-ICICIB"))
        assertEquals("SBI", hintWords("BX-SBICRD"))
        assertEquals("SBI", hintWords("SBIINB"))
        assertEquals("HDFC Life", hintWords("VM-HDFCLI"))
        assertEquals("BESCOM", hintWords("BZ-BESCOM"))
        assertEquals("Airtel DTH", hintWords("AX-AIRDTH"))
        assertEquals("Airtel Thanks", hintWords("Airtel Thanks"))
        assertEquals("HDFC Bank", hintWords("HDFC Bank"))
        assertEquals("MyJio Jio", hintWords("MyJio"))
        assertEquals("", hintWords("+919876543210"))
        assertEquals("", hintWords("9876543210"))
        assertEquals("", hintWords("57575"))
        assertEquals("", hintWords(null))
        assertEquals("", hintWords(" "))
    }

    // ---- 7. OTP safety footers ---------------------------------------------------------------------------------

    @Test
    fun `an otp safety footer doesn't hide a reminder`() {
        expect(
            "HDFC Bank Credit Card XX1234: Total due Rs 5,000, payment due by 05 Nov. Never share your OTP with anyone.",
            "Pay HDFC credit card bill", LocalDate.of(2026, 11, 5), "₹5,000",
        )
        expect(
            "Your Airtel bill of Rs 499 is due on 18 Oct. Airtel never asks for your OTP or PIN.",
            "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹499",
        )
        expect(
            "LIC premium of Rs 12,000 is due on 28/10/2026. Do not share OTP, PIN or CVV with anyone.",
            "Pay LIC premium", LocalDate.of(2026, 10, 28), "₹12,000",
        )
    }

    @Test
    fun `a real otp is still rejected`() {
        none("123456 is your OTP for payment of Rs 499 due on 18 Oct. Do not share it with anyone.")
        none("Do not share OTP 482913 with anyone. Your bill of Rs 499 is due on 18 Oct.")
        none("OTP for your Airtel bill payment is 123456. Never share your OTP.")
        assertTrue(Filters.isOtp("Your OTP is 4455"))
    }
}
