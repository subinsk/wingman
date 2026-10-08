package com.wingman.app.domain.suggest

private val I = setOf(RegexOption.IGNORE_CASE)

// Messages that are never a task, whatever else they say. Checked before any rule, OTPs first.

private val OTP = Regex(
    """\botp\b|\bone[\s-]?time[\s-]?pass(?:word|code)\b|\bverification\s+code\b|\bsecurity\s+code\b|\bpass\s?code\b|""" +
        """\bis\s+your\s+code\b|\blogin\s+code\b|\bauth(?:entication|orization)?\s+code\b""",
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
        """\bavl\.?\s*bal|\bavbl\.?\s*bal|\bavailable\s+(?:bal|balance|limit)\b|\ba/c\s+bal\b|\bbal\s*[:\-]|\bbal\.?\s*(?:rs|inr)""" +
        """|\bbounced?\b|\bdishono(?:u)?red\b|\breturned\s+unpaid\b""",
    I,
)

private val DELIVERY = Regex(
    """\bout\s+for\s+delivery\b|\bdelivered\b|\bshipped\b|\bdispatched\b|\byour\s+order\b|\border\s*(?:id|no\.?|#)|""" +
        """\barriving\b|\bshipment\b|\bcourier\b|\bawb\b|\bparcel\b|\btrack\s+(?:your\s+)?(?:order|package|shipment)\b""",
    I,
)

internal object Filters {
    fun isOtp(text: String): Boolean = OTP.containsMatchIn(text)

    fun isPromo(text: String): Boolean = PROMO.containsMatchIn(text)

    /** A payment that already happened (debit/credit alerts, receipts, UPI), not one that is coming. */
    fun isPastTransaction(text: String): Boolean {
        val cleaned = IGNORE_IF_PAID.replace(FUTURE_DEBIT.replace(text, " "), " ")
        return TRANSACTION.containsMatchIn(cleaned)
    }

    fun isDelivery(text: String): Boolean = DELIVERY.containsMatchIn(text)
}
