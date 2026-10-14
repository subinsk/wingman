package com.wingman.app.domain.suggest

private val I = setOf(RegexOption.IGNORE_CASE)

// Messages that are never a task, whatever else they say. Checked before any rule, OTPs first.

private val OTP = Regex(
    """\botp\b|\bone[\s-]?time[\s-]?pass(?:word|code)\b|\bverification\s+code\b|\bsecurity\s+code\b|\bpass\s?code\b|""" +
        """\bis\s+your\s+code\b|\blogin\s+code\b|\bauth(?:entication|orization)?\s+code\b""",
    I,
)

/**
 * Safety footers ("Never share your OTP with anyone", "HDFC Bank never asks for your PIN", "OTP is confidential")
 * mention OTPs without being one. Taken out before the OTP check, unless the phrase itself holds a code ("Do not
 * share OTP 4455"). A helpline number in the footer ("…, call 1860 267 6161") is not a code.
 */
private val SAFETY_FOOTER = Regex(
    """\b(?:never|do\s+not|don'?t|pls\s+do\s+not|please\s+do\s+not)\s+(?:ever\s+)?(?:share|disclose|reveal|give|tell)\b[^.!]{0,80}""" +
        """|\b(?:never|will\s+never|does\s+not|doesn'?t|do\s+not)\s+(?:asks?|calls?)\b[^.!]{0,80}""" +
        """|\b(?:your\s+)?(?:otps?|pin|password)\s+(?:is|are)\s+(?:strictly\s+)?(?:confidential|secret|private)\b[^.!]{0,80}""",
    I,
)

/** A code inside a footer: "OTP 482913", "code: 4455", "share 482913 with anyone", "482913 is your OTP". */
private val FOOTER_CODE = Regex(
    """\b(?:otp|code|pin|password|passcode)\s*(?:is\s*)?[:\-#]?\s*\d{4,8}\b|\b(?:share|disclose|reveal|give|tell)\s+\d{4,8}\b|\b\d{4,8}\s+(?:is|as)\b""",
    I,
)

private val PROMO = Regex(
    """cash\s?back|\d\s*%\s*(?:off|cash|disc|extra|instant|back|savings?)|\b(?:up\s?to|flat)\s+\d+\s*%|\bdiscounts?\b|""" +
        """\boffers?\b|\bsale\b|\bdeals?\b|\bcoupons?\b|\bvouchers?\b|\bcongrat(?:ulation)?s\b|\byou(?:'ve|\s+have)\s+won\b|""" +
        """\bwinner\b|\bjackpot\b|\bprize\b|\blucky\b|\bpre-?approved\b|\bconvert\b[^.]{0,40}\bemi\b|\bupgrade\s+now\b|""" +
        """\blimited\s+(?:period|time)\b|\bexclusive\b|\bfree\s+trial\b|\btry\s+(?:it\s+)?free\b|\bloan\s+offer\b|""" +
        """\binstant\s+loan\b|\breward\s+points?\b|\bredeem\b|\bclaim\s+(?:now|your)\b|\bhurry\b|\blast\s+chance\b|""" +
        """\b(?:shop|buy|order|apply)\s+now\b|\bsave\s+(?:up\s?to\s+)?(?:rs|inr|₹|\d)|\bt\s?&\s?c\b|\btnc\b|""" +
        """\bunsubscribe\b|\bstop\s+to\s+\d+|\beligible\s+for\s+(?:an?\s+)?(?:loan|credit|card)\b""",
    I,
)

/** Future debits ("will be debited on") look like transactions; take them out before the check. */
private val FUTURE_DEBIT = Regex("""\b(?:will|shall|would|to)\s+be\s+(?:auto[- ]?)?(?:debited|deducted|presented|collected|charged)\b""", I)

/** "Ignore if already paid" is in half of all bill reminders and says nothing about this one. */
private val IGNORE_IF_PAID = Regex(
    """\b(?:please\s+)?(?:ignore|disregard)\b[^.]{0,50}|\bif\s+(?:you\s+have\s+)?(?:already\s+)?(?:been\s+)?(?:paid|made)\b[^.]{0,50}|""" +
        """\b(?:already\s+paid|paid\s+already)\b|\bto\s+be\s+paid\b""",
    I,
)

