package com.wingman.app.domain.suggest

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime

// Dates and times as Indian SMS write them, plus the "anchor" words that make a date a due date. Positions are
// indexes into the (normalized) message, so a rule can tell which date sits right after "due on".

/** A date found at [start]..[end) of the text. [explicitYear]: the text gave the year (not inferred, not relative). */
internal data class DateHit(val start: Int, val end: Int, val date: LocalDate, val explicitYear: Boolean)

private val I = setOf(RegexOption.IGNORE_CASE)

private const val MONTHS =
    "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|" +
        "nov(?:ember)?|dec(?:ember)?)(?![a-z])"

// What may not follow a 2-digit year or a day: the digits of a time ("18 Oct 10:30", "14 Oct 10 AM").
private const val NOT_TIME = """(?!\d|[:.]\d|\s*(?:am|pm|a\.m|p\.m|hrs?|hours)\b)"""

/** "18 Oct", "18th Oct", "18-Oct-26", "18 October 2026", "18th of October". */
private val DAY_MONTH = Regex("""(?<!\d)(\d{1,2})(?:st|nd|rd|th)?(?:\s*of)?[\s\-./]*$MONTHS\.?(?:[\s\-.,']{1,3}(\d{4}|\d{2})$NOT_TIME)?""", I)

/** "Oct 18", "Oct 18th", "October 18, 2026". */
private val MONTH_DAY = Regex("""(?<![a-z])$MONTHS\.?\s*(\d{1,2})(?:st|nd|rd|th)?$NOT_TIME(?:,?\s*(\d{4})(?!\d))?""", I)

/** "20/10/2026", "20-10-26", "20.10.2026": day first, the same separator twice. */
private val NUMERIC = Regex("""(?<![\d/.\-])(\d{1,2})([/\-.])(\d{1,2})\2(\d{4}|\d{2})(?!\d|[/\-.]\d)""")

/** "2026-10-20". */
private val ISO = Regex("""(?<![\d\-])(\d{4})-(\d{2})-(\d{2})(?![\d\-])""")

/** "20/10": day/month without a year (slash only; "7-8" and "10.30" are times). */
private val DAY_SLASH_MONTH = Regex("""(?<![\d/.\-])(\d{1,2})/(\d{1,2})(?![\d/])""")

private val RELATIVE_DAY = Regex("""\b(day after tomorrow|today|tonight|tomorrow|tmrw|tmr)\b""", I)

private val IN_DAYS = Regex(
    """\b(?:in|within)\s+(?:the\s+)?(?:next\s+)?(\d{1,3}|one|two|three|four|five|six|seven|ten|fifteen|thirty)\s+days?\b""",
    I,
)

private val NUMBER_WORDS = mapOf(
    "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
    "ten" to 10, "fifteen" to 15, "thirty" to 30,
)

/** An undated-year date further back than this is taken as next year's ("05 Jan" received on 20 Dec). */
private const val YEAR_ROLLOVER_DAYS = 60L

internal object DateFinder {

    /** Every date in [text], in order, without overlaps. Relative and year-less dates are resolved against [today]. */
    fun find(text: String, today: LocalDate): List<DateHit> {
        val hits = mutableListOf<DateHit>()
        DAY_MONTH.findAll(text).forEach { m ->
            val (d, mon, y) = m.destructured
            date(today, y, monthOf(mon), d.toInt())?.let { hits += DateHit(m.range.first, m.range.last + 1, it.first, it.second) }
        }
        MONTH_DAY.findAll(text).forEach { m ->
            val (mon, d, y) = m.destructured
            date(today, y, monthOf(mon), d.toInt())?.let { hits += DateHit(m.range.first, m.range.last + 1, it.first, it.second) }
        }
        NUMERIC.findAll(text).forEach { m ->
            val (d, _, mon, y) = m.destructured
            date(today, y, mon.toInt(), d.toInt())?.let { hits += DateHit(m.range.first, m.range.last + 1, it.first, it.second) }
        }
        ISO.findAll(text).forEach { m ->
            val (y, mon, d) = m.destructured
            date(today, y, mon.toInt(), d.toInt())?.let { hits += DateHit(m.range.first, m.range.last + 1, it.first, it.second) }
        }
        DAY_SLASH_MONTH.findAll(text).forEach { m ->
            val (d, mon) = m.destructured
            date(today, "", mon.toInt(), d.toInt())?.let { hits += DateHit(m.range.first, m.range.last + 1, it.first, it.second) }
        }
        RELATIVE_DAY.findAll(text).forEach { m ->
            val plus = when (m.value.lowercase()) {
                "today", "tonight" -> 0L
                "day after tomorrow" -> 2L
                else -> 1L
            }
            hits += DateHit(m.range.first, m.range.last + 1, today.plusDays(plus), explicitYear = false)
        }
        IN_DAYS.findAll(text).forEach { m ->
            val raw = m.groupValues[1].lowercase()
            val n = raw.toIntOrNull() ?: NUMBER_WORDS.getValue(raw)
            hits += DateHit(m.range.first, m.range.last + 1, today.plusDays(n.toLong()), explicitYear = false)
        }
        // Earliest first, longest first at the same start; drop anything overlapping a kept hit.
        val kept = mutableListOf<DateHit>()
        for (h in hits.sortedWith(compareBy<DateHit>({ it.start }, { -(it.end - it.start) }))) {
            if (kept.none { h.start < it.end && it.start < h.end }) kept += h
        }
        return kept
    }

