package com.wingman.app.sync.gmail

import com.wingman.app.domain.suggest.Candidate
import com.wingman.app.domain.suggest.Filters
import com.wingman.app.domain.suggest.SuggestionExtractor
import java.time.ZoneId
import java.util.Locale

// Email on top of v3's SMS/notification extractor ([SuggestionExtractor]): who sent it, what to skip outright, and
// which lines of a long, footer-heavy email to hand over. Precision over recall: an unknown sender only gets the
// extractor's strongest bill patterns, and anything that looks like an OTP, a login alert, a receipt, a promotion
// or a newsletter is skipped. Plain Kotlin, unit tested.

private val I = setOf(RegexOption.IGNORE_CASE)

/** "Airtel <ebill@airtel.com>" → name Airtel, address ebill@airtel.com, domain airtel.com. */
data class Sender(val name: String?, val address: String?, val domain: String?) {
    companion object {
        private val ANGLE = Regex("""^(.*?)<\s*([^<>\s]+@[^<>\s]+)\s*>\s*$""")
        private val BARE = Regex("""^[^\s@<>]+@[^\s@<>]+$""")

        fun parse(from: String): Sender {
            val raw = from.trim()
            val (name, address) = ANGLE.find(raw)?.let { m ->
                m.groupValues[1].trim().trim('"', '\'').trim().ifEmpty { null } to m.groupValues[2]
            } ?: if (BARE.matches(raw)) null to raw else raw.ifEmpty { null } to null
            val clean = address?.trim()?.lowercase(Locale.ROOT)
            val domain = clean?.substringAfterLast('@', "")?.trimEnd('.')?.ifEmpty { null }
            return Sender(name, clean, domain)
        }
    }
}

/**
 * Known Indian billers, banks, insurers and telcos by their mail domains. A hint makes the sender trusted (like a
 * DLT sender id for an SMS) and names the brand when the email itself doesn't (a Tata Power bill that only says
 * "your bill for CA 6000…"). [brand] is spelled the way the extractor's provider lists match it.
 */
object SenderHints {
    data class Hint(val brand: String, val domains: List<String>)

    val ALL: List<Hint> = listOf(
        // Telecom, DTH, broadband
        Hint("Airtel", listOf("airtel.com", "airtel.in")),
        Hint("Jio", listOf("jio.com")),
        Hint("Vi", listOf("myvi.in", "vodafoneidea.com", "vodafone.in")),
        Hint("BSNL", listOf("bsnl.co.in", "bsnl.in")),
        Hint("Tata Play", listOf("tataplay.com", "tatasky.com")),
        Hint("ACT Fibernet", listOf("actcorp.in", "actfibernet.com")),
        Hint("Hathway", listOf("hathway.com", "hathway.net")),
        Hint("Excitel", listOf("excitel.com")),
        // Electricity, gas, water
        Hint("BESCOM", listOf("bescom.co.in", "bescom.org")),
        Hint("Tata Power", listOf("tatapower.com", "tatapower-ddl.com", "tpcentralodisha.com")),
        Hint("Adani Electricity", listOf("adanielectricity.com")),
        Hint("MSEDCL", listOf("mahadiscom.in", "mahadiscom.com")),
        Hint("BSES", listOf("bsesdelhi.com", "bsesrajdhani.com", "bsesyamuna.com")),
        Hint("TANGEDCO", listOf("tangedco.org", "tnebltd.org")),
        Hint("KSEB", listOf("kseb.in")),
        Hint("CESC", listOf("cesc.co.in")),
        Hint("Torrent Power", listOf("torrentpower.com")),
        Hint("IGL", listOf("iglonline.net", "igl.co.in")),
        Hint("Mahanagar Gas", listOf("mahanagargas.com")),
        Hint("BWSSB", listOf("bwssb.gov.in", "bwssb.org")),
        // Banks and cards
        Hint("HDFC Bank", listOf("hdfcbank.com", "hdfcbank.net", "hdfcbank.bank.in")),
        Hint("ICICI Bank", listOf("icicibank.com", "icicibank.bank.in")),
        Hint("SBI Card", listOf("sbicard.com")),
        Hint("SBI", listOf("sbi.co.in", "onlinesbi.com", "sbi.bank.in")),
        Hint("Axis Bank", listOf("axisbank.com", "axisbank.bank.in")),
        Hint("Kotak", listOf("kotak.com", "kotak.bank.in")),
        Hint("IndusInd", listOf("indusind.com")),
        Hint("Yes Bank", listOf("yesbank.in")),
        Hint("IDFC First", listOf("idfcfirstbank.com")),
        Hint("RBL", listOf("rblbank.com")),
        Hint("Amex", listOf("americanexpress.com", "aexp.com")),
        Hint("OneCard", listOf("getonecard.app", "onecard.app")),
        Hint("Bajaj Finance", listOf("bajajfinserv.in", "bajajfinance.in")),
        // Insurance
        Hint("LIC", listOf("licindia.in", "licindia.com")),
        Hint("HDFC Life", listOf("hdfclife.com", "hdfclife.in")),
        Hint("HDFC Ergo", listOf("hdfcergo.com")),
        Hint("ICICI Lombard", listOf("icicilombard.com")),
        Hint("ICICI Prudential", listOf("iciciprulife.com")),
        Hint("SBI Life", listOf("sbilife.co.in")),
        Hint("Star Health", listOf("starhealth.in")),
        Hint("Max Life", listOf("maxlifeinsurance.com", "axismaxlife.com")),
        Hint("Niva Bupa", listOf("nivabupa.com")),
        Hint("Care Health", listOf("careinsurance.com", "carehealthinsurance.com")),
        Hint("Acko", listOf("acko.com")),
        Hint("Digit", listOf("godigit.com")),
        Hint("Tata AIG", listOf("tataaig.com")),
        Hint("Policybazaar", listOf("policybazaar.com")),
        // Subscriptions and health bookings
        Hint("Netflix", listOf("netflix.com")),
        Hint("Spotify", listOf("spotify.com")),
        Hint("Practo", listOf("practo.com")),
        Hint("Apollo", listOf("apollo247.com", "apollohospitals.com")),
        Hint("Thyrocare", listOf("thyrocare.com")),
        Hint("Dr Lal PathLabs", listOf("lalpathlabs.com")),
    )

