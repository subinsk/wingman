package com.wingman.app.domain.suggest

private val I = setOf(RegexOption.IGNORE_CASE)

/**
 * "Rs 499", "Rs.1,240.00", "INR 499", "₹ 499/-". Not the "rs" of "hrs". Group 1 or 2: a minus sign ("Total due:
 * -Rs 500", "Rs -500"); a hyphen used as a separator ("Amt Due-Rs 500", "Due :- Rs 500", "18 Oct - Rs 500") is not
 * one. Group 3: the digits.
 */
private val AMOUNT = Regex(
    """(?:(?<![a-z0-9:])(-)(?=(?:rs|inr|₹)))?(?:(?<![a-z])(?:rs|inr)\.?|₹)\s*(?:(-)(?=\d))?([0-9][0-9,]*(?:\.[0-9]{1,2})?)(?:\s*/-)?""",
    I,
)

/** The words right before an amount that make it the amount to pay: "bill of", "Total Amount Due:", "EMI of". */
private val DUE_BEFORE = Regex(
    """(?:(?:(?:total|min(?:imum)?\.?|net)\s+)?(?:(?:amount|amt)\s+)?(?:due|payable|outstanding)""" +
        """|(?:total\s+)?(?:bill|premium|emi|instal+ment|dues?)(?:\s+(?:amount|amt|value))?""" +
        """|(?:amount|amt)\s+to\s+be\s+paid|(?:total\s+)?(?:amount|amt)|pay(?:able)?|total)(?:\s+(?:of|is|for))?\s*(?::-|[:\-=])?\s*$""",
    I,
)

/** "Rs 499 is due", "Rs 499/- payable". */
private val DUE_AFTER = Regex("""^\s*(?:is|are|was)?\s*(?:now\s+)?(?:due|payable|outstanding)\b""", I)

/** "Rs 500.00 Cr", "Rs 500 (credit)": a credit balance, nothing to pay. Not "Rs 5,000 credit card bill". */
private val CREDIT_AFTER = Regex("""^\s*(?:/-)?\s*\(?\s*(?:cr\b|credit\b(?!\s*(?:card|limit)))""", I)

/** "Your account has a credit balance of Rs 200": nothing to pay. Not a card's "available credit balance". */
private val CREDIT_BALANCE = Regex("""(?<!available\s)(?<!avl\s)(?<!avbl\s)\bcredit\s+bal(?:ance)?\b""", I)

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
                val digits = m.groupValues[3]
                val zero = digits.none { it in '1'..'9' }
                val negative = m.groupValues[1].isNotEmpty() || m.groupValues[2].isNotEmpty()
                best = score to DueAmount(display(digits), nothingDue = zero || negative || CREDIT_AFTER.containsMatchIn(after))
            }
        }
        return best?.second
    }

    /** Whether [text] says the account is in credit ("credit balance of Rs 200"): with no due amount, nothing to pay. */
    fun saysCreditBalance(text: String): Boolean = CREDIT_BALANCE.containsMatchIn(text)

    /** "₹1,240" from "1,240.00": the digits as written, without a ".00" tail. */
    fun display(digits: String): String {
        var d = digits.trimEnd(',')
        d = d.replace(Regex("""\.0{1,2}$"""), "")
        return "₹$d"
    }
}
