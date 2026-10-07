package com.wingman.app.ai.pipeline

import com.wingman.app.domain.Recurrence
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.util.Locale

/**
 * Deterministic resolution of the date, time and repeat phrases code can resolve, in English, Hinglish
 * and common typos. A faithful port of `prepass.hints()` / `hint_values()` (frozen v2): same regexes,
 * same branch order, same labels, so [hints] returns the exact string the Python does.
 *
 * Deviations (documented in NOTES.md): where the Python would crash on an impossible value ("the 0th",
 * "15/13/2027", a huge "in N days"), that phrase is skipped instead; and [values] drops a time with
 * minutes over 59 and a repeat rule `Recurrence.parse` rejects, so code never fills an invalid value.
 * Regexes are ASCII (`\d`, `\b`) where Python's are Unicode; the inputs are Latin-script.
 */
object Hints {
    /** What [hints] resolved: future dates (no "kal (past)"), at most one time and one repeat rule. */
    data class Values(val dates: List<LocalDate>, val time: LocalTime?, val recurrence: String?)

    private val DAYS = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
    private val DAY_PATTERNS: List<Pair<String, Regex>> = listOf(
        "MON" to Regex("""\bmon(day)?\b"""),
        "TUE" to Regex("""\btue(s|sday)?\b"""),
        "WED" to Regex("""\bwed(nesday|nesdy)?\b"""),
        "THU" to Regex("""\b(thu(r|rs|rsday|sday)?|thrusday|thursday)\b"""),
        "FRI" to Regex("""\bfri(day)?\b"""),
        "SAT" to Regex("""\bsat(urday|rday|urdy)?\b"""),
        "SUN" to Regex("""\bsun(day)?\b"""),
    )
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MON_RE = """(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*"""
    private val PAST = Regex("""\b(diya|kiya|ho gaya|ho gya|bhar diya|tha|thi|paid|did)\b""")
    private val PARTS = listOf(
        Regex("""\b(subah|morning)\b""") to 9,
        Regex("""\b(dopahar|afternoon)\b""") to 14,
        Regex("""\b(shaam|sham|evening)\b""") to 18,
        Regex("""\b(raat|night|tonight)\b""") to 21,
    )

    private val REPEATING = Regex("""\b(every|har|roz|daily|each)\b""")
    private val DAILY = Regex("""\b(every ?day|daily|roz|har din|rozana)\b""")
    private val MONTHLY_LAST = Regex("""last day of (every|each|the) month|har mahine (ka|ki) (last|aakhri)""")
    private val YEARLY_DAY_MONTH = Regex("""every year on (?:the )?(\d{1,2})(?:st|nd|rd|th)? $MON_RE""")
    private val YEARLY_MONTH_DAY = Regex("""every year on $MON_RE (\d{1,2})""")
    private val MONTHLY = listOf(
        Regex("""(\d{1,2})(?:st|nd|rd|th)? (?:of )?(?:every|each) month"""),
        Regex("""every month on (?:the )?(\d{1,2})"""),
        Regex("""har mahine (?:ki|ke|ka)? ?(\d{1,2}) ?(?:tarikh|tareekh)?"""),
    )
    private val DMY = Regex("""\b(\d{1,2})/(\d{1,2})/(\d{4})\b""")
    private val DAY_MONTH = Regex("""\b(\d{1,2})(?:st|nd|rd|th)? $MON_RE(?: (\d{4}))?\b""")
    private val MONTH_DAY = Regex("""\b$MON_RE (\d{1,2})(?:st|nd|rd|th)?(?: (\d{4}))?\b""")
    private val IN_DAYS = Regex("""\bin (\d+) days?\b|\b(\d+) din (?:mein|me|baad)\b""")
    private val END_OF_MONTH = Regex("""end of (the )?month|month end|mahine (ke|ka) end|last day of (the|this) month""")
    private val NTH = Regex("""\b(?:the )?(\d{1,2})(?:st|nd|rd|th)\b|\b(\d{1,2}) (?:tarikh|tareekh)\b""")
    private val NEXT_MONTH = Regex("""agle mahine|next month""")
    private val PARSO = Regex("""\b(parso|day after tomorrow)\b""")
    private val TOMORROW = Regex("""\b(tomorrow|tomorow|tmrw|kal)\b""")
    private val TODAY = Regex("""\b(today|aaj|tonight)\b""")
    private val AM_PM = Regex("""\b(\d{1,2})(?::(\d{2}))? ?(am|pm)\b""")
    private val BAJE_OR_AT = Regex("""\b(\d{1,2})(?::(\d{2}))? ?baje\b|\bat (\d{1,2})(?::(\d{2}))?\b(?! ?(?:st|nd|rd|th|days?))""")
    private val MORNING = Regex("""\b(subah|morning)\b""")
    private val AFTER_NOON = Regex("""\b(shaam|sham|evening|raat|night|dopahar|afternoon)\b""")
    private val HH_MM = Regex("""\d{2}:\d{2}""")
    private val YYYY_MM_DD = Regex("""\d{4}-\d{2}-\d{2}""")