    /** The hint for [domain] or one of its parent domains ("alerts.hdfcbank.net" → HDFC Bank). */
    fun forDomain(domain: String?): Hint? {
        val d = domain?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        return ALL.firstOrNull { hint -> hint.domains.any { d == it || d.endsWith(".$it") } }
    }
}

/** Why an email was skipped before extraction (counted in the sync summary, never shown with content). */
enum class SkipReason { NOT_INBOX, CATEGORY, OTP_OR_VERIFY, SECURITY, NEWSLETTER, RECEIPT_OR_PROMO }

object EmailFilters {
    /** Gmail labels that are never scanned. The list query already leaves out Promotions and Social. */
    private val SKIP_LABELS = setOf(
        "SPAM", "TRASH", "DRAFT", "CHAT", "CATEGORY_PROMOTIONS", "CATEGORY_SOCIAL", "CATEGORY_FORUMS",
    )

    private val OTP_OR_VERIFY = Regex(
        """\botp\b|\bone[\s-]?time[\s-]?pass(?:word|code)\b|\bverification\s+code\b|\bsecurity\s+code\b|\bpass\s?code\b|""" +
            """\bverif(?:y|ying|ication)\b|\bconfirm\s+(?:your\s+)?(?:e-?mail|account|address|subscription|identity|sign-?up)\b|""" +
            """\bactivate\s+your\s+account\b|\b(?:login|sign-?in|auth(?:entication)?)\s+code\b|\bis\s+your\s+code\b""",
        I,
    )

    private val SECURITY = Regex(
        """\bsecurity\s+(?:alert|notification|warning)\b|\bnew\s+(?:sign-?in|login|device)\b|\bsign-?in\s+(?:attempt|alert)\b|""" +
            """\blogin\s+(?:alert|attempt|notification)\b|\bpassword\s+(?:reset|change[d]?)\b|\breset\s+your\s+password\b|""" +
            """\bsuspicious\b|\bunusual\s+activity\b|\baccess\s+(?:granted|request)\b""",
        I,
    )

    private val NEWSLETTER = Regex(
        """\bnewsletters?\b|\bdigest\b|\bweekly\s+(?:update|roundup|recap|edition)\b|\broundup\b|\bthis\s+week\s+(?:in|at|on)\b|""" +
            """\bedition\b|\bissue\s*#?\s*\d+\b|\bwebinar\b|\bpodcast\b|\bnew\s+on\s+the\s+blog\b""",
        I,
    )