private val TRANSACTION = Regex(
    """\b(?:debited|deducted|credited|spent|withdrawn|withdrawal|refund(?:ed)?|reversed)\b|\bsuccessful(?:ly)?\b|""" +
        """\bthank(?:s|\s+you)\s+for\s+(?:the\s+|your\s+|making\s+)?(?:payment|paying|recharg)|\bpaid\b|""" +
        """\bhas\s+been\s+(?:received|processed|charged|completed)\b|""" +
        """(?:\bpayment|\bamount|\b(?:rs|inr)\.?|₹)[^.]{0,40}\breceived\b|\breceived\s+(?:rs|inr|₹|a\s+payment|payment|money)|""" +
        """(?:\b(?:rs|inr)\.?|₹)\s*[\d,.]+\s+sent\b|\bsent\s+(?:rs|inr|₹)|""" +
        """\bbounced?\b|\bdishono(?:u)?red\b|\breturned\s+unpaid\b""",
    I,
)

/**
 * A balance or limit line: the tail of a debit/credit alert, but card statements quote the available limit too, so
 * it only counts when nothing is said to be due.
 */
private val BALANCE = Regex(
    """\bavl\.?\s*(?:bal|lmt|limit)|\bavbl\.?\s*bal|\bavailable\s+(?:credit\s+)?(?:bal|balance|limit)\b|\ba/c\s+bal\b|""" +
        """\bbal\s*[:\-]|\bbal\.?\s*(?:rs|inr)""",
    I,
)
private val DUE_WORDING = Regex("""\bdue\b|\bpayable\b|\bpay\s+(?:by|before)\b|\bexpir|\bvalid(?:ity)?\b""", I)

/**
 * Conditions and warnings about what might happen ("maintain balance to avoid bounce charges", "if payment is not
 * received by 18 Oct", "in case of cheque bounce", "failing which the EMI may bounce"): taken out before the check,
 * since they describe no payment that happened.
 */
private val CONDITIONAL = Regex(
    """\b(?:to\s+)?avoid\b[^.!]{0,60}""" +
        """|\b(?:if|in\s+case|unless)\b[^.!]{0,60}?\b(?:not|bounces?|dishono(?:u)?r(?:ed|s)?|returned)\b[^.!]{0,60}""" +
        """|\bin\s+case\s+of\b[^.!]{0,60}|\b(?:failing\s+which|otherwise|else)\b[^.!]{0,60}""",
    I,
)

private val DELIVERY = Regex(
    """\bout\s+for\s+delivery\b|\bdelivered\b|\bshipped\b|\bdispatched\b|\byour\s+order\b|\border\s*(?:id|no\.?|#)|""" +
        """\barriving\b|\bshipment\b|\bcourier\b|\bawb\b|\bparcel\b|\btrack\s+(?:your\s+)?(?:order|package|shipment)\b""",
    I,
)

internal object Filters {
    /** An OTP or other login code, safety footers aside. */
    fun isOtp(text: String): Boolean {
        val cleaned = SAFETY_FOOTER.replace(text) { if (FOOTER_CODE.containsMatchIn(it.value)) it.value else " " }
        return OTP.containsMatchIn(cleaned)
    }

    fun isPromo(text: String): Boolean = PROMO.containsMatchIn(text)

    /** A payment that already happened (debit/credit alerts, receipts, UPI), not one that is coming. */
    fun isPastTransaction(text: String): Boolean {
        var cleaned = FUTURE_DEBIT.replace(text, " ")
        cleaned = IGNORE_IF_PAID.replace(cleaned, " ")
        cleaned = CONDITIONAL.replace(cleaned, " ")
        if (TRANSACTION.containsMatchIn(cleaned)) return true
        return BALANCE.containsMatchIn(cleaned) && !DUE_WORDING.containsMatchIn(cleaned)
    }

    fun isDelivery(text: String): Boolean = DELIVERY.containsMatchIn(text)
}