    private fun monthOf(name: String): Int = when (name.lowercase().take(3)) {
        "jan" -> 1; "feb" -> 2; "mar" -> 3; "apr" -> 4; "may" -> 5; "jun" -> 6
        "jul" -> 7; "aug" -> 8; "sep" -> 9; "oct" -> 10; "nov" -> 11; else -> 12
    }

    /** The date and whether its year was written; null for an impossible date (31/02) or a silly year. */
    private fun date(today: LocalDate, year: String, month: Int, day: Int): Pair<LocalDate, Boolean>? {
        if (year.isNotEmpty()) {
            val y = if (year.length == 2) 2000 + year.toInt() else year.toInt()
            if (y !in 2000..2099) return null
            return of(y, month, day)?.let { it to true }
        }
        val thisYear = of(today.year, month, day)
        return when {
            thisYear == null -> of(today.year + 1, month, day)?.let { it to false } // 29 Feb next (leap) year
            thisYear.isBefore(today.minusDays(YEAR_ROLLOVER_DAYS)) -> of(today.year + 1, month, day)?.let { it to false }
            else -> thisYear to false
        }
    }

    private fun of(y: Int, m: Int, d: Int): LocalDate? = try {
        LocalDate.of(y, m, d)
    } catch (_: DateTimeException) {
        null
    }
}

// ---- Times -------------------------------------------------------------------------------------------------------

private const val MERIDIEM = """(am|pm|a\.m\.?|p\.m\.?)(?![a-z])"""

/** One time expression; the alternatives are tried in this order. "7-8 AM" is a range: its start counts. */
private val TIME = Regex(
    """(\d{1,2})(?:[:.](\d{2}))?\s*(?:-|to)\s*(\d{1,2})(?:[:.]\d{2})?\s*$MERIDIEM""" + // 1..4: range
        """|(\d{1,2})(?:[:.](\d{2}))?\s*$MERIDIEM""" + // 5..7: 10 AM, 10:30 am, 10.30 a.m.
        """|(\d{1,2})[:.](\d{2})\s*(?:hrs|hours|h)\b""" + // 8..9: 10:30 hrs
        """|(\d{1,2}):(\d{2})(?![\d:])""" + // 10..11: 18:30
        """|(?:12\s*)?\bnoon\b""",
    I,
)

/** What may sit between a date and its time: "18 Oct, at 10 AM", "14-10-2026 Time: 10:30 AM", "tomorrow 7-8 AM". */
private val AFTER_DATE = Regex("""^[\s,;.]{0,3}(?:(?:time|timing|slot|appointment\s+time)\s*[:\-]?\s*)?(?:(?:at|by|@|from|between|around|before)\s*)?""", I)

/** What may sit between a time and the date after it: "at 10:30 AM on 14 Oct", "10 AM tomorrow". */
private val BEFORE_DATE_TAIL = Regex("""^\s*(?:,|on|-)?\s*$""", I)

internal object TimeFinder {

    /** The time written right after [hit] (or right before it), else null. */
    fun near(text: String, hit: DateHit): LocalTime? {
        val tail = text.substring(hit.end)
        val lead = AFTER_DATE.find(tail)?.value?.length ?: 0
        TIME.find(tail, lead)?.takeIf { it.range.first == lead }?.let { m -> timeOf(m)?.let { return it } }

        val from = maxOf(0, hit.start - 30)
        val before = text.substring(from, hit.start)
        return TIME.findAll(before).lastOrNull { BEFORE_DATE_TAIL.matches(before.substring(it.range.last + 1)) }
            ?.let { timeOf(it) }
    }

    /** Where a time written right before [hit] starts ("at 10 AM on 15 Oct"), or null. Used to cut titles. */
    fun startBefore(text: String, hit: DateHit): Int? {
        val from = maxOf(0, hit.start - 30)
        val before = text.substring(from, hit.start)
        val m = TIME.findAll(before).lastOrNull { BEFORE_DATE_TAIL.matches(before.substring(it.range.last + 1)) }
        return m?.let { from + it.range.first }
    }

    private fun timeOf(m: MatchResult): LocalTime? {
        val g = m.groupValues
        return when {
            g[1].isNotEmpty() -> {
                val pm = g[4].startsWith("p", ignoreCase = true)
                val start = g[1].toInt()
                val end = g[3].toInt()
                // "11-1 PM" starts in the morning; "7-8 PM" starts in the evening.
                val startPm = pm && (start <= end || start == 12)
                clock12(start, g[2], startPm)
            }
            g[5].isNotEmpty() -> clock12(g[5].toInt(), g[6], g[7].startsWith("p", ignoreCase = true))
            g[8].isNotEmpty() -> clock24(g[8].toInt(), g[9].toInt())
            g[10].isNotEmpty() -> clock24(g[10].toInt(), g[11].toInt())
            else -> LocalTime.NOON
        }
    }