    /**
     * Null when the email should go to extraction. [hint] is the sender's [SenderHints] match; a mailing-list
     * email from an unknown sender is taken as a newsletter (billers' own mailers are hinted).
     */
    fun skipReason(email: Email, hint: SenderHints.Hint?): SkipReason? {
        val labels = email.labels
        if (labels.any { it in SKIP_LABELS }) return SkipReason.CATEGORY
        // What the user sent (unless it's also in the inbox: a note to self).
        if ("SENT" in labels && "INBOX" !in labels) return SkipReason.NOT_INBOX
        val head = email.subject + "\n" + email.snippet
        if (OTP_OR_VERIFY.containsMatchIn(email.subject) || Filters.isOtp(head)) return SkipReason.OTP_OR_VERIFY
        if (SECURITY.containsMatchIn(email.subject)) return SkipReason.SECURITY
        if (NEWSLETTER.containsMatchIn(email.subject) || (email.isMailingList && hint == null)) return SkipReason.NEWSLETTER
        // The subject says what the email is: "Payment received", "Get 10% cashback…", "Your order has shipped".
        val subject = email.subject
        if (Filters.isPastTransaction(subject) || Filters.isPromo(subject) || Filters.isDelivery(subject)) {
            return SkipReason.RECEIPT_OR_PROMO
        }
        return null
    }
}

/** The ways bills and statements write their due date in email, beyond what SMS do. */
object DuePhrases {
    private val SEPARATORS = Regex("""\s*[|•·►▶»]\s*""")
    private val DUE_DATE_VARIANTS = Regex("""\bdue[\s-]*dt\.?(?=\s|:|$)|\bdue-date\b""", I)
    private val PAYMENT_ABBR = Regex("""\bpymt\b|\bpmt\b""", I)

    /** A line that names a due, payable, last or expiry date. Those lines are kept when an email is cut short. */
    val CUE = Regex(
        """\bdue\b|\bpayable\b|\bpay\s+(?:by|before|on)\b|\blast\s+(?:date|day)\b|\bexpir|\bvalid\s+(?:till|until|upto)\b|""" +
            """\brenew(?:al)?\b|\bappointment\b|\bscheduled\b""",
        I,
    )

    /**
     * Table and label punctuation to plain words, so the extractor's anchors see "Due Date 18 Oct 2026" in
     * "Due Date | 18 Oct 2026" or "Due Dt: 18/10/2026".
     */
    fun normalize(line: String): String = line
        .replace(SEPARATORS, " ")
        .replace(DUE_DATE_VARIANTS, "due date")
        .replace(PAYMENT_ABBR, "payment")

    fun hasCue(line: String): Boolean = CUE.containsMatchIn(line)
}

object EmailFocus {
    const val MAX_TEXT = 4_096

    /** Lines up to this many characters are kept in order; after that only [DuePhrases] lines. */
    private const val LEAD = 3_072

    /** Legal, footer and app-store lines: never part of the message. */
    private val NOISE = Regex(
        """\bunsubscribe\b|\byou\s+(?:are\s+)?receiv(?:ed|ing)\s+this\b|\b(?:system|auto(?:matically)?|computer)[\s-]?generated\b|""" +
            """\bdo\s+not\s+reply\b|\bdon't\s+reply\b|\bno-?reply\b|\bdisclaimer\b|\bprivacy\s+(?:policy|notice)\b|""" +
            """\bterms\s+(?:and|&)\s+conditions\b|©|\(c\)\s*\d{4}|\bcopyright\b|\ball\s+rights\s+reserved\b|""" +
            """\bfollow\s+us\b|\bdownload\s+(?:the|our)\b[^.]{0,30}\bapp\b|\bview\s+(?:this\s+(?:e-?mail|message)\s+)?(?:in|on)\s+(?:your\s+|a\s+)?(?:web\s+)?browser\b|""" +
            """\bmanage\s+(?:your\s+)?(?:e-?mail\s+)?(?:preferences|subscriptions?)\b|\bregistered\s+office\b|\bcin\s*[:\-]|""" +
            """\bconfidential\b|\bintended\s+(?:only\s+)?for\s+the\s+(?:use|addressee)\b|\bbeware\s+of\s+(?:fraud|phishing)\b|""" +
            """\b(?:never|do\s+not|don't)\s+(?:ask|share|disclose)\b[^.]{0,40}\b(?:otp|pin|password|cvv|card\s+details)\b|""" +
            """\bnever\s+asks?\b|\bplease\s+add\b[^.]{0,40}\baddress\s+book\b""",
        I,
    )

