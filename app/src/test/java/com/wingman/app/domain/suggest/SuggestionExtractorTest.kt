package com.wingman.app.domain.suggest

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class SuggestionExtractorTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    /** Thu 8 Oct 2026, 10:00 IST: when most of these messages arrive. */
    private val now = at(2026, 10, 8, 10, 0)

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Instant =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, kolkata).toInstant()

    private fun x(text: String, trusted: Boolean = true, received: Instant = now): Candidate? =
        SuggestionExtractor.extract(text, received, kolkata, trusted)

    private fun day(m: Int, d: Int, y: Int = 2026) = LocalDate.of(y, m, d)

    /** Asserts the whole candidate. [time] null means all-day (09:00). [date] null means undated. */
    private fun expect(
        text: String,
        title: String,
        kind: TaskKind,
        category: Category,
        date: LocalDate?,
        time: LocalTime? = null,
        amount: String? = null,
        trusted: Boolean = true,
        received: Instant = now,
    ) {
        val c = x(text, trusted, received)
        assertNotNull("expected a candidate for: $text", c)
        c!!
        assertEquals("title of: $text", title, c.title)
        assertEquals("kind of: $text", kind, c.kind)
        assertEquals("category of: $text", category, c.category)
        assertEquals("amount of: $text", amount, c.amount)
        if (date == null) {
            assertNull("dueAt of: $text", c.dueAt)
        } else {
            val expected = ZonedDateTime.of(date, time ?: LocalTime.of(9, 0), kolkata).toInstant().toEpochMilli()
            assertEquals("due of: $text -> ${c.dueAt?.let { Instant.ofEpochMilli(it).atZone(kolkata) }}", expected, c.dueAt)
            assertEquals("allDay of: $text", time == null, c.allDay)
        }
    }

    private fun bill(text: String, title: String, date: LocalDate?, amount: String? = null, time: LocalTime? = null, trusted: Boolean = true, received: Instant = now) =
        expect(text, title, TaskKind.BILL, Category.BILLS, date, time, amount, trusted, received)

    private fun none(text: String, trusted: Boolean = true, received: Instant = now) =
        assertNull("expected null for: $text", x(text, trusted, received))

    // ---- Bills -------------------------------------------------------------------------------------------------

    @Test
    fun `telecom postpaid bills`() {
        bill("Your Airtel bill of Rs 499 is due on 18-Oct", "Pay Airtel bill", day(10, 18), "₹499")
        bill(
            "Dear Customer, your Airtel Postpaid bill for 98XXXXXX10 of Rs.749.00 is due on 21-Oct-2026. Pay now via Airtel Thanks app: https://i.airtel.in/pay",
            "Pay Airtel bill", day(10, 21), "₹749",
        )
        bill(
            "Jio Postpaid: Your bill amount of Rs 399 for Jio Number 70XXXXXX21 is due on 15/10/2026. Pay on MyJio app to avoid late fee. Ignore if already paid.",
            "Pay Jio bill", day(10, 15), "₹399",
        )
        bill("Vi Postpaid: Bill of Rs 599.00 is due by 25 Oct. Pay at vi.in/pay", "Pay Vi bill", day(10, 25), "₹599")
        bill(
            "Dear BSNL customer, your landline bill Rs 650 is due on 20.10.2026. Kindly pay before due date to avoid disconnection.",
            "Pay BSNL bill", day(10, 20), "₹650",
        )
        bill("Vodafone Idea: Your bill of INR 499 is due on Oct 30, 2026.", "Pay Vi bill", day(10, 30), "₹499")
    }

    @Test
    fun `electricity bills map boards to one title`() {
        bill("Electricity bill ₹1,240 due 20/10/2026", "Pay electricity bill", day(10, 20), "₹1,240")
        bill(
            "Dear Customer, your BESCOM bill amount Rs.1,240.00 for a/c 12345 is due on 20.10.2026",
            "Pay electricity bill", day(10, 20), "₹1,240",
        )
        bill(
            "MSEDCL: Bill of Rs 2,315.00 for Consumer No 170012345678 for Sep-2026 is generated. Due date 19-10-2026. Pay online at www.mahadiscom.in",
            "Pay electricity bill", day(10, 19), "₹2,315",
        )
        bill(
            "Tata Power: Your electricity bill for CA No. 60012345 of Rs 3,456.50 is due on 22-Oct-2026.",
            "Pay electricity bill", day(10, 22), "₹3,456.50",
        )
        bill(
            "BSES Rajdhani: Bill amt Rs 1,890 for CA 1501234567 due date 17/10/2026. Pay via BSES app.",
            "Pay electricity bill", day(10, 17), "₹1,890",
        )
        bill("Adani Electricity: Your bill of Rs. 4,210 is due on 24th Oct.", "Pay electricity bill", day(10, 24), "₹4,210")
        bill("TANGEDCO: EB bill Rs 780 for service no 0123456 due by 14/10", "Pay electricity bill", day(10, 14), "₹780")
        bill("Your power bill of Rs 1,100 is due tomorrow.", "Pay electricity bill", day(10, 9), "₹1,100")
    }

    @Test
    fun `gas, water and broadband bills`() {
        bill(
            "IGL: Dear Customer, your PNG bill of Rs 612 for BP No 1234567 is due on 16-Oct-2026. Pay via IGL Connect app.",
            "Pay gas bill", day(10, 16), "₹612",
        )
        bill("Mahanagar Gas: Bill amount Rs. 845.00 due by 19 Oct 2026. CA No 210012345.", "Pay gas bill", day(10, 19), "₹845")
        bill("BWSSB: Your water bill of Rs 320 is due on 31-10-2026", "Pay water bill", day(10, 31), "₹320")
        bill("JioFiber: Your bill of Rs 1,178 is due on 12-Oct-2026. Pay now on MyJio.", "Pay broadband bill", day(10, 12), "₹1,178")
        bill("Airtel Xstream Fiber bill of Rs 999 is due on 20 Oct.", "Pay broadband bill", day(10, 20), "₹999")
        bill("ACT Fibernet: Your bill of Rs 1,060.82 is due on 15/10/2026.", "Pay broadband bill", day(10, 15), "₹1,060.82")
        bill("Hathway: Your internet bill of Rs 700 is due on 18th October 2026", "Pay broadband bill", day(10, 18), "₹700")
    }

    @Test
    fun `unknown provider bill and undated strong due phrases`() {
        bill("Your bill of Rs 2,000 is due on 25/10/2026.", "Pay bill", day(10, 25), "₹2,000")
        bill("Society maintenance bill of Rs 3,500 is due by 10 Nov.", "Pay maintenance bill", day(11, 10), "₹3,500")
        bill("LIC premium due", "Pay LIC premium", null)
        bill("Your bill is due. Please pay at the earliest.", "Pay bill", null)
        // Undated is only for trusted senders.
        none("LIC premium due", trusted = false)
        // "due" with no date and no strong phrase: not enough.
        none("Your Airtel bill has been generated. Check the app for details.")
    }

    // ---- Credit cards ------------------------------------------------------------------------------------------

    @Test
    fun `credit card statements take the total and the due date`() {
        bill(
            "HDFC Bank Credit Card XX1234 statement: Total due Rs 12,345.00, Minimum due Rs 620.00, payment due by 05 Nov",
            "Pay HDFC credit card bill", day(11, 5), "₹12,345",
        )
        bill(
            "ICICI Bank Credit Card XX5678 Statement is sent to your registered email. Total Amount Due: INR 8,456.00; Minimum Amount Due: INR 423.00; Payment Due Date: 25-OCT-26.",
            "Pay ICICI credit card bill", day(10, 25), "₹8,456",
        )
        bill(
            "Your SBI Card ending 4321 statement has been generated. Total Amt Due Rs 5,000; Min Amt Due Rs 250. Payment due date 15 Nov 2026.",
            "Pay SBI credit card bill", day(11, 15), "₹5,000",
        )
        bill(
            "Axis Bank Credit Card XX4321: Total Amount Due Rs 3,250.75 Min Due Rs 162.54 Due Date 12-11-2026",
            "Pay Axis credit card bill", day(11, 12), "₹3,250.75",
        )
        bill(
            "American Express: Your Card ending 31004 statement is ready. Total amount due INR 23,450.00, minimum amount due INR 1,172.50 is due on 18 Oct 2026.",
            "Pay Amex credit card bill", day(10, 18), "₹23,450",
        )
        bill(
            "Kotak Credit Card xx9876: Statement date 15 Oct. Total due Rs 4,560. Pay by 05 Nov to avoid late fee.",
            "Pay Kotak credit card bill", day(11, 5), "₹4,560",
        )
        bill("Your credit card payment of Rs 1,500 is due on 03/11/2026", "Pay credit card bill", day(11, 3), "₹1,500")
    }

    @Test
    fun `credit card statement date is not the due date`() {
        bill(
            "HDFC Bank Credit Card XX1111: Statement date 01-10-2026. Total due Rs 9,999. Due date 21-10-2026",
            "Pay HDFC credit card bill", day(10, 21), "₹9,999",
        )
        // A statement with no due date at all is not a candidate.
        none("HDFC Bank Credit Card XX1111 statement for Sep 2026 is ready. Total due Rs 9,999.")
    }

    // ---- EMI ---------------------------------------------------------------------------------------------------

    @Test
    fun `emi reminders and auto-debits`() {
        bill("EMI of Rs 4,500 for loan a/c XX123 is due on 05-11-2026", "Pay loan EMI", day(11, 5), "₹4,500")
        bill("Bajaj Finance: Your EMI of Rs 2,999 is due on 02-Nov", "Pay Bajaj Finance EMI", day(11, 2), "₹2,999")
        bill(
            "EMI of Rs 4,500 will be debited on 05-Nov, please keep sufficient balance",
            "Pay loan EMI", day(11, 5), "₹4,500",
        )
        bill(
            "Dear Customer, EMI of Rs 12,000 for your HDFC Bank Home Loan a/c XX5678 will be debited on 05-Nov-2026. Please maintain sufficient balance.",
            "Pay HDFC home loan EMI", day(11, 5), "₹12,000",
        )
        bill(
            "Tata Capital: EMI of Rs.6,250/- for Personal Loan No. TCFPL0123 is due on 10/11/2026.",
            "Pay Tata Capital EMI", day(11, 10), "₹6,250",
        )
        bill(
            "Your ICICI Bank car loan EMI of INR 15,400 will be auto-debited from your a/c XX1234 on 07-Nov-2026.",
            "Pay ICICI car loan EMI", day(11, 7), "₹15,400",
        )
    }

    @Test
    fun `emi already paid or bounced is not a task`() {
        none("Your EMI of Rs 4,500 has been debited from a/c XX12 on 05-Oct-2026")
        none("Your EMI of Rs 4,500 has been paid. Thank you.")
        none("Bajaj Finance: Payment of Rs 2,999 towards EMI received on 02-Oct. Thank you.")
        none("Your EMI of Rs 4,500 due on 05-Oct bounced. Pay now to avoid charges.")
        none("Convert your purchase of Rs 25,000 to EMI at 13% p.a. before 31 Oct")
    }

    // ---- Insurance ---------------------------------------------------------------------------------------------

    @Test
    fun `insurance premiums and renewals`() {
        bill(
            "Your LIC policy 12345678 premium of Rs 12,000 is due on 28/10/2026",
            "Pay LIC premium", day(10, 28), "₹12,000",
        )
        bill("Your car insurance policy expires on 12-Nov-2026. Renew now", "Renew car insurance", day(11, 12))
        bill(
            "Dear Customer, your Star Health policy no. P/123/2026 is due for renewal on 15-Nov-2026. Premium Rs 18,500.",
            "Renew health insurance", day(11, 15), "₹18,500",
        )
        bill(
            "ICICI Lombard: Your two wheeler policy for KA01AB1234 expires on 30-10-2026. Renew in 2 mins at ilgic.in",
            "Renew bike insurance", day(10, 30),
        )
        bill(
            "HDFC Life: Premium of Rs 25,000 for policy 1234 is due on 01-Nov-2026. Pay online to keep your cover active.",
            "Pay HDFC Life premium", day(11, 1), "₹25,000",
        )
        bill("Max Life: Your term plan premium of Rs 9,800 is due on 20 Oct", "Pay Max Life premium", day(10, 20), "₹9,800")
        bill("Your health insurance policy will lapse on 25/10/2026. Renew today.", "Renew health insurance", day(10, 25))
    }

    // ---- Recharge / plan / subscription ------------------------------------------------------------------------

    @Test
    fun `prepaid plan expiries`() {
        bill("Your Jio plan expires on 20-Oct-2026. Recharge now: www.jio.com/r", "Recharge Jio", day(10, 20))
        bill("Airtel: Your pack expires today", "Recharge Airtel", day(10, 8))
        bill("Your Vi pack validity ends in 2 days. Recharge now to stay connected.", "Recharge Vi", day(10, 10))
        bill("Your plan is valid till 25/10/2026. Recharge before it ends.", "Recharge plan", day(10, 25))
        bill("Jio: Your plan expires tomorrow. Recharge with Rs 299 & get 2GB/day.", "Recharge Jio", day(10, 9))
        bill("BSNL: Validity of your mobile 94XXXXXX12 expires on 16-10-2026.", "Recharge BSNL", day(10, 16))
    }

    @Test
    fun `dth and broadband plans`() {
        bill("Tata Play: Your subscription expires on 22-Oct. Recharge now to keep watching.", "Recharge Tata Play", day(10, 22))
        bill("Tata Sky balance will end on 15 Oct. Recharge now.", "Recharge Tata Play", day(10, 15))
        bill("Dish TV: Your pack will expire in 3 days. Recharge today.", "Recharge Dish TV", day(10, 11))
        bill("d2h: Your account validity is till 19/10/2026. Recharge to continue services.", "Recharge d2h", day(10, 19))
        bill("Airtel DTH: Your pack expires on 14 Oct.", "Recharge Airtel DTH", day(10, 14))
        bill("Your JioFiber plan expires on 28-Oct-2026. Recharge to stay connected.", "Recharge JioFiber", day(10, 28))
    }

    @Test
    fun `subscriptions`() {
        bill("Your Netflix subscription ends on 30 Oct", "Renew Netflix", day(10, 30))
        bill("Your Amazon Prime membership expires on 05 Nov 2026.", "Renew Amazon Prime", day(11, 5))
        bill("Spotify Premium: your plan ends on 12 Oct", "Renew Spotify", day(10, 12))
        bill("Your gym membership expires on 31-10-2026. Visit the front desk to renew.", "Renew membership", day(10, 31))
    }

    // ---- Documents ---------------------------------------------------------------------------------------------

    @Test
    fun `document expiries`() {
        val docs = listOf(
            "Your vehicle KA01AB1234 PUC is valid upto 12-11-2026. Get it renewed before expiry." to "Renew PUC certificate",
            "Your Driving Licence KA0120200001234 will expire on 05-Jan-2027. Apply for renewal at parivahan.gov.in" to "Renew driving licence",
            "Parivahan: Registration Certificate of vehicle MH12AB1234 expires on 20/12/2026" to "Renew vehicle registration",
            "Your passport J1234567 expires on 15 Mar 2027. Apply for re-issue on Passport Seva." to "Renew passport",
            "FASTag KYC for vehicle DL3CAB1234 expires on 31-10-2026. Update KYC to keep your tag active." to "Update FASTag KYC",
        )
        val dates = listOf(day(11, 12), day(1, 5, 2027), day(12, 20), day(3, 15, 2027), day(10, 31))
        docs.zip(dates).forEach { (pair, date) ->
            expect(pair.first, pair.second, TaskKind.EXPIRY, Category.DOCUMENTS, date)
        }
    }

    @Test
    fun `documents need a trusted sender and an end date`() {
        none("Your PUC is valid upto 12-11-2026", trusted = false)
        none("Your Driving Licence will expire on 05-Jan-2027", trusted = false)
        none("Your passport has been dispatched via Speed Post")
    }

    // ---- Appointments ------------------------------------------------------------------------------------------

    @Test
    fun `health appointments`() {
        expect(
            "Your appointment with Dr. Sharma at Apollo Clinic is confirmed for 14 Oct 2026 at 10:30 AM",
            "Appointment with Dr. Sharma", TaskKind.TASK, Category.HEALTH, day(10, 14), LocalTime.of(10, 30),
        )
        expect(
            "Thyrocare: sample collection scheduled for tomorrow 7-8 AM",
            "Thyrocare sample collection", TaskKind.TASK, Category.HEALTH, day(10, 9), LocalTime.of(7, 0),
        )
        expect(
            "Practo: Your appointment with Dr Anita Rao is confirmed on 12/10/2026 at 6:15 PM. Clinic: Smile Dental.",
            "Appointment with Dr. Anita Rao", TaskKind.TASK, Category.HEALTH, day(10, 12), LocalTime.of(18, 15),
        )
        expect(
            "Apollo 24|7: Your consultation is booked for 15-Oct-2026, 11:00 AM.",
            "Apollo appointment", TaskKind.TASK, Category.HEALTH, day(10, 15), LocalTime.of(11, 0),
        )
        expect(
            "Dr Lal PathLabs: Home collection booked for 10 Oct between 7:00 AM and 9:00 AM.",
            "Dr Lal PathLabs sample collection", TaskKind.TASK, Category.HEALTH, day(10, 10), LocalTime.of(7, 0),
        )
        expect(
            "Your vaccination appointment is scheduled on 20 Oct 2026 at 9:30 am at City Hospital.",
            "Vaccination", TaskKind.TASK, Category.HEALTH, day(10, 20), LocalTime.of(9, 30),
        )
        expect(
            "Appointment Date: 16-10-2026 Time: 04:30 PM at Fortis Hospital. Please arrive 15 mins early.",
            "Appointment at Fortis Hospital", TaskKind.TASK, Category.HEALTH, day(10, 16), LocalTime.of(16, 30),
        )
    }

    @Test
    fun `other appointments`() {
        expect(
            "Your car service is scheduled on 12/10/2026 at 9:00 AM",
            "Car service", TaskKind.TASK, Category.PERSONAL, day(10, 12), LocalTime.of(9, 0),
        )
        expect(
            "Passport Seva: Your appointment at PSK Bengaluru is confirmed for 21 Oct 2026 at 09:45 AM.",
            "Passport appointment", TaskKind.TASK, Category.PERSONAL, day(10, 21), LocalTime.of(9, 45),
        )
        expect(
            "Your bike is due for service on 25 Oct. Book a slot with us.",
            "Bike service", TaskKind.TASK, Category.PERSONAL, day(10, 25),
        )
        expect(
            "Your appointment is tomorrow at 10 AM.",
            "Appointment", TaskKind.TASK, Category.PERSONAL, day(10, 9), LocalTime.of(10, 0),
        )
    }

    @Test
    fun `appointments need a trusted sender, a date and no cancellation`() {
        none("Your appointment with Dr. Sharma is confirmed for 14 Oct 2026 at 10:30 AM", trusted = false)
        none("Your appointment with Dr. Sharma on 14 Oct has been cancelled.")
        none("Your appointment request has been noted. We will call you to confirm.")
        none("Book an appointment with top doctors on Practo")
    }

    // ---- Reminders ---------------------------------------------------------------------------------------------

    @Test
    fun `reminder messages`() {
        expect(
            "Reminder: PTM at school on 15 Oct at 11 AM",
            "PTM at school", TaskKind.TASK, Category.PERSONAL, day(10, 15), LocalTime.of(11, 0),
        )
        expect(
            "REMINDER: Annual day rehearsal tomorrow at 4 PM. Parents are requested to attend.",
            "Annual day rehearsal", TaskKind.TASK, Category.PERSONAL, day(10, 9), LocalTime.of(16, 0),
        )
        expect(
            "Reminder - Pay school fees. Last date 20 Oct 2026.",
            "Pay school fees", TaskKind.TASK, Category.PERSONAL, day(10, 20),
        )
        expect(
            "Reminder: Society AGM is scheduled on 18/10/2026 at 6 PM in the clubhouse.",
            "Society AGM", TaskKind.TASK, Category.PERSONAL, day(10, 18), LocalTime.of(18, 0),
        )
        none("Reminder: on 15 Oct")
        none("Reminder: PTM at school on 15 Oct at 11 AM", trusted = false)
        none("Reminder: please complete your profile.")
    }

    // ---- Untrusted senders -------------------------------------------------------------------------------------

    @Test
    fun `untrusted senders only get strong bill patterns`() {
        bill("Your Airtel bill of Rs 499 is due on 18-Oct", "Pay Airtel bill", day(10, 18), "₹499", trusted = false)
        bill("electricity bill of Rs 1,240 is due on 20 Oct, please pay", "Pay electricity bill", day(10, 20), "₹1,240", trusted = false)
        none("the electricity bill is due on 20 Oct", trusted = false)
        none("Your Jio plan expires on 20-Oct-2026. Recharge now", trusted = false)
        none("Your car insurance policy expires on 12-Nov-2026. Renew now", trusted = false)
        none("Your bill is due", trusted = false)
        none("bill paid, thanks", trusted = false)
        none("see you tomorrow at 5", trusted = false)
    }

    // ---- Negatives ---------------------------------------------------------------------------------------------

    @Test
    fun `otps are never candidates`() {
        listOf(
            "OTP for your Airtel bill payment is 123456. Do not share it with anyone.",
            "123456 is your OTP for HDFC Bank credit card payment of Rs 12,345 due on 05 Nov",
            "Your one time password for paying the BESCOM bill due 20/10/2026 is 4455",
            "Use verification code 998877 to log in. Bill due 18 Oct.",
            "482913 is your code for Jio. Your plan expires on 20 Oct.",
            "Your login code is 1234",
            "Security code 5566 for EMI payment due on 05-11-2026",
            "Your auth code: 7788",
            "Passcode 1122 for appointment confirmed for 14 Oct",
            "Your Otp is 4455 for LIC premium due",
        ).forEach { none(it) }
    }

    @Test
    fun `promotions are never candidates`() {
        listOf(
            "Get 20% cashback on your Airtel bill payment due on 18 Oct via Paytm!",
            "Flat 10% off on electricity bill payments. Offer valid till 31 Oct.",
            "Congratulations! You have won a voucher worth Rs 500. Claim by 15 Oct.",
            "You are pre-approved for a personal loan of Rs 5,00,000. EMI starting Rs 999. Apply now.",
            "Convert your HDFC credit card spends to EMI. Limited period offer till 30 Nov.",
            "Jio: Recharge with Rs 299 & get 25% extra data. Offer ends on 20 Oct.",
            "Big Diwali Sale ends tomorrow! Shop now.",
            "Exclusive deal: Netflix subscription at Rs 99 till 31 Oct",
            "Use coupon SAVE50 to save Rs 50 on your bill due 20 Oct",
            "Your reward points expire on 31-10-2026. Redeem now!",
            "Lucky draw: you could win an iPhone. Last date 25 Oct.",
            "Upgrade now to Airtel Black. Free trial for 30 days, plan valid till 15 Nov.",
            "Instant loan offer of Rs 50,000 valid till 20 Oct. T&C apply.",
        ).forEach { none(it) }
    }

    @Test
    fun `transaction alerts are never candidates`() {
        listOf(
            "Rs 500 debited from a/c XX12 on 07-Oct-26. Avl Bal Rs 10,234.50",
            "Rs.2,000 credited to your a/c XX4567 on 08-10-2026 by NEFT. Avl bal: Rs 15,000",
            "You have spent Rs 1,240 on your HDFC Credit Card XX1234 at AMAZON on 07-10-2026",
            "Rs 5,000 withdrawn from ATM on 07 Oct using card XX9988",
            "Payment of Rs 499 received for your Airtel bill. Thank you!",
            "Your payment of Rs 1,240 towards BESCOM bill is successful.",
            "Thank you for your payment of Rs 12,345 towards your credit card. Due date 05 Nov.",
            "Sent Rs.250 to Ramesh via UPI on 08-10-26. Ref 6123456789",
            "Rs 250 sent to merchant@upi from a/c XX12",
            "Recharge of Rs 299 for Jio 70XXXXXX21 successful. Plan valid till 05-Nov-2026.",
            "Your LIC premium of Rs 12,000 has been received. Next due date 28/04/2027.",
            "Refund of Rs 499 processed for order 1234 on 07 Oct",
        ).forEach { none(it) }
    }

    @Test
    fun `deliveries, news and chats are never candidates`() {
        listOf(
            "Your order #402-1234 has been shipped and will arrive on 12 Oct.",
            "Out for delivery: your parcel will be delivered today by 7 PM.",
            "Your Amazon package was delivered on 07 Oct.",
            "Courier AWB 1234567 dispatched, expected delivery 10/10/2026",
            "Sensex ends 300 points higher on 08 Oct",
            "see you tomorrow at 5",
            "Happy birthday! Party on 15 Oct at 8 PM",
            "Can you pay me back by Friday?",
            "Meeting moved to 3 PM tomorrow",
            "",
        ).forEach { none(it) }
    }

    @Test
    fun `untrusted chats about appointments and reminders`() {
        none("Reminder: dinner at mom's on 15 Oct at 8 PM", trusted = false)
        none("my appointment with Dr. Rao is on 14 Oct at 10 AM", trusted = false)
        none("Your car service is scheduled on 12/10/2026 at 9:00 AM", trusted = false)
    }

    // ---- Dates -------------------------------------------------------------------------------------------------

    @Test
    fun `date formats`() {
        val cases = listOf(
            "18-Oct" to day(10, 18),
            "18-Oct-2026" to day(10, 18),
            "18-Oct-26" to day(10, 18),
            "18 Oct" to day(10, 18),
            "18th Oct" to day(10, 18),
            "18 October 2026" to day(10, 18),
            "18th of October" to day(10, 18),
            "Oct 18" to day(10, 18),
            "Oct 18 2026" to day(10, 18),
            "October 18, 2026" to day(10, 18),
            "20/10/2026" to day(10, 20),
            "20/10/26" to day(10, 20),
            "20-10-2026" to day(10, 20),
            "20.10.2026" to day(10, 20),
            "2026-10-20" to day(10, 20),
            "20/10" to day(10, 20),
            "today" to day(10, 8),
            "tonight" to day(10, 8),
            "tomorrow" to day(10, 9),
            "in 3 days" to day(10, 11),
            "within 7 days" to day(10, 15),
            "05 Sept" to day(9, 5),
            "5 SEP 2027" to day(9, 5, 2027),
            "1st Nov" to day(11, 1),
            "Nov 2nd" to day(11, 2),
            "DEC 31" to day(12, 31),
        )
        cases.forEach { (date, expected) ->
            bill("Your Airtel bill of Rs 499 is due on $date.", "Pay Airtel bill", expected, "₹499")
        }
    }

    @Test
    fun `year inference rolls over in december`() {
        val dec20 = at(2026, 12, 20, 11)
        bill("Your Airtel bill of Rs 499 is due on 05 Jan", "Pay Airtel bill", day(1, 5, 2027), "₹499", received = dec20)
        bill("Your Airtel bill of Rs 499 is due on 05/01", "Pay Airtel bill", day(1, 5, 2027), "₹499", received = dec20)
        bill("Your Airtel bill of Rs 499 is due on 28 Dec", "Pay Airtel bill", day(12, 28), "₹499", received = dec20)
        // A recent past date stays this year (a bill that just fell due).
        bill("Your Airtel bill of Rs 499 was due on 01 Oct", "Pay Airtel bill", day(10, 1), "₹499")
        bill("Jio: your plan expires tomorrow", "Recharge Jio", day(1, 1, 2027), received = at(2026, 12, 31, 20))
    }

    @Test
    fun `today and tomorrow around midnight`() {
        bill("Airtel: Your pack expires today", "Recharge Airtel", day(10, 8), received = at(2026, 10, 8, 0, 5))
        bill("Airtel: Your pack expires tomorrow", "Recharge Airtel", day(10, 8), received = at(2026, 10, 7, 23, 55))
        bill("Airtel: Your pack expires today", "Recharge Airtel", day(10, 7), received = at(2026, 10, 7, 23, 59))
        // receivedAt is UTC; 19:00 UTC on the 7th is already the 8th in Kolkata.
        bill("Airtel: Your pack expires today", "Recharge Airtel", day(10, 8), received = Instant.parse("2026-10-07T19:00:00Z"))
    }

    @Test
    fun `impossible and implausible dates`() {
        bill("Your Airtel bill of Rs 499 is due on 31-Oct", "Pay Airtel bill", day(10, 31), "₹499")
        none("Your Airtel bill of Rs 499 is due on 31-Nov")
        none("Your Airtel bill of Rs 499 is due on 31/02/2027")
        // Explicit year more than 30 days back: an old message.
        none("Your Airtel bill of Rs 499 is due on 01-08-2026")
        // Within 30 days back is kept (the inbox hides it as past).
        bill("Your Airtel bill of Rs 499 is due on 20-09-2026", "Pay Airtel bill", day(9, 20), "₹499")
        // More than 400 days ahead.
        none("Your Jio plan expires on 20-Oct-2028.")
        expect("Your passport expires on 01 Nov 2027", "Renew passport", TaskKind.EXPIRY, Category.DOCUMENTS, day(11, 1, 2027))
    }

    @Test
    fun `a date that is not anchored is not taken`() {
        // The only date is a transaction-ish or statement date, not a due date.
        none("Your Airtel bill dated 01-Oct-2026 is now available on the app.")
        none("Your Jio plan was activated on 01-Oct-2026. Enjoy unlimited calls.")
        none("Thyrocare: Your report for sample collected on 05 Oct is ready.")
    }

    // ---- Times -------------------------------------------------------------------------------------------------

    @Test
    fun `time formats`() {
        val cases = listOf(
            "at 10:30 AM" to LocalTime.of(10, 30),
            "at 10.30 am" to LocalTime.of(10, 30),
            "at 10 AM" to LocalTime.of(10, 0),
            "at 10:30 hrs" to LocalTime.of(10, 30),
            "at 18:30" to LocalTime.of(18, 30),
            "by 6 PM" to LocalTime.of(18, 0),
            "7-8 AM" to LocalTime.of(7, 0),
            "5-6 PM" to LocalTime.of(17, 0),
            "11-1 PM" to LocalTime.of(11, 0),
            "at 12 noon" to LocalTime.NOON,
            "at noon" to LocalTime.NOON,
            "at 12:15 PM" to LocalTime.of(12, 15),
            "at 12:15 AM" to LocalTime.of(0, 15),
            ", 4 p.m." to LocalTime.of(16, 0),
        )
        cases.forEach { (time, expected) ->
            expect(
                "Your appointment is confirmed for 14 Oct 2026 $time.",
                "Appointment", TaskKind.TASK, Category.PERSONAL, day(10, 14), expected,
            )
        }
        // A time written before the date.
        expect(
            "Your appointment is confirmed at 10:30 AM on 14 Oct.",
            "Appointment", TaskKind.TASK, Category.PERSONAL, day(10, 14), LocalTime.of(10, 30),
        )
        // A bill due by a time today.
        bill("Your Airtel bill of Rs 499 is due today by 6 PM", "Pay Airtel bill", day(10, 8), "₹499", time = LocalTime.of(18, 0))
    }

    @Test
    fun `a far away time is not the due time`() {
        bill(
            "Your Airtel bill of Rs 499 is due on 18-Oct. For help call 121, 24 hours, or visit a store open till 9 PM.",
            "Pay Airtel bill", day(10, 18), "₹499",
        )
    }

    // ---- Amounts -----------------------------------------------------------------------------------------------

    @Test
    fun `amount formats`() {
        val cases = listOf(
            "Rs.1,240.00" to "₹1,240",
            "Rs 1,240" to "₹1,240",
            "INR 499" to "₹499",
            "₹ 499/-" to "₹499",
            "₹499" to "₹499",
            "Rs. 12,345.50" to "₹12,345.50",
            "RS 1,00,000.00" to "₹1,00,000",
            "Rs.499.0" to "₹499",
        )
        cases.forEach { (written, shown) ->
            bill("Your Airtel bill of $written is due on 18-Oct.", "Pay Airtel bill", day(10, 18), shown)
        }
    }

    @Test
    fun `a promo price is not the amount`() {
        bill("Your Jio plan expires on 20-Oct-2026. Recharge with Rs 299 to continue.", "Recharge Jio", day(10, 20))
        bill("Your Airtel bill is due on 18-Oct. Download the app worth Rs 0.", "Pay Airtel bill", day(10, 18))
    }

    // ---- Senders -----------------------------------------------------------------------------------------------

    @Test
    fun `business sender ids`() {
        listOf("AX-AIRTEL", "VM-HDFCBK", "JD-JIOINF-S", "AD-650001", "BZ-BESCOM", "vk-icicib", "AIRTEL", "HDFCBK", "57575", "121", "1909")
            .forEach { assertEquals(it, true, isBusinessSender(it)) }
        listOf(null, "", " ", "+919876543210", "9876543210", "5551234", "+1 555 123 4567", "098765 43210", "friend@example.com", "Mom")
            .forEach { assertEquals(it.toString(), false, isBusinessSender(it)) }
    }
}
