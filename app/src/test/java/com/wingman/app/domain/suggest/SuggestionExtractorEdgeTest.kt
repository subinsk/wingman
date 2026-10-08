package com.wingman.app.domain.suggest

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Real-world phrasings that trip naive rules, and the helpers (dates, times, amounts, filters) on their own. */
class SuggestionExtractorEdgeTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 10, 8, 10, 0, 0, 0, kolkata).toInstant()
    private val today = LocalDate.of(2026, 10, 8)

    private fun x(text: String, trusted: Boolean = true): Candidate? =
        SuggestionExtractor.extract(text, now, kolkata, trusted)

    private fun local(c: Candidate) = Instant.ofEpochMilli(c.dueAt!!).atZone(kolkata)

    private fun due(text: String, title: String, m: Int, d: Int, y: Int = 2026, amount: String? = null) {
        val c = x(text)
        assertNotNull("expected a candidate for: $text", c)
        assertEquals("title of: $text", title, c!!.title)
        assertEquals("date of: $text", LocalDate.of(y, m, d), local(c).toLocalDate())
        assertEquals("amount of: $text", amount, c.amount)
    }

    private fun none(text: String, trusted: Boolean = true) = assertNull("expected null for: $text", x(text, trusted))

    @Test
    fun `the date can follow a phrase naming the bill`() {
        due("Payment due date for your BESCOM bill is 20/10/2026", "Pay electricity bill", 10, 20)
        due("Last date for payment of your electricity bill: 21-10-2026. Amount Rs 1,240.", "Pay electricity bill", 10, 21, amount = "₹1,240")
        due("Airtel: Due date of your postpaid bill is 18 Oct. Bill amt Rs 499.", "Pay Airtel bill", 10, 18, amount = "₹499")
    }

    @Test
    fun `a weekday before the date is fine`() {
        due("Your Airtel bill of Rs 499 is due on Sun, 18 Oct.", "Pay Airtel bill", 10, 18, amount = "₹499")
        due("Your appointment is confirmed for Wednesday 14 October at 10 AM", "Appointment", 10, 14)
    }

    @Test
    fun `a range gives its end date`() {
        due("Your Jio pack is valid from 01 Oct to 30 Oct. Recharge on time.", "Recharge Jio", 10, 30)
        due("Tata Play: Your pack is valid 08/10/2026 - 22/10/2026.", "Recharge Tata Play", 10, 22)
    }

    @Test
    fun `dth balance wording`() {
        due("Tata Play: Your balance is Rs 25 which will last till 10 Oct. Recharge now.", "Recharge Tata Play", 10, 10)
        due("Dish TV: Your services will be deactivated on 12-10-2026 due to low balance. Recharge now.", "Recharge Dish TV", 10, 12)
        due("Sun Direct balance sufficient till 13 Oct. Recharge to avoid interruption.", "Recharge Sun Direct", 10, 13)
    }

    @Test
    fun `ignore-if-paid footers don't make a reminder a receipt`() {
        due("Your Airtel bill of Rs 499 is due on 18-Oct. Ignore if already paid.", "Pay Airtel bill", 10, 18, amount = "₹499")
        due("BESCOM bill Rs 900 due on 19 Oct. If paid, please ignore.", "Pay electricity bill", 10, 19, amount = "₹900")
        due("Your Vi bill of Rs 599 is due on 21 Oct. Paid already? Kindly ignore.", "Pay Vi bill", 10, 21, amount = "₹599")
        due("Amount to be paid: Rs 1,500. Due date 22/10/2026. Hathway broadband.", "Pay broadband bill", 10, 22, amount = "₹1,500")
    }

    @Test
    fun `a service reminder with a booking call to action`() {
        due("Your car is due for service on 25 Oct. Book now at maruti.co.in", "Car service", 10, 25)
    }

    @Test
    fun `fastag low balance is not a plan`() {
        none("Low balance in your FASTag. Recharge before 10 Oct to avoid double toll.")
    }

    @Test
    fun `explicit year far in the past rejects even a strong message`() {
        none("HDFC Bank Credit Card XX1234: Total due Rs 5,000. Payment due by 05-Jan-2026")
    }

    @Test
    fun `the first anchored date wins over a later note`() {
        due("Your Airtel bill of Rs 499 is due on 18 Oct. Late fee applies after 25 Oct.", "Pay Airtel bill", 10, 18, amount = "₹499")
        due(
            "Amount due Rs 499, bill date 01/10/2026, due date 20/10/2026. Jio Postpaid.",
            "Pay Jio bill", 10, 20, amount = "₹499",
        )
    }

    @Test
    fun `all-caps messages`() {
        due("DEAR CUSTOMER, YOUR BSNL BILL OF RS.650 IS DUE ON 20-OCT-2026. PLEASE PAY.", "Pay BSNL bill", 10, 20, amount = "₹650")
        due("YOUR LIC POLICY NO 123456789 PREMIUM RS 5,400 DUE DATE 28/10/2026", "Pay LIC premium", 10, 28, amount = "₹5,400")
    }

    @Test
    fun `notification title joined to body`() {
        due("Airtel Thanks. Your bill of Rs 499 is due on 18 Oct", "Pay Airtel bill", 10, 18, amount = "₹499")
        due("HDFC Bank. Credit Card XX1234: Total due Rs 2,000, due by 15 Nov", "Pay HDFC credit card bill", 11, 15, amount = "₹2,000")
    }

    @Test
    fun `paying by credit card is not a card bill`() {
        due(
            "LIC: Premium of Rs 12,000 for policy 1234 is due on 28/10/2026. Pay via credit card, UPI or net banking.",
            "Pay LIC premium", 10, 28, amount = "₹12,000",
        )
        due(
            "BESCOM bill of Rs 900 is due on 19 Oct. Pay using any credit card on the BESCOM Mithra app.",
            "Pay electricity bill", 10, 19, amount = "₹900",
        )
    }

    @Test
    fun `visits and other non-bills that mention due`() {
        due("Airtel: Technician visit is scheduled for 10 Oct between 10 AM - 1 PM.", "Technician visit", 10, 10)
        none("Assignment due on 15 Oct. Submit on the portal.")
        none("Your library book is due on 15 Oct.")
        none("Your SIP of Rs 5,000 will be debited on 10 Oct.")
        none("LIC: Your policy 1234 matures on 20 Oct 2026.")
        none("Your Netflix payment failed. Update payment details by 12 Oct to continue.")
        none("Your debit card ending 1234 will expire on 30 Nov 2026.")
        none("IRCTC: PNR 1234567890, Train 12345, DOJ 15-10-2026, Coach B1.")
        none("Your Uber ride is scheduled for tomorrow at 6 AM.")
        none("Splitwise: you owe Rs 500. Settle up by 15 Oct.")
        none("Your appointment slot for vaccination is available on 14 Oct. Book on CoWIN.")
        none("Reminder: your Netflix plan renews on 30 Oct")
        none("Your movie tickets for the 12 Oct show at 7 PM are confirmed.")
        none("Your table booking at Truffles is confirmed for 10 Oct, 8 PM.")
        none("HDFC Bank: Your FD of Rs 1,00,000 matures on 20 Oct 2026.")
        none("Your electricity supply will be interrupted on 10 Oct from 10 AM to 2 PM for maintenance.")
        none("Your Paytm wallet KYC expires on 31 Oct 2026.")
    }

    @Test
    fun `tonight is due today, all day`() {
        val c = x("Your Tata Play pack will expire tonight. Recharge now.")!!
        assertEquals("Recharge Tata Play", c.title)
        assertEquals(LocalDate.of(2026, 10, 8), local(c).toLocalDate())
        assertTrue(c.allDay)
    }

    @Test
    fun `kind and category conventions`() {
        val emi = x("Bajaj Finance: Your EMI of Rs 2,999 is due on 02-Nov")!!
        assertEquals(TaskKind.BILL, emi.kind)
        assertEquals(Category.BILLS, emi.category)
        val puc = x("Your PUC is valid upto 12-11-2026")!!
        assertEquals(TaskKind.EXPIRY, puc.kind)
        assertEquals(Category.DOCUMENTS, puc.category)
        val reminder = x("Reminder: Doctor visit tomorrow at 10 AM")!!
        assertEquals(TaskKind.TASK, reminder.kind)
        assertEquals(Category.HEALTH, reminder.category)
        assertEquals("Doctor visit", reminder.title)
        val dental = x("Hi, your appointment at Smile Dental Clinic is on 14/10 at 5 PM")!!
        assertEquals(Category.HEALTH, dental.category)
        assertEquals("Dental appointment", dental.title)
        assertEquals(LocalTime.of(17, 0), local(dental).toLocalTime())
        assertFalse(dental.allDay)
    }

    @Test
    fun `appointment details on separate lines`() {
        val c = x("Your appointment is confirmed.\nDate: 14/10/2026,\nTime: 10:30 AM\nDoctor: Dr. Rao")!!
        assertEquals("Appointment with Dr. Rao", c.title)
        assertEquals(LocalTime.of(10, 30), local(c).toLocalTime())
    }

    // ---- DateFinder on its own -------------------------------------------------------------------------------

    @Test
    fun `date finder resolves and orders dates`() {
        val hits = DateFinder.find("Statement 15 Oct, due 05/11/2026, then in 3 days", today)
        assertEquals(
            listOf(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 11, 5), LocalDate.of(2026, 10, 11)),
            hits.map { it.date },
        )
        assertEquals(listOf(false, true, false), hits.map { it.explicitYear })
    }

    @Test
    fun `date finder skips impossible dates and times that look like dates`() {
        assertTrue(DateFinder.find("31/02/2026 and 31-Nov", today).isEmpty())
        assertTrue(DateFinder.find("at 10.30 am, 7-8 AM, 24 hrs", today).isEmpty())
        // 29 Feb without a year: next year's, if that is a leap year; else no date.
        assertTrue(DateFinder.find("29 Feb", today).isEmpty())
        assertEquals(LocalDate.of(2028, 2, 29), DateFinder.find("29 Feb", LocalDate.of(2027, 12, 20)).single().date)
        // "14 Oct 10 AM": 10 is the hour, not the year.
        assertEquals(LocalDate.of(2026, 10, 14), DateFinder.find("14 Oct 10 AM", today).single().date)
    }

    @Test
    fun `numbers in words for in N days`() {
        assertEquals(LocalDate.of(2026, 10, 10), DateFinder.find("in two days", today).single().date)
        assertEquals(LocalDate.of(2026, 10, 10), DateFinder.find("day after tomorrow", today).single().date)
    }

    // ---- Amounts on their own --------------------------------------------------------------------------------

    @Test
    fun `amount picks the due one`() {
        assertEquals("₹12,345", Amounts.due("Min due Rs 620. Total due Rs 12,345.00")?.display)
        assertEquals("₹499", Amounts.due("Rs 499 is due on 18 Oct")?.display)
        assertNull(Amounts.due("Recharge with Rs 299 and get 2GB/day"))
        assertNull(Amounts.due("Call 121 for help, 24 hrs 500 times"))
        // Strict mode ignores a bare "amount".
        assertNull(Amounts.due("Recharge amount Rs 299", strict = true))
        assertEquals("₹299", Amounts.due("Recharge amount Rs 299")?.display)
        // Zero and credit balances say nothing is due.
        assertEquals(DueAmount("₹0", nothingDue = true), Amounts.due("Total Amt Due Rs 0.00"))
        assertEquals(DueAmount("₹1,250", nothingDue = true), Amounts.due("Total due Rs 1,250.00 Cr"))
        assertEquals(DueAmount("₹1,250", nothingDue = false), Amounts.due("Total due Rs 1,250.00 by 05 Nov"))
    }

    // ---- Filters on their own --------------------------------------------------------------------------------

    @Test
    fun `filters`() {
        assertTrue(Filters.isOtp("Your OTP is 1234"))
        assertTrue(Filters.isOtp("One-Time Password: 1234"))
        assertFalse(Filters.isOtp("Hotpot dinner tomorrow"))
        assertTrue(Filters.isPastTransaction("Rs 500 debited from a/c XX12"))
        assertFalse(Filters.isPastTransaction("EMI of Rs 500 will be debited on 05 Nov"))
        assertFalse(Filters.isPastTransaction("Bill due 18 Oct. Please ignore if already paid."))
        assertFalse(Filters.isPastTransaction("Your prepaid pack expires today"))
        assertTrue(Filters.isPromo("Get 10% off"))
        assertFalse(Filters.isPromo("Your plan expires today. Recharge now"))
        assertTrue(Filters.isDelivery("Your order has been shipped"))
    }
}
