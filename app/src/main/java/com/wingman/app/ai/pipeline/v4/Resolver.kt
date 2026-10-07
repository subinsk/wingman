package com.wingman.app.ai.pipeline.v4

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.util.Locale

/**
 * R1: common SMS / chat spellings → canonical words, applied before every other rule. Lowercases, maps
 * whole words (runs between whitespace and `,;!?`), and pads with a space on each side.
 */
object TextNorm {
    private val SMS = mapOf(
        "tmrw" to "tomorrow", "tmr" to "tomorrow", "tmrow" to "tomorrow", "tomm" to "tomorrow", "tommorow" to "tomorrow",
        "tomorow" to "tomorrow", "tommorrow" to "tomorrow", "2moro" to "tomorrow", "tonite" to "tonight", "2nite" to "tonight",
        "mrng" to "morning", "morng" to "morning", "mornin" to "morning", "evng" to "evening", "eve" to "evening",
        "evry" to "every", "evrey" to "every", "everyday" to "every day", "nxt" to "next", "wk" to "week", "wknd" to "weekend",
        "mnth" to "month", "b4" to "before", "pls" to "please", "plz" to "please", "n" to "and", "&" to "and", "aur" to "and",
        "thru" to "through", "tues" to "tuesday", "weds" to "wednesday", "thurs" to "thursday",
    )
    private val AMP_BETWEEN_WORDS = Regex("""(?<=\w)&(?=\w)""")
    private val WORD = Regex("""[^\s,;!?]+""")

    fun norm(text: String): String {
        var t = text.lowercase().replace('’', '\'')
        t = AMP_BETWEEN_WORDS.replace(t, " and ")
        return " " + WORD.replace(t) { SMS[it.value] ?: it.value } + " "
    }
}

/**
 * R2–R7 (frozen v4 `prepass.resolve()` / `hints()`): the dates, time, repeat rule, repeat start, vague
 * month phrase and lead time code can read off a message. Same regexes and branch order as the Python;
 * [hints] returns the exact string the Python does.
 *
 * Deviations (NOTES.md): where the Python raises (day 0 in "0 jan", "after N days" whose number the Python
 * reads from the wrong regex group), the phrase is skipped or read as intended instead of crashing.
 */
object Resolver {
    data class Resolved(
        /** (label, date), future or today, distinct dates in phrase order. */
        val dates: List<Pair<String, LocalDate>> = emptyList(),
        /** (label, date), e.g. "kal" with a past-tense verb. */
        val past: List<Pair<String, LocalDate>> = emptyList(),
        val time: LocalTime? = null,
        val timeLabel: String? = null,
        val recurrence: String? = null,
        /** An explicit start for a repeat ("agle saal se", "from <date>"). */
        val start: LocalDate? = null,
        /** A month-level phrase with no day ("agle mahine"). */
        val vague: String? = null,
        val leadDays: Int? = null,
    ) {
        fun oneDate(): LocalDate? = dates.singleOrNull()?.second
    }

    private val DAYS = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MON_RE = """(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*"""