    /** "Last payment received Rs 999 on 15 Sep": history in a bill summary, not this bill. */
    private val HISTORY = Regex(
        """\b(?:previous|last)\s+(?:payment|bill(?:ed)?|paid|statement|month'?s?)\b|\bpayment\s+(?:history|received\s+(?:on|of))\b|""" +
            """\bthank(?:s|\s+you)\s+for\s+(?:your\s+)?(?:last|previous)\b""",
        I,
    )

    /** The lines of [body] worth reading: no footer or legal noise, no promotional lines, no payment history. */
    fun usefulLines(body: String): List<String> = body.lineSequence()
        .map { DuePhrases.normalize(it.trim()) }
        .filter { it.isNotBlank() }
        .filterNot { NOISE.containsMatchIn(it) || HISTORY.containsMatchIn(it) || Filters.isPromo(it) }
        .toList()

    /**
     * The text for the extractor: the brand when only the sender's domain names it, the subject, then the useful
     * body lines (Gmail's snippet stands in when there's no body), at most [MAX_TEXT] characters.
     */
    fun text(email: Email, hint: SenderHints.Hint?): String {
        val lines = usefulLines(email.body).ifEmpty {
            usefulLines(email.snippet)
        }
        val body = StringBuilder()
        var leadDone = false
        for (line in lines) {
            if (!leadDone && body.length + line.length + 1 <= LEAD) {
                body.append(line).append('\n')
                continue
            }
            leadDone = true
            if (DuePhrases.hasCue(line) && body.length + line.length + 1 <= MAX_TEXT) body.append(line).append('\n')
        }
        // As a word: "LIC" isn't mentioned by "Policy".
        val mentioned = hint != null &&
            Regex("""(?<![A-Za-z0-9])${Regex.escape(hint.brand)}(?![A-Za-z0-9])""", I).containsMatchIn(email.subject + " " + body)
        val prefix = if (hint != null && !mentioned) "${hint.brand}: " else ""
        val subject = DuePhrases.normalize(email.subject).trim().trimEnd('.', '!', ':')
        val head = prefix + subject
        return (if (head.isBlank()) body.toString() else "$head.\n$body").trim().take(MAX_TEXT)
    }
}

/** What sync does with one email: skip it, or the candidate (if any) and the text it came from. */
sealed interface EmailOutcome {
    data class Skipped(val reason: SkipReason) : EmailOutcome

    /** [candidate] is null when nothing in the email is a task. [card] is the text for the suggestion's snippet. */
    data class Read(val candidate: Candidate?, val card: String, val origin: String?) : EmailOutcome
}

object GmailExtraction {
    /** The suggestion key: one per Gmail message, so a rescan never adds it twice. */
    fun sourceKey(messageId: String): String = "gmail:$messageId"

    fun extract(email: Email, zone: ZoneId): EmailOutcome {
        val sender = Sender.parse(email.from)
        val hint = SenderHints.forDomain(sender.domain)
        EmailFilters.skipReason(email, hint)?.let { return EmailOutcome.Skipped(it) }
        val text = EmailFocus.text(email, hint)
        // A known biller's domain counts like a DLT sender id; anyone else only gets the strongest bill patterns.
        val candidate = SuggestionExtractor.extract(text, email.receivedAt, zone, trustedSender = hint != null)
        return EmailOutcome.Read(candidate, card(email), origin(sender, hint))
    }

    /** The suggestion card's text: the subject and Gmail's preview (the repository cuts it to 200 characters). */
    fun card(email: Email): String =
        listOf(email.subject, email.snippet).filter { it.isNotBlank() }.joinToString(" · ")

    /** "Airtel", or the sender's name, or their domain; shown as where the suggestion came from. */
    fun origin(sender: Sender, hint: SenderHints.Hint?): String? =
        hint?.brand ?: sender.name?.takeIf { it.isNotBlank() && '@' !in it } ?: sender.domain
}
