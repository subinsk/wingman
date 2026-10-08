package com.wingman.app.domain.suggest

private val I = setOf(RegexOption.IGNORE_CASE)

/** "Rs 499", "Rs.1,240.00", "INR 499", "₹ 499/-". Not the "rs" of "hrs". */
private val AMOUNT = Regex("""(?:(?<![a-z])(?:rs|inr)\.?|₹)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)(?:\s*/-)?""", I)

/** The words right before an amount that make it the amount to pay: "bill of", "Total Amount Due:", "EMI of". */
private val DUE_BEFORE = Regex(
    """(?:(?:(?:total|min(?:imum)?\.?|net)\s+)?(?:(?:amount|amt)\s+)?(?:due|payable|outstanding)""" +
        """|(?:total\s+)?(?:bill|premium|emi|instal+ment|dues?)(?:\s+(?:amount|amt|value))?""" +
        """|(?:amount|amt)\s+to\s+be\s+paid|(?:total\s+)?(?:amount|amt)|pay(?:able)?|total)(?:\s+(?:of|is|for))?\s*[:\-=]?\s*$""",
    I,
)

/** "Rs 499 is due", "Rs 499/- payable". */
private val DUE_AFTER = Regex("""^\s*(?:is|are|was)?\s*(?:now\s+)?(?:due|payable|outstanding)\b""", I)

/** "Rs 500.00 Cr": a credit balance, nothing to pay. */
private val CREDIT_AFTER = Regex("""^\s*(?:/-)?\s*(?:\(?cr\b\)?|credit\b)""", I)

/** The amount due as shown ([display]), and whether it says nothing is due ([nothingDue]: ₹0, or a credit "Cr"). */
internal data class DueAmount(val display: String, val nothingDue: Boolean = false)

private val MINIMUM = Regex("""\bmin""", I)
private val TOTAL = Regex("""\btotal\b|\boutstanding\b""", I)

/** Words that say "this is owed" (strict mode wants one of these, not just "amount" or "pay"). */
private val OWED = Regex("""\bdues?\b|\bpayable\b|\boutstanding\b|\bbill\b""", I)

internal object Amounts {

    /**
     * The amount the text says is due, for display ("₹1,240"), or null. A total beats a minimum ("Total due Rs 12,345,
     * Minimum due Rs 620"); an amount with no due wording ("Recharge with Rs 299") never counts. [strict] also
     * ignores plain "amount"/"pay" wording, for messages (plan expiries) where a price is usually a promo.
     */
    fun due(text: String, strict: Boolean = false): DueAmount? {
        var best: Pair<Int, DueAmount>? = null
        for (m in AMOUNT.findAll(text)) {
            val before = text.substring(maxOf(0, m.range.first - 40), m.range.first)
            val after = text.substring(m.range.last + 1, minOf(text.length, m.range.last + 26))
            val key = DUE_BEFORE.find(before)?.value
            val score = when {
                key != null && MINIMUM.containsMatchIn(key) -> 1
                key != null && TOTAL.containsMatchIn(key) -> 3
                key != null && (!strict || OWED.containsMatchIn(key)) -> 2
                DUE_AFTER.containsMatchIn(after) -> 2
                else -> 0
            }
            if (score > 0 && (best == null || score > best.first)) {
                val digits = m.groupValues[1]
                val zero = digits.none { it in '1'..'9' }
                best = score to DueAmount(display(digits), nothingDue = zero || CREDIT_AFTER.containsMatchIn(after))
            }
        }
        return best?.second
    }

    /** "₹1,240" from "1,240.00": the digits as written, without a ".00" tail. */
    fun display(digits: String): String {
        var d = digits.trimEnd(',')
        d = d.replace(Regex("""\.0{1,2}$"""), "")
        return "₹$d"
    }
}