    private val DAY_PATTERNS: List<Pair<String, Regex>> = listOf(
        "MON" to Regex("""\bmon(day|days)?\b"""),
        "TUE" to Regex("""\btue(s|sday|sdays)?\b"""),
        "WED" to Regex("""\bwed(nesday|nesdays|nesdy)?\b"""),
        "THU" to Regex("""\b(thu(r|rs|rsday|rsdays|sday)?|thrusday)\b"""),
        "FRI" to Regex("""\bfri(day|days)?\b"""),
        "SAT" to Regex("""\bsat(urday|urdays|rday|urdy)?\b"""),
        "SUN" to Regex("""\bsun(day|days)?\b"""),
    )
    val REPEAT_CUE = Regex(
        """\b(every|each|har|roz|rozana|daily|weekly|monthly|yearly|annually|weekdays|weekends|""" +
            """mondays|tuesdays|wednesdays|thursdays|fridays|saturdays|sundays)\b""",
    )
    private val MORNING = Regex("""\b(subah|morning|savere)\b""")
    private val LATER = Regex("""\b(dopahar|afternoon|shaam|sham|evening|raat|night|tonight)\b""")
    private val PARTS = listOf(
        Regex("""\b(subah|morning|savere)\b""") to 9,
        Regex("""\b(dopahar|afternoon)\b""") to 14,
        Regex("""\b(shaam|sham|evening)\b""") to 18,
        Regex("""\b(raat|night|tonight)\b""") to 21,
    )
    private val PAST = Regex("""\b(diya|kiya|kar liya|ho gaya|ho gya|hogaya|bhar diya|tha|thi|paid|did|done|liya|li)\b""")
    private val NUMWORD = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "ek" to 1, "two" to 2, "do" to 2, "three" to 3, "teen" to 3, "four" to 4,
        "char" to 4, "five" to 5, "paanch" to 5, "six" to 6, "seven" to 7, "saat" to 7,
    )

    // ---- repeats
    private val WEEKDAYS_RULE = Regex("""\bevery ?weekdays?\b|\bweekdays\b|\b(mon(day)?) (to|se|through|-) (fri(day)?)\b""")
    private val WEEKENDS_RULE = Regex("""\bevery ?weekends?\b|\bweekends\b|\bhar weekend\b""")
    private val DAILY_RULE = Regex("""\bevery day\b|\bdaily\b|\broz\b|\brozana\b|\bhar din\b|\bevery (morning|evening|night)\b""")
    private val MONTHLY_LAST_RULE = Regex("""last day of (every|each|the) month|har mahine (ka|ki|ke) (last|aakhri)|every month end""")
    private val YEARLY_RULES = listOf(
        Regex("""every year on (?:the )?(\d{1,2})(?:st|nd|rd|th)? $MON_RE"""),
        Regex("""every year on $MON_RE (\d{1,2})"""),
        Regex("""(\d{1,2})(?:st|nd|rd|th)? $MON_RE,? every year"""),
        Regex("""har saal (\d{1,2}) $MON_RE"""),
    )
    private val MONTHLY_RULES = listOf(
        Regex("""(\d{1,2})(?:st|nd|rd|th)? (?:of )?(?:every|each) month"""),
        Regex("""(?:every|each) month on (?:the )?(\d{1,2})"""),
        Regex("""(\d{1,2})(?:st|nd|rd|th)? (?:\w+ )?every month"""),
        Regex("""har mahine (?:ki|ke|ka)? ?(\d{1,2})"""),
    )

    // ---- dates
    private val DMY = Regex("""\b(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\b""")
    private val DAY_MONTH = Regex("""\b(\d{1,2})(?:st|nd|rd|th)? (?:of )?$MON_RE(?: (\d{4}))?\b""")
    private val MONTH_DAY = Regex("""\b$MON_RE (\d{1,2})(?:st|nd|rd|th)?(?:,? (\d{4}))?\b""")
    private val IN_DAYS = Regex(
        """\bin (\d+|a|an|one|two|three|four|five|six|seven) (day|days|week|weeks)\b|""" +
            """\b(\d+) (din|dino) (mein|me|baad)\b|\bafter (\d+) days\b""",
    )
    private val NEXT_MONTH_DAY = Regex(
        """\b(?:the )?(\d{1,2})(?:st|nd|rd|th)? (?:of )?(?:the )?next month\b|""" +
            """\b(?:next month|agle mahine)(?: (?:ki|ke|ka|on|on the|ko))? (\d{1,2})(?:st|nd|rd|th)?\b""" +
            """(?! ?(?:baje|am|pm|:))""",
    )
    private val END_OF_NEXT_MONTH = Regex("""end of next month|agle mahine (ke|ka) end""")
    private val END_OF_MONTH = Regex("""end of (the |this )?month|month end|mahine (ke|ka) (end|aakhir)|last day of (the|this) month""")
    private val NTH = Regex("""\b(?:the |on )?(\d{1,2})(?:st|nd|rd|th)\b|\b(\d{1,2}) (?:tarikh|tareekh|ko)\b""")
    private val PARSO = Regex("""\b(parso|day after tomorrow)\b""")
    private val TOMORROW = Regex("""\b(tomorrow|kal)\b""")
    private val KAL = Regex("""\bkal\b""")
    private val TODAY = Regex("""\b(today|aaj|tonight)\b""")
    private val WEEKEND = Regex("""\b(this|next|coming|is|agle)? ?weekend\b""")
    private val VAGUE = Regex("""\b(next month|agle mahine|later this month|is mahine)\b""")
    private val NEXT_YEAR = Regex("""\b(agle saal|next year|new year)\b""")
    private val FROM = Regex("""\b(from|starting|se|shuru)\b""")
    private val LEAD = Regex(
        """\b(\d+|a|an|one|two|three|four|five|six|seven|ek|do|teen|char|paanch|saat) """ +
            """(day|days|din|week|weeks|hafta|hafte)\b (?:\w+ )?(before|pehle|in advance|advance|early|earlier|prior)\b""",
    )

    // ---- times (R4)
    private const val NOT_A_DAY = """(?! ?(?:st|nd|rd|th|days?|din|tarikh|of)\b)"""
    private val T_COLON_AMPM = Regex("""\b(\d{1,2})[:.](\d{2}) ?(am|pm)\b""")
    private val T_HMM_AMPM = Regex("""\b(\d{1,2})(\d{2}) ?(am|pm)\b""")
    private val T_H_AMPM = Regex("""\b(\d{1,2}) ?(am|pm)\b""")
    private val T_QUARTER_TO = Regex("""\bquarter to (\d{1,2})\b|\bpaune (\d{1,2})\b""")
    private val T_QUARTER_PAST = Regex("""\bquarter past (\d{1,2})\b|\bsawa (\d{1,2})\b""")
    private val T_HALF_PAST = Regex("""\bhalf past (\d{1,2})\b|\bsaa?dhe (\d{1,2})\b""")
    private val T_BAJE = Regex("""\b(\d{1,2})(?:[:.](\d{2}))? ?baje\b""")
    private val T_AT = Regex("""(?:\bat|@) ?(\d{1,2})(?:[:.](\d{2}))?\b$NOT_A_DAY""")
    private val T_PART_HOUR = Regex("""\b(?:tonight|raat|night|evening|shaam|subah|morning) (\d{1,2})(?:[:.](\d{2}))?\b$NOT_A_DAY""")
    private val T_COLON = Regex("""\b(\d{1,2}):(\d{2})\b""")
    private val T_NOON = Regex("""\b(noon|midday)\b""")
    private val T_MIDNIGHT = Regex("""\bmidnight\b""")

    private fun MatchResult.g(i: Int): String? = groups[i]?.value

    private fun weekdaysIn(t: String): List<Pair<String, String>> =
        DAY_PATTERNS.mapNotNull { (code, re) -> re.find(t)?.let { code to it.value } }

    private fun wd(d: LocalDate) = d.dayOfWeek.value - 1

    /** Python's `_clamp`; null where Python would raise. */
    internal fun clamp(year: Int, month: Int, day: Int): LocalDate? = try {
        if (day < 1 || year !in 1..9999) null else LocalDate.of(year, month, minOf(day, YearMonth.of(year, month).lengthOfMonth()))
    } catch (_: DateTimeException) {
        null
    }

    private fun addMonth(d: LocalDate, n: Int = 1): Pair<Int, Int> {
        val m = d.monthValue - 1 + n
        return d.year + Math.floorDiv(m, 12) to Math.floorMod(m, 12) + 1
    }

    private fun nextDom(today: LocalDate, day: Int, nextMonth: Boolean = false): LocalDate? {
        val (ny, nm) = addMonth(today)
        if (nextMonth) return clamp(ny, nm, day)
        val d = clamp(today.year, today.monthValue, day) ?: return null
        return if (d >= today) d else clamp(ny, nm, day)
    }

    private fun monthEnd(d: LocalDate): LocalDate = YearMonth.from(d).atEndOfMonth()

    /** First date on or after [start] matching a canonical [rule]; null for a rule it can't read. */
    fun firstOccurrence(rule: String, start: LocalDate): LocalDate? = try {
        when {
            rule == "DAILY" -> start
            rule == "MONTHLY:LAST" -> monthEnd(start)
            rule.startsWith("WEEKLY:") -> rule.substring(7).split(",").map { code ->
                val idx = DAYS.indexOf(code)
                if (idx < 0) return null
                start.plusDays(Math.floorMod(idx - wd(start), 7).toLong())
            }.min()
            rule.startsWith("MONTHLY:") -> nextDom(start, rule.substring(8).toInt())
            rule.startsWith("YEARLY:") -> {
                val mo = rule.substring(7, 9).toInt()
                val d = rule.substring(10, 12).toInt()
                val x = clamp(start.year, mo, d) ?: return null
                if (x >= start) x else clamp(start.year + 1, mo, d)
            }
            else -> null
        }
    } catch (_: RuntimeException) {
        null
    }

    /** R7: the first occurrence still ahead; if it's today and its time (09:00 when none) has passed, the next one. */
    fun firstDue(rule: String, start: LocalDate, time: LocalTime?, now: LocalDateTime): LocalDate? {
        var d = firstOccurrence(rule, start)
        if (d != null && d == now.toLocalDate() && !now.toLocalTime().isBefore(time ?: NINE)) {
            d = firstOccurrence(rule, d.plusDays(1))
        }
        return d
    }

    private val NINE: LocalTime = LocalTime.of(9, 0)

    /** R5 AM/PM: explicit am/pm wins; a morning word means AM; afternoon/evening/night means PM; else 1–7 PM, 8–11 AM, 12 noon. */
    private fun hour(h: Int, mins: Int, t: String, explicit: String? = null): Pair<Int, Int> = when {
        // floorMod: Python's % (only "quarter to 0" gives a negative hour here).
        explicit != null -> Math.floorMod(h, 12) + (if (explicit == "pm") 12 else 0) to mins
        MORNING.containsMatchIn(t) -> Math.floorMod(h, 12) to mins
        LATER.containsMatchIn(t) -> (if (h != 12) Math.floorMod(h, 12) + 12 else 12) to mins
        else -> (if (h in 1..7) h + 12 else Math.floorMod(h, 24)) to mins
    }

    private data class TimeHit(val label: String, val hour: Int, val minute: Int)

    private fun hit(label: String, hm: Pair<Int, Int>) = TimeHit(label, hm.first, hm.second)

    private fun time(t: String): TimeHit? {
        T_COLON_AMPM.find(t)?.let { return hit(it.value.trim(), hour(it.g(1)!!.toInt(), it.g(2)!!.toInt(), t, it.g(3))) }
        T_HMM_AMPM.find(t)?.let { return hit(it.value.trim(), hour(it.g(1)!!.toInt(), it.g(2)!!.toInt(), t, it.g(3))) }
        T_H_AMPM.find(t)?.let { return hit(it.value.trim(), hour(it.g(1)!!.toInt(), 0, t, it.g(2))) }
        T_QUARTER_TO.find(t)?.let {
            val h = ((it.g(1) ?: it.g(2))!!.toInt() - 1).let { x -> if (x == 0) 12 else x }
            return hit(it.value, hour(h, 45, t))
        }
        T_QUARTER_PAST.find(t)?.let { return hit(it.value, hour((it.g(1) ?: it.g(2))!!.toInt(), 15, t)) }
        T_HALF_PAST.find(t)?.let { return hit(it.value, hour((it.g(1) ?: it.g(2))!!.toInt(), 30, t)) }
        T_BAJE.find(t)?.let { return hit(it.value.trim(), hour(it.g(1)!!.toInt(), it.g(2)?.toInt() ?: 0, t)) }
        T_AT.find(t)?.let { return hit(it.value.trim(), hour(it.g(1)!!.toInt(), it.g(2)?.toInt() ?: 0, t)) }
        T_PART_HOUR.find(t)?.let { return hit(it.value.trim(), hour(it.g(1)!!.toInt(), it.g(2)?.toInt() ?: 0, t)) }
        T_COLON.find(t)?.let { return hit(it.value, hour(it.g(1)!!.toInt(), it.g(2)!!.toInt(), t)) }
        T_NOON.find(t)?.let { return TimeHit(it.value, 12, 0) }
        T_MIDNIGHT.find(t)?.let { return TimeHit(it.value, 23, 59) }
        for ((re, h) in PARTS) re.find(t)?.let { return TimeHit(it.value, h, 0) }
        return null
    }

    private fun String.isPyDigits() = isNotEmpty() && all { it.isDigit() }

    private fun safeDate(y: Int, m: Int, d: Int): LocalDate? = try {
        if (y < 1) null else LocalDate.of(y, m, d)
    } catch (_: DateTimeException) {
        null
    }

    fun resolve(text: String, now: LocalDateTime): Resolved {
        val t = TextNorm.norm(text)
        val today = now.toLocalDate()
        val dates = mutableListOf<Pair<String, LocalDate>>()
        val past = mutableListOf<Pair<String, LocalDate>>()
        fun add(label: String, d: LocalDate?) {
            if (d != null && dates.none { it.second == d }) dates += label to d
        }

        // R3 repeats
        var rec: String? = null
        val repeating = REPEAT_CUE.containsMatchIn(t)
        if (WEEKDAYS_RULE.containsMatchIn(t)) {
            rec = "WEEKLY:MON,TUE,WED,THU,FRI"
        } else if (WEEKENDS_RULE.containsMatchIn(t)) {
            rec = "WEEKLY:SAT,SUN"
        } else if (DAILY_RULE.containsMatchIn(t)) {
            rec = "DAILY"
        } else if (MONTHLY_LAST_RULE.containsMatchIn(t)) {
            rec = "MONTHLY:LAST"
        } else {
            val yearly = YEARLY_RULES.firstNotNullOfOrNull { it.find(t) }
            if (yearly != null) {
                val g0 = yearly.g(1)!!
                val g1 = yearly.g(2)!!
                val (day, mon) = if (g0.isPyDigits()) g0.toInt() to g1 else g1.toInt() to g0
                rec = "YEARLY:%02d-%02d".format(Locale.ROOT, MONTHS.indexOf(mon.take(3)) + 1, day)
            } else {
                val monthly = MONTHLY_RULES.firstNotNullOfOrNull { it.find(t) }
                if (monthly != null) {
                    val n = monthly.g(1)!!.toInt()
                    if (n in 1..31) rec = "MONTHLY:$n"
                } else if (repeating && weekdaysIn(t).isNotEmpty()) {
                    rec = "WEEKLY:" + weekdaysIn(t).joinToString(",") { it.first }
                }
            }
        }

        // R2 dates
        val dmy = DMY.find(t)
        if (dmy != null) {
            var y = dmy.g(3)?.toInt() ?: today.year
            if (y < 100) y += 2000
            val d = safeDate(y, dmy.g(2)!!.toInt(), dmy.g(1)!!.toInt())
            if (d != null) add(dmy.value, if (dmy.g(3) != null || d >= today) d else safeDate(y + 1, d.monthValue, d.dayOfMonth))
        } else {
            val m = DAY_MONTH.find(t) ?: MONTH_DAY.find(t)
            if (m != null) {
                val g0 = m.g(1)!!
                val g1 = m.g(2)!!
                val (day, mon) = if (g0.isPyDigits()) g0.toInt() to g1 else g1.toInt() to g0
                val mi = MONTHS.indexOf(mon.take(3)) + 1
                val year = m.g(3)?.toInt() ?: today.year
                var d = clamp(year, mi, day)
                if (m.g(3) == null && d != null && d < today) d = clamp(year + 1, mi, day)
                if (rec == null || rec.startsWith("YEARLY")) add(m.value.trim(), d)
            }
        }
        IN_DAYS.find(t)?.let { m ->
            // Deviation: the Python reads "after N days" from group 5 (always empty there) and crashes.
            val word = m.g(1) ?: m.g(3) ?: m.g(6)!!
            val n = NUMWORD[word]?.toLong() ?: word.toLongOrNull()
            val unit = if ((m.g(2) ?: "").startsWith("week")) 7L else 1L
            if (n != null) add(m.value.trim(), safePlus(today, n, unit))
        }
        val nextMonthDay = NEXT_MONTH_DAY.find(t)
        if (nextMonthDay != null) {
            add(nextMonthDay.value.trim(), nextDom(today, (nextMonthDay.g(1) ?: nextMonthDay.g(2))!!.toInt(), nextMonth = true))
        } else if (END_OF_NEXT_MONTH.containsMatchIn(t)) {
            val (y, mo) = addMonth(today)
            add("end of next month", clamp(y, mo, 1)?.let(::monthEnd))
        } else if (END_OF_MONTH.containsMatchIn(t) && rec != "MONTHLY:LAST") {
            add("end of month", monthEnd(today))
        } else {
            val m = NTH.find(t)
            if (m != null && !(rec != null && rec.startsWith("MONTHLY")) && dates.isEmpty()) {
                val n = (m.g(1) ?: m.g(2))!!.toInt()
                if (n in 1..31) add(m.value.trim(), nextDom(today, n))
            }
        }
        if (PARSO.containsMatchIn(t)) {
            add("parso", today.plusDays(2))
        } else if (TOMORROW.containsMatchIn(t)) {
            if (KAL.containsMatchIn(t) && PAST.containsMatchIn(t)) past += "kal (past)" to today.minusDays(1) else add("tomorrow", today.plusDays(1))
        }
        if (TODAY.containsMatchIn(t)) add("today", today)
        // R2 weekend: "this weekend" = today on Sat/Sun, else the coming Saturday; "next weekend" = first Saturday after today.
        WEEKEND.find(t)?.let { m ->
            if (rec != "WEEKLY:SAT,SUN") {
                var ahead = Math.floorMod(5 - wd(today), 7)
                val which = m.g(1)
                if ((which == null || which == "this" || which == "is") && wd(today) >= 5) {
                    ahead = 0
                } else if (ahead == 0) {
                    ahead = 7
                }
                add(m.value.trim(), today.plusDays(ahead.toLong()))
            }
        }
        if (rec == null) {
            for ((code, word) in weekdaysIn(t)) {
                val ahead = Math.floorMod(DAYS.indexOf(code) - wd(today), 7).let { if (it == 0) 7 else it }
                add(word, today.plusDays(ahead.toLong()))
            }
        }
        val vague = if (dates.isEmpty()) VAGUE.find(t)?.value else null
        var start: LocalDate? = null
        if (rec != null) {
            if (NEXT_YEAR.containsMatchIn(t)) {
                start = LocalDate.of(today.year + 1, 1, 1)
            } else if (dates.isNotEmpty() && FROM.containsMatchIn(t)) {
                start = dates[0].second
            }
        }

        // R4/R5 time
        var time: LocalTime? = null
        var timeLabel: String? = null
        time(t)?.let { tm ->
            if (tm.hour in 0..23 && tm.minute in 0..59) {
                time = LocalTime.of(tm.hour, tm.minute)
                timeLabel = tm.label
            }
        }

        // R6 lead time only with a number of days/weeks before
        var lead: Int? = null
        LEAD.find(t)?.let { m ->
            val n = NUMWORD[m.g(1)!!]?.toLong() ?: m.g(1)!!.toLongOrNull()
            val unit = if (m.g(2)!!.startsWith("week") || m.g(2)!!.startsWith("haft")) 7 else 1
            if (n != null && n <= Int.MAX_VALUE / 7) lead = (n * unit).toInt()
        }
        return Resolved(dates, past, time, timeLabel, rec, start, vague, lead)
    }

    private fun safePlus(today: LocalDate, n: Long, unit: Long): LocalDate? = try {
        today.plusDays(Math.multiplyExact(n, unit)).takeIf { it.year <= 9999 }
    } catch (_: DateTimeException) {
        null
    } catch (_: ArithmeticException) {
        null
    }

    private val HH_MM = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

    /** One line for debugging and the action log, identical to the Python's `hints()`. */
    fun hints(text: String, now: LocalDateTime): String {
        val r = resolve(text, now)
        val out = (r.dates + r.past).map { (l, d) -> "$l = $d" }.toMutableList()
        r.time?.let { out += "${r.timeLabel} = ${HH_MM.format(it)}" }
        r.recurrence?.let { rec ->
            val start = r.start ?: (if (rec.startsWith("WEEKLY") || rec.startsWith("DAILY")) r.oneDate() else null) ?: now.toLocalDate()
            out += "repeats = $rec; first due = ${firstDue(rec, start, r.time, now) ?: "None"}"
        }
        r.vague?.let { out += "vague = $it" }
        r.leadDays?.let { out += "lead = $it days" }
        return out.joinToString("; ")
    }
}