    /** (code, matched word) for each weekday named in [t], Mon→Sun order. */
    private fun weekdaysIn(t: String): List<Pair<String, String>> =
        DAY_PATTERNS.mapNotNull { (code, re) -> re.find(t)?.let { code to it.value } }

    private fun weekdayIndex(d: LocalDate) = d.dayOfWeek.value - 1

    /** Python's `_clamp`; null where Python would raise (day 0, impossible year). */
    private fun clamp(year: Int, month: Int, day: Int): LocalDate? = try {
        val ym = YearMonth.of(year, month)
        LocalDate.of(year, month, minOf(day, ym.lengthOfMonth())).takeIf { day >= 1 && year in 1..9999 }
    } catch (_: DateTimeException) {
        null
    }

    private fun nextMonth(today: LocalDate): Pair<Int, Int> =
        if (today.monthValue == 12) today.year + 1 to 1 else today.year to today.monthValue + 1

    private fun nextDom(today: LocalDate, day: Int, nextMonth: Boolean = false): LocalDate? {
        if (nextMonth) {
            val (y, m) = nextMonth(today)
            return clamp(y, m, day)
        }
        val d = clamp(today.year, today.monthValue, day) ?: return null
        if (d < today) {
            val (y, m) = nextMonth(today)
            return clamp(y, m, day)
        }
        return d
    }

    private fun monthEnd(today: LocalDate): LocalDate = YearMonth.from(today).atEndOfMonth()

    /** First date on or after [today] matching a canonical [rule]; null for a rule it can't read. */
    fun firstOccurrence(rule: String, today: LocalDate): LocalDate? = try {
        when {
            rule == "DAILY" -> today
            rule == "MONTHLY:LAST" -> monthEnd(today)
            rule.startsWith("WEEKLY:") -> rule.substring(7).split(",").map { code ->
                val idx = DAYS.indexOf(code)
                if (idx < 0) return null
                today.plusDays(Math.floorMod(idx - weekdayIndex(today), 7).toLong())
            }.min()
            rule.startsWith("MONTHLY:") -> nextDom(today, rule.substring(8).toInt())
            rule.startsWith("YEARLY:") -> {
                val mo = rule.substring(7, 9).toInt()
                val d = rule.substring(10, 12).toInt()
                val x = clamp(today.year, mo, d) ?: return null
                if (x >= today) x else clamp(today.year + 1, mo, d)
            }
            else -> null
        }
    } catch (_: RuntimeException) { // NumberFormatException, StringIndexOutOfBounds: Python would raise too
        null
    }

    private fun MatchResult.group(i: Int): String? = groups[i]?.value

    private fun String.isPyDigits() = isNotEmpty() && all { it.isDigit() }