    private fun clock12(hour: Int, minutes: String, pm: Boolean): LocalTime? {
        if (hour !in 1..12) return null
        val min = if (minutes.isEmpty()) 0 else minutes.toInt()
        if (min !in 0..59) return null
        val h = when {
            pm && hour != 12 -> hour + 12
            !pm && hour == 12 -> 0
            else -> hour
        }
        return LocalTime.of(h, min)
    }

    private fun clock24(hour: Int, min: Int): LocalTime? =
        if (hour in 0..23 && min in 0..59) LocalTime.of(hour, min) else null
}

// ---- Anchors -----------------------------------------------------------------------------------------------------

/** Words that make the next date a payment date: "due on", "pay by", "last date", "will be debited on". */
internal val PAY_ANCHOR = Regex(
    """\bdues?\b|\bpay(?:able)?\b|\blast\s+date\b|\b(?:will|shall|to)\s+be\s+(?:auto[- ]?)?(?:debited|deducted|presented|collected|charged)\b|\bauto[- ]?debit\b""",
    I,
)

/** Words that make the next date an end date: "expires on", "valid till", "ends on", "renewal date", "lapse". */
internal val EXPIRY_ANCHOR = Regex(
    """\bexpir(?:es|ing|y|e|ed)\b|\bvalid(?:ity)?\b|\b(?:ends?|ending|ended)\b|\brenewal\b|\b(?:renew|recharge)\s+(?:by|before|on)\b|\blaps(?:es?|ing)\b""" +
        """|\b(?:lasts?|sufficient)\s+(?:till|until|upto|up\s+to)\b|\b(?:deactivat|disconnect|suspend)(?:ed|ion)\b""",
    I,
)

/** Words that make the next date an event's: "confirmed for", "scheduled on", "booked for", "appointment on". */
internal val EVENT_ANCHOR = Regex(
    """\bconfirmed\b|\b(?:re)?scheduled\b|\bbooked\b|\bon\b|\bfor\b|\bdate\b|\bappointment\b|\bappt\b|\bcollection\b|\bservice\b|\bvisit\b|\bcheck-?up\b|\bconsultation\b|\bvaccination\b""",
    I,
)

/**
 * What may stand between an anchor and its date: small words, masked account numbers, an amount, a time.
 * Never a full stop, so a date in the next sentence is not anchored by this one.
 */
private val FILLER = Regex(
    """(?:\s|[:,\-()]""" +
        """|\b(?:on|or|by|before|is|are|was|will|be|date|dt|dated|the|of|for|from|your|a/c|ac|acct|account|bank|as|this|""" +
        """next|to|till|until|upto|up|scheduled|renewal|payment|amount|amt|bill|dues?|emi|premium|no|at)\b""" +
        // "for your BESCOM bill is 20/10": up to three words naming what is due.
        """|\b(?:for|of)\s+(?:your\s+|the\s+)?(?:[a-z0-9&]+\s+){0,3}?(?:bill|emi|premium|policy|loan|card|connection|plan|pack|subscription)\b""" +
        """|\b(?:mon|tue|wed|thu|fri|sat|sun)[a-z]{0,6}\b\.?""" + // "due on Fri, 18 Oct"
        """|[x*]+\d{2,}|(?:\b(?:rs|inr)\.?|₹)\s*[\d,]+(?:\.\d+)?(?:/-)?|\d{1,2}(?:[:.]\d{2})?\s*(?:am|pm))*""",
    I,
)

/** "from 01 Oct to 31 Oct": the date after a range's start is its end. */
private val RANGE_TO = Regex("""^\s*(?:to|till|until|upto|-)\s*$""", I)

private const val MAX_FILLER = 60

/** A date and how far it sits from its anchor (shorter is tighter). */
internal data class Anchored(val hit: DateHit, val gap: Int)

/**
 * The date most tightly tied to one of [anchors] in [text]: the date right after an anchor with only filler words
 * between. Ties go to the earlier date. Null when no date is anchored.
 */
internal fun anchoredDate(text: String, dates: List<DateHit>, vararg anchors: Regex): Anchored? {
    var best: Anchored? = null
    for (anchor in anchors) {
        for (a in anchor.findAll(text)) {
            val end = a.range.last + 1
            for (hit in dates) {
                if (hit.start < end || hit.start - end > MAX_FILLER) continue
                if (!FILLER.matches(text.substring(end, hit.start))) continue
                val gap = hit.start - end
                val b = best
                if (b == null || gap < b.gap || (gap == b.gap && hit.start < b.hit.start)) best = Anchored(hit, gap)
            }
        }
    }
    val b = best ?: return null
    // A range start ("valid from 01 Oct to 31 Oct") stands for the range: take its end.
    val next = dates.firstOrNull { it.start >= b.hit.end }
    if (next != null && RANGE_TO.matches(text.substring(b.hit.end, next.start))) return b.copy(hit = next)
    return b
}
