package com.wingman.app.sync.gmail

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.suggest.Candidate
import com.wingman.app.domain.suggest.SuggestionExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class GmailExtractionTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    /** Thu 8 Oct 2026, 10:00 IST. */
    private val received = ZonedDateTime.of(2026, 10, 8, 10, 0, 0, 0, kolkata).toInstant()

    private fun email(
        from: String,
        subject: String,
        body: String,
        labels: Set<String> = setOf("INBOX", "CATEGORY_UPDATES"),
        mailingList: Boolean = false,
        snippet: String = "",
        at: Instant = received,
    ) = Email("18f3a1b2c3d4e5f6", subject, from, at, snippet, body.trimIndent(), labels, mailingList)

    private fun read(e: Email): EmailOutcome.Read {
        val outcome = GmailExtraction.extract(e, kolkata)
        assertTrue("expected the email to be read, got $outcome", outcome is EmailOutcome.Read)
        return outcome as EmailOutcome.Read
    }

    private fun found(e: Email): Candidate {
        val c = read(e).candidate
        assertNotNull("expected a candidate for: ${e.subject}", c)
        return c!!
    }

    private fun skipped(e: Email): SkipReason {
        val outcome = GmailExtraction.extract(e, kolkata)
        assertTrue("expected a skip, got $outcome", outcome is EmailOutcome.Skipped)
        return (outcome as EmailOutcome.Skipped).reason
    }

    private fun millis(date: LocalDate, time: LocalTime = LocalTime.of(9, 0)) =
        ZonedDateTime.of(date, time, kolkata).toInstant().toEpochMilli()

    private fun assertCandidate(
        c: Candidate,
        title: String,
        date: LocalDate,
        amount: String? = null,
        kind: TaskKind = TaskKind.BILL,
        category: Category = Category.BILLS,
        time: LocalTime? = null,
    ) {
        assertEquals(title, c.title)
        assertEquals(kind, c.kind)
        assertEquals(category, c.category)
        assertEquals(amount, c.amount)
        assertEquals("due of ${c.title}: ${c.dueAt?.let { Instant.ofEpochMilli(it).atZone(kolkata) }}", millis(date, time ?: LocalTime.of(9, 0)), c.dueAt)
        assertEquals(time == null, c.allDay)
    }

    // ---- Bills that should become suggestions -------------------------------------------------------------------

    private val airtelBill = email(
        from = "Airtel <ebill@airtel.com>",
        subject = "Your Airtel Postpaid bill for October 2026",
        mailingList = true,
        body = """
            View this email in your browser
            Dear Customer,
            Your Airtel Postpaid bill for mobile number 98XXXXXX10 is ready.
            Bill Amount: Rs. 1,180.00
            Due Date: 18-Oct-2026
            Last payment received: Rs. 999 on 15 Sep 2026. Thank you!
            Pay now on the Airtel Thanks app and get 5% cashback.
            Never share your OTP or PIN with anyone.
            To unsubscribe, click here.
            © 2026 Bharti Airtel Ltd. All rights reserved.
        """,
    )

    @Test
    fun airtelPostpaidBillDespiteFooterPromoAndHistory() {
        assertCandidate(found(airtelBill), "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹1,180")
        assertEquals("Airtel", read(airtelBill).origin)
    }

    @Test
    fun theRawEmailWouldBeRejectedWhichIsWhyFocusExists() {
        // The cashback footer, the OTP warning and the "payment received" history line each sink the whole text.
        val raw = airtelBill.subject + ". " + airtelBill.body
        assertNull(SuggestionExtractor.extract(raw, received, kolkata, trustedSender = true))
    }

    @Test
    fun bescomHtmlTableBill() {
        val e = EmailParser.parse(GmailJson.message(javaClass.getResource("/gmail/message_html_only.json")!!.readText()))
        val c = found(e)
        assertEquals("Pay electricity bill", c.title)
        assertEquals(millis(LocalDate.of(2026, 10, 20)), c.dueAt)
        assertEquals("BESCOM", read(e).origin)
    }

    @Test
    fun airtelFixtureMessageEndToEnd() {
        val e = EmailParser.parse(GmailJson.message(javaClass.getResource("/gmail/message_airtel.json")!!.readText()))
        assertCandidate(found(e), "Pay Airtel bill", LocalDate.of(2026, 10, 18), "₹1,180")
    }

    @Test
    fun hdfcCreditCardStatement() {
        val e = email(
            from = "HDFC Bank InstaAlerts <emailstatements.cards@hdfcbank.net>",
            subject = "Your HDFC Bank Credit Card Statement for October 2026",
            at = ZonedDateTime.of(2026, 10, 13, 9, 0, 0, 0, kolkata).toInstant(),
            body = """
                Dear Cardmember,
                Your HDFC Bank Credit Card statement for the period 13 Sep 2026 to 12 Oct 2026 is ready.
                Total Amount Due: Rs. 12,345.00
                Minimum Amount Due: Rs. 620.00
                Payment Due Date: 05 Nov 2026
                Earn 5X reward points on dining this festive season!
                Please do not reply to this email.
            """,
        )
        assertCandidate(found(e), "Pay HDFC credit card bill", LocalDate.of(2026, 11, 5), "₹12,345")
    }

    @Test
    fun licPremiumNamedOnlyBySenderDomain() {
        val e = email(
            from = "LIC of India <noreply@licindia.in>",
            subject = "Premium Due Intimation - Policy No. 123456789",
            body = """
                Dear Policyholder,
                The premium of Rs 12,000 for your policy no. 123456789 is due on 28/10/2026.
                Please pay before the due date to keep your policy in force.
            """,
        )
        assertCandidate(found(e), "Pay LIC premium", LocalDate.of(2026, 10, 28), "₹12,000")
    }

    @Test
    fun jioPrepaidPlanExpiry() {
        val e = email(
            from = "Jio <noreply@jio.com>",
            subject = "Your Jio plan is expiring soon",
            body = """
                Dear Jio User,
                Your current plan on Jio number 98XXXXXX21 expires on 20-Oct-2026.
                Recharge now to continue enjoying uninterrupted services.
            """,
        )
        assertCandidate(found(e), "Recharge Jio", LocalDate.of(2026, 10, 20))
    }

    @Test
    fun policybazaarCarInsuranceRenewal() {
        val e = email(
            from = "Policybazaar <renewals@policybazaar.com>",
            subject = "Your car insurance policy is expiring",
            body = """
                Hi,
                Your HDFC Ergo car insurance policy for KA01AB1234 expires on 12 Nov 2026.
                Renew before it lapses to keep your No Claim Bonus.
            """,
        )
        assertCandidate(found(e), "Renew car insurance", LocalDate.of(2026, 11, 12))
    }

    @Test
    fun senderDomainHintNamesTheBiller() {
        val body = "Dear Customer, your bill of Rs 2,310 for CA No. 60001234567 is due on 25 Oct 2026."
        val hinted = email("noreply@tatapower.com", "Bill generated for CA No. 60001234567", body)
        assertCandidate(found(hinted), "Pay electricity bill", LocalDate.of(2026, 10, 25), "₹2,310")
        assertEquals("Tata Power", read(hinted).origin)
        // The same email from an unknown domain is still a bill (an amount and a due date), just unnamed.
        val unknown = email("noreply@power-billing.example", "Bill generated for CA No. 60001234567", body)
        assertEquals("Pay bill", found(unknown).title)
        assertEquals("power-billing.example", read(unknown).origin)
    }

    @Test
    fun unknownIspWithAmountAndDate() {
        val e = email("Speednet Billing <billing@speednet.in>", "Invoice for October", "Your broadband bill of Rs 799 is due on 15 Oct 2026.")
        assertCandidate(found(e), "Pay broadband bill", LocalDate.of(2026, 10, 15), "₹799")
        assertEquals("Speednet Billing", read(e).origin)
    }

    @Test
    fun practoAppointment() {
        val e = email(
            from = "Practo <noreply@practo.com>",
            subject = "Appointment confirmed with Dr. Ananya Rao",
            body = "Your appointment with Dr. Ananya Rao at Sunshine Clinic is confirmed for 14 Oct 2026 at 10:30 AM.",
        )
        assertCandidate(
            found(e), "Appointment with Dr. Ananya Rao", LocalDate.of(2026, 10, 14),
            kind = TaskKind.TASK, category = Category.HEALTH, time = LocalTime.of(10, 30),
        )
    }

    @Test
    fun tableSeparatorsAndAbbreviatedDueDate() {
        val e = email("Hathway <billing@hathway.com>", "Your Hathway bill", "Amount Due | Rs 650\nDue Dt: 22/10/2026")
        assertCandidate(found(e), "Pay broadband bill", LocalDate.of(2026, 10, 22), "₹650")
    }

    @Test
    fun snippetIsUsedWhenThereIsNoBody() {
        val e = email(
            "BSNL <noreply@bsnl.co.in>", "BSNL landline bill", body = "",
            snippet = "Your BSNL bill of Rs 499 is due on 21-10-2026. Pay online at portal.",
        )
        assertCandidate(found(e), "Pay BSNL bill", LocalDate.of(2026, 10, 21), "₹499")
    }

    @Test
    fun theDueLineIsKeptWhenTheEmailIsLong() {
        val filler = (1..80).joinToString("\n") { "Line $it of the account summary with nothing to do with paying anything." }
        val e = email("Airtel <ebill@airtel.com>", "Your Airtel bill", "$filler\nYour bill of Rs 799 is due on 19 Oct 2026.")
        val text = EmailFocus.text(e, SenderHints.forDomain("airtel.com"))
        assertTrue(text.length <= EmailFocus.MAX_TEXT)
        assertTrue("due line kept", text.endsWith("Your bill of Rs 799 is due on 19 Oct 2026."))
        assertCandidate(found(e), "Pay Airtel bill", LocalDate.of(2026, 10, 19), "₹799")
    }

    // ---- Emails that must not ------------------------------------------------------------------------------------

    @Test
    fun otpMail() {
        val e = email(
            "HDFC Bank <alerts@hdfcbank.net>", "OTP for transaction on HDFC Bank Credit Card",
            "123456 is the OTP for your transaction of Rs 2,000 at Amazon. Valid for 10 minutes.",
        )
        assertEquals(SkipReason.OTP_OR_VERIFY, skipped(e))
    }

    @Test
    fun otpInSnippetOnly() {
        val e = email("Paytm <no-reply@paytm.com>", "Your login", "", snippet = "Use 482913 as your one time password to sign in.")
        assertEquals(SkipReason.OTP_OR_VERIFY, skipped(e))
    }

    @Test
    fun verifyEmailMail() {
        val e = email("Zomato <no-reply@zomato.com>", "Verify your email address", "Please confirm by 12 Oct 2026, the link is due to expire.")
        assertEquals(SkipReason.OTP_OR_VERIFY, skipped(e))
    }

    @Test
    fun securityAlert() {
        val e = email("Google <no-reply@accounts.google.com>", "Security alert", "A new sign-in on Pixel 9. Review by 10 Oct 2026.")
        assertEquals(SkipReason.SECURITY, skipped(e))
    }

    @Test
    fun paymentReceipt() {
        val e = email(
            "Airtel <ebill@airtel.com>", "Payment received for your Airtel bill",
            "We have received your payment of Rs 1,180 against your bill due on 18-Oct-2026. Thank you!",
        )
        assertEquals(SkipReason.RECEIPT_OR_PROMO, skipped(e))
    }

    @Test
    fun receiptWithNeutralSubjectIsReadButYieldsNothing() {
        val e = email(
            "Airtel <ebill@airtel.com>", "Airtel: account update",
            "Thank you for your payment of Rs 1,180 for your Airtel bill. Your next bill is due on 18 Nov 2026.",
        )
        assertNull(read(e).candidate)
    }

    @Test
    fun promotionalBillPaymentOffer() {
        val e = email(
            "Amazon Pay <no-reply@amazonpay.in>", "Get 10% cashback on your electricity bill payment",
            "Pay your electricity bill due by 20 Oct 2026 and get 10% cashback.",
        )
        assertEquals(SkipReason.RECEIPT_OR_PROMO, skipped(e))
    }

    @Test
    fun cardSpendAlert() {
        val e = email(
            "HDFC Bank InstaAlerts <alerts@hdfcbank.net>", "You've spent Rs 2,000 on your HDFC Bank Credit Card",
            "Rs 2,000 spent on HDFC Bank Credit Card ending 1234 at AMAZON on 07-10-2026. Avl limit: Rs 1,20,000",
        )
        assertEquals(SkipReason.RECEIPT_OR_PROMO, skipped(e))
    }

    @Test
    fun orderShipped() {
        val e = email("Flipkart <no-reply@flipkart.com>", "Your order has been shipped", "Arriving by 12 Oct 2026. Pay Rs 499 on delivery.")
        assertEquals(SkipReason.RECEIPT_OR_PROMO, skipped(e))
    }

    @Test
    fun newsletterBySubject() {
        val e = email(
            "Moneycontrol <newsletter@moneycontrol.com>", "Your weekly market digest",
            "Advance tax instalment of Rs 25,000 is due on 15 Dec 2026.", mailingList = true,
        )
        assertEquals(SkipReason.NEWSLETTER, skipped(e))
    }

    @Test
    fun mailingListFromUnknownSender() {
        val e = email(
            "Finance Tips <hello@financetips.example>", "Don't miss this",
            "Your credit card bill of Rs 5,000 is due on 15 Oct 2026.", mailingList = true,
        )
        assertEquals(SkipReason.NEWSLETTER, skipped(e))
    }

    @Test
    fun personalEmailAboutRentIsNotTaken() {
        val e = email("Rahul <rahul.k@gmail.com>", "rent", "Hey, the rent is due on 5th Nov, can you transfer by then?")
        assertNull(read(e).candidate)
    }

    @Test
    fun personalEmailMentioningABillWithoutAmountIsNotTaken() {
        val e = email("Priya <priya@gmail.com>", "Re: weekend", "Also the electricity bill is due on 20 Oct, remind me")
        assertNull(read(e).candidate)
    }

    @Test
    fun labelsSkipSentPromotionsAndSpam() {
        val body = "Your Airtel bill of Rs 499 is due on 18-Oct-2026."
        assertEquals(SkipReason.NOT_INBOX, skipped(email("me@gmail.com", "Fwd: bill", body, labels = setOf("SENT"))))
        assertEquals(SkipReason.CATEGORY, skipped(email("Airtel <ebill@airtel.com>", "Bill", body, labels = setOf("INBOX", "CATEGORY_PROMOTIONS"))))
        assertEquals(SkipReason.CATEGORY, skipped(email("Airtel <ebill@airtel.com>", "Bill", body, labels = setOf("SPAM"))))
        // A note to self is in the inbox too, so it's read (as an untrusted sender).
        assertNotNull(read(email("me@gmail.com", "Note", body, labels = setOf("SENT", "INBOX"))).candidate)
    }

    // ---- Helpers ------------------------------------------------------------------------------------------------

    @Test
    fun senderParsing() {
        assertEquals(Sender("Airtel", "ebill@airtel.com", "airtel.com"), Sender.parse("Airtel <ebill@airtel.com>"))
        assertEquals(Sender("HDFC Bank", "alerts@hdfcbank.net", "hdfcbank.net"), Sender.parse("\"HDFC Bank\" <Alerts@HDFCBank.net>"))
        assertEquals(Sender(null, "noreply@tatapower.com", "tatapower.com"), Sender.parse("noreply@tatapower.com"))
        assertEquals(Sender(null, "x@y.in", "y.in"), Sender.parse("<x@y.in>"))
        assertEquals(Sender("Undisclosed", null, null), Sender.parse("Undisclosed"))
        assertEquals(Sender(null, null, null), Sender.parse(""))
    }

    @Test
    fun senderHintsMatchDomainsAndSubdomainsOnly() {
        assertEquals("HDFC Bank", SenderHints.forDomain("hdfcbank.net")?.brand)
        assertEquals("HDFC Bank", SenderHints.forDomain("emailstatements.hdfcbank.net")?.brand)
        assertEquals("SBI Card", SenderHints.forDomain("sbicard.com")?.brand)
        assertEquals("BESCOM", SenderHints.forDomain("BESCOM.co.in")?.brand)
        assertNull(SenderHints.forDomain("nothdfcbank.net"))
        assertNull(SenderHints.forDomain("hdfcbank.net.phish.example"))
        assertNull(SenderHints.forDomain("gmail.com"))
        assertNull(SenderHints.forDomain(null))
    }

    @Test
    fun duePhrases() {
        assertEquals("Amount Due Rs 650", DuePhrases.normalize("Amount Due | Rs 650"))
        assertEquals("due date: 22/10/2026", DuePhrases.normalize("Due Dt: 22/10/2026"))
        assertEquals("Last payment date", DuePhrases.normalize("Last Pymt date"))
        assertTrue(DuePhrases.hasCue("Pay by 18 Oct"))
        assertTrue(DuePhrases.hasCue("Policy expiring on 2 Nov"))
        assertTrue(!DuePhrases.hasCue("Hello there"))
    }

    @Test
    fun sourceKeyAndCard() {
        assertEquals("gmail:18f3a1b2c3d4e5f6", GmailExtraction.sourceKey("18f3a1b2c3d4e5f6"))
        assertEquals("Subject · preview", GmailExtraction.card(email("a@b.c", "Subject", "", snippet = "preview")))
        assertEquals("Subject", GmailExtraction.card(email("a@b.c", "Subject", "")))
    }
}