    /** e.g. `saturday = 2026-10-10; 6 baje = 18:00; repeats = WEEKLY:TUE,SAT`, or "" when nothing resolved. */
    fun hints(text: String, now: LocalDateTime): String {
        val t = " " + text.lowercase() + " "
        val today = now.toLocalDate()
        var out = mutableListOf<String>()
        val repeating = REPEATING.containsMatchIn(t)

        // ---- repeats
        var rep: String? = null
        val yearly = YEARLY_DAY_MONTH.find(t) ?: YEARLY_MONTH_DAY.find(t)
        val monthly = if (yearly == null) MONTHLY.firstNotNullOfOrNull { it.find(t) } else null
        if (DAILY.containsMatchIn(t)) {
            rep = "DAILY"
        } else if (MONTHLY_LAST.containsMatchIn(t)) {
            rep = "MONTHLY:LAST"
        } else if (yearly != null) {
            val g0 = yearly.group(1)!!
            val g1 = yearly.group(2)!!
            val (day, mon) = if (g0.isPyDigits()) g0.toInt() to g1 else g1.toInt() to g0
            rep = "YEARLY:%02d-%02d".format(Locale.ROOT, MONTHS.indexOf(mon.take(3)) + 1, day)
        } else if (monthly != null) {
            rep = "MONTHLY:${monthly.group(1)!!.toInt()}"
        } else if (repeating && weekdaysIn(t).isNotEmpty()) {
            rep = "WEEKLY:" + weekdaysIn(t).joinToString(",") { it.first }
        }

        // ---- dates
        fun add(label: String, d: LocalDate?) {
            if (d != null) out.add("$label = $d")
        }

        val dmy = DMY.find(t)
        val dayMonth = if (dmy == null) DAY_MONTH.find(t) ?: MONTH_DAY.find(t) else null
        val inDays = if (dmy == null && dayMonth == null) IN_DAYS.find(t) else null
        if (dmy != null) {
            add(dmy.value, safeDate(dmy.group(3)!!.toInt(), dmy.group(2)!!.toInt(), dmy.group(1)!!.toInt()))
        } else if (dayMonth != null) {
            val g0 = dayMonth.group(1)!!
            val g1 = dayMonth.group(2)!!
            val (day, mon) = if (g0.isPyDigits()) g0.toInt() to g1 else g1.toInt() to g0
            val mi = MONTHS.indexOf(mon.take(3)) + 1
            val yearText = dayMonth.group(3)
            val year = yearText?.toInt() ?: today.year
            var d = clamp(year, mi, day)
            if (yearText == null && d != null && d < today) d = clamp(year + 1, mi, day)
            if (rep == null || rep.startsWith("YEARLY")) add(dayMonth.value.trim(), d)
        } else if (inDays != null) {
            val n = (inDays.group(1) ?: inDays.group(2))!!.toLongOrNull()
            add(inDays.value.trim(), n?.let { safePlusDays(today, it) })
        } else if (END_OF_MONTH.containsMatchIn(t) && rep != "MONTHLY:LAST") {
            add("end of month", monthEnd(today))
        } else {
            NTH.find(t)?.let { m ->
                if (!(rep != null && rep.startsWith("MONTHLY"))) {
                    add(m.value.trim(), nextDom(today, (m.group(1) ?: m.group(2))!!.toInt(), NEXT_MONTH.containsMatchIn(t)))
                }
            }
        }
        if (PARSO.containsMatchIn(t)) {
            add("parso", today.plusDays(2))
        } else if (TOMORROW.containsMatchIn(t)) {
            if ("kal" in t && PAST.containsMatchIn(t)) add("kal (past)", today.minusDays(1)) else add("tomorrow/kal", today.plusDays(1))
        }
        if (TODAY.containsMatchIn(t)) add("today", today)
        if (rep == null) {
            for ((code, word) in weekdaysIn(t)) {
                val ahead = Math.floorMod(DAYS.indexOf(code) - weekdayIndex(today), 7).let { if (it == 0) 7 else it }
                add(word, today.plusDays(ahead.toLong()))
            }
        } else if (out.isEmpty() || rep.startsWith("WEEKLY") || rep.startsWith("DAILY") || rep.startsWith("MONTHLY")) {
            if (rep.startsWith("WEEKLY") || rep.startsWith("DAILY")) {
                out = out.filterNot { it.startsWith("tomorrow") || it.startsWith("today") }.toMutableList()
            }
            add("first due", firstOccurrence(rep, today))
        }

        // ---- times
        var tm: Triple<String, Int, Int>? = null
        val amPm = AM_PM.find(t)
        val bajeOrAt = if (amPm == null) BAJE_OR_AT.find(t) else null
        if (amPm != null) {
            val h = amPm.group(1)!!.toInt() % 12 + if (amPm.group(3) == "pm") 12 else 0
            tm = Triple(amPm.value.trim(), h, amPm.group(2)?.toInt() ?: 0)
        } else if (bajeOrAt != null) {
            var h = (bajeOrAt.group(1) ?: bajeOrAt.group(3))!!.toInt()
            val mins = (bajeOrAt.group(2) ?: bajeOrAt.group(4))?.toInt() ?: 0
            if (MORNING.containsMatchIn(t)) {
                h %= 12
            } else if (AFTER_NOON.containsMatchIn(t) || h in 1..7) {
                h = h % 12 + 12
            }
            tm = Triple(bajeOrAt.value.trim(), h, mins)
        } else {
            for ((re, h) in PARTS) {
                val m = re.find(t) ?: continue
                tm = Triple(m.value, h, 0)
                break
            }
        }
        if (tm != null && tm.second < 24) out.add("%s = %02d:%02d".format(Locale.ROOT, tm.first, tm.second, tm.third))
        if (rep != null) out.add("repeats = $rep")
        return out.joinToString("; ")
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? = try {
        LocalDate.of(year, month, day).takeIf { year >= 1 }
    } catch (_: DateTimeException) {
        null
    }

    private fun safePlusDays(today: LocalDate, n: Long): LocalDate? = try {
        today.plusDays(n).takeIf { it.year <= 9999 }
    } catch (_: DateTimeException) {
        null
    } catch (_: ArithmeticException) {
        null
    }

    /** Port of `hint_values()`: parses the [hints] string back into values. */
    fun values(text: String, now: LocalDateTime): Values {
        val dates = mutableListOf<LocalDate>()
        var time: LocalTime? = null
        var recurrence: String? = null
        for (part in hints(text, now).split("; ").filter { it.isNotEmpty() }) {
            val cut = part.lastIndexOf(" = ")
            val label = if (cut >= 0) part.substring(0, cut) else ""
            val value = if (cut >= 0) part.substring(cut + 3) else part
            if (label == "repeats") {
                recurrence = value.takeIf(Recurrence::isValid) // deviation: Python keeps an invalid rule
            } else if (HH_MM.matches(value)) {
                time = parseHintTime(value) // deviation: Python keeps "10:75"
            } else if (YYYY_MM_DD.matches(value) && "past" !in label) {
                val d = LocalDate.parse(value)
                if (d !in dates) dates.add(d)
            }
        }
        return Values(dates, time, recurrence)
    }

    private fun parseHintTime(value: String): LocalTime? {
        val h = value.substring(0, 2).toInt()
        val m = value.substring(3, 5).toInt()
        return if (h <= 23 && m <= 59) LocalTime.of(h, m) else null
    }
}
