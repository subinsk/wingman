package com.wingman.app.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.MonthDay
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * A repeat rule. Stored as a short string (see [format]); [parse] accepts exactly the strings [format]
 * produces and rejects everything else:
 *
 * - `DAILY`
 * - `WEEKLY:MON,THU` — 1–7 distinct days, in Mon→Sun order
 * - `MONTHLY:5` — day 1–31, no leading zero; 29–31 fall back to the last day of shorter months
 * - `MONTHLY:LAST`
 * - `YEARLY:03-15` — a real month/day; `02-29` falls back to 28 Feb in non-leap years
 *
 * Date math is on local dates; callers convert with the device zone. Occurrences keep the time of day
 * of the date-time they're computed from.
 */
sealed interface Recurrence {

    /** The first date matching this rule strictly after [date]. */
    fun nextDateAfter(date: LocalDate): LocalDate

    /** The stored form, e.g. `MONTHLY:5`. */
    fun format(): String

    /** Plain words for the UI: "Every month on the 20th". */
    fun describe(): String

    data object Daily : Recurrence {
        override fun nextDateAfter(date: LocalDate): LocalDate = date.plusDays(1)
        override fun format() = "DAILY"
        override fun describe() = "Every day"
    }

    /** [days] is non-empty; iteration order is Mon→Sun whatever order it was built in. */
    data class Weekly(val days: Set<DayOfWeek>) : Recurrence {
        init {
            require(days.isNotEmpty()) { "Weekly needs at least one day" }
        }

        /** Mon→Sun. */
        val orderedDays: List<DayOfWeek> get() = days.sorted()

        override fun nextDateAfter(date: LocalDate): LocalDate =
            (1L..7L).asSequence().map { date.plusDays(it) }.first { it.dayOfWeek in days }

        override fun format() = "WEEKLY:" + orderedDays.joinToString(",") { DAY_CODES.getValue(it) }

        override fun describe(): String = when {
            days.size == 7 -> "Every day"
            days == WEEKDAYS -> "Every weekday"
            days.size == 1 -> "Every " + days.first().getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            else -> "Every " + joinWithAnd(orderedDays.map { it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) })
        }
    }

    /** Day [day] (1–31) of every month, clamped to the month's length without drifting. */
    data class Monthly(val day: Int) : Recurrence {
        init {
            require(day in 1..31) { "Monthly day must be 1–31" }
        }

        override fun nextDateAfter(date: LocalDate): LocalDate {
            val month = YearMonth.from(date)
            val sameMonth = month.atClampedDay(day)
            return if (sameMonth.isAfter(date)) sameMonth else month.plusMonths(1).atClampedDay(day)
        }

        override fun format() = "MONTHLY:$day"
        override fun describe() = "Every month on the ${ordinal(day)}"
    }

    data object MonthlyLast : Recurrence {
        override fun nextDateAfter(date: LocalDate): LocalDate {
            val month = YearMonth.from(date)
            val end = month.atEndOfMonth()
            return if (end.isAfter(date)) end else month.plusMonths(1).atEndOfMonth()
        }

        override fun format() = "MONTHLY:LAST"
        override fun describe() = "Last day of every month"
    }

    /** Every year on [monthDay]; 29 Feb becomes 28 Feb in non-leap years. */
    data class Yearly(val monthDay: MonthDay) : Recurrence {
        override fun nextDateAfter(date: LocalDate): LocalDate {
            val sameYear = inYear(date.year)
            return if (sameYear.isAfter(date)) sameYear else inYear(date.year + 1)
        }

        // MonthDay.atYear already clamps 29 Feb to 28 Feb in non-leap years.
        private fun inYear(year: Int): LocalDate = monthDay.atYear(year)

        override fun format() = "YEARLY:%02d-%02d".format(Locale.ROOT, monthDay.monthValue, monthDay.dayOfMonth)

        override fun describe() =
            "Every year on ${monthDay.dayOfMonth} ${monthDay.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"
    }

    companion object {
        private val DAY_CODES: Map<DayOfWeek, String> =
            DayOfWeek.entries.associateWith { it.name.take(3) }
        private val CODE_DAYS: Map<String, DayOfWeek> = DAY_CODES.entries.associate { (day, code) -> code to day }

        val WEEKDAYS: Set<DayOfWeek> = setOf(
            DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY,
        )

        private val MONTHLY_DAY = Regex("[1-9]|[12][0-9]|3[01]")
        private val YEARLY = Regex("(\\d{2})-(\\d{2})")

        /** The rule for [text], or null if it isn't one of the allowed forms (case and spacing matter). */
        fun parse(text: String): Recurrence? = when {
            text == "DAILY" -> Daily
            text == "MONTHLY:LAST" -> MonthlyLast
            text.startsWith("WEEKLY:") -> parseWeekly(text.removePrefix("WEEKLY:"))
            text.startsWith("MONTHLY:") -> text.removePrefix("MONTHLY:")
                .takeIf { MONTHLY_DAY.matches(it) }
                ?.let { Monthly(it.toInt()) }
            text.startsWith("YEARLY:") -> parseYearly(text.removePrefix("YEARLY:"))
            else -> null
        }

        fun isValid(text: String): Boolean = parse(text) != null

        private fun parseWeekly(list: String): Recurrence? {
            val days = list.split(",").map { CODE_DAYS[it] ?: return null }
            // Distinct and strictly Mon→Sun, so there's exactly one spelling per rule.
            if (days.zipWithNext().any { (a, b) -> a >= b }) return null
            return Weekly(days.toSet())
        }

        private fun parseYearly(value: String): Recurrence? {
            val match = YEARLY.matchEntire(value) ?: return null
            val month = match.groupValues[1].toInt()
            val day = match.groupValues[2].toInt()
            if (month !in 1..12) return null
            // Leap-year length, so 02-29 is allowed and 02-30 isn't.
            if (day !in 1..Month.of(month).maxLength()) return null
            return Yearly(MonthDay.of(month, day))
        }

        /** "1st", "2nd", "3rd", "4th", "11th", "21st"… */
        fun ordinal(n: Int): String {
            val suffix = if (n % 100 in 11..13) {
                "th"
            } else {
                when (n % 10) {
                    1 -> "st"
                    2 -> "nd"
                    3 -> "rd"
                    else -> "th"
                }
            }
            return "$n$suffix"
        }

        private fun joinWithAnd(parts: List<String>): String =
            if (parts.size <= 1) parts.joinToString() else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }
}

private fun YearMonth.atClampedDay(day: Int): LocalDate = atDay(minOf(day, lengthOfMonth()))

/** The first date on or after [date] that matches the rule. Used to suggest a due date in the form. */
fun Recurrence.firstOccurrenceOnOrAfter(date: LocalDate): LocalDate = nextDateAfter(date.minusDays(1))

/** True when [date] is one of the rule's dates. */
fun Recurrence.matches(date: LocalDate): Boolean = firstOccurrenceOnOrAfter(date) == date

/** The next occurrence strictly after [previous], on a later date, at the same local time of day. */
fun Recurrence.occurrenceAfter(previous: ZonedDateTime): ZonedDateTime =
    ZonedDateTime.of(nextDateAfter(previous.toLocalDate()), previous.toLocalTime(), previous.zone)

/**
 * Where a recurring task moves when it's marked done: the first occurrence strictly after [previousDue]
 * that is also after [completedAt]. Rent due 5 Oct and paid 7 Oct moves to 5 Nov; paid early (3 Oct) it
 * also moves to 5 Nov; paid very late, the missed occurrences are skipped rather than queued up.
 * [completedAt] is converted to [previousDue]'s zone.
 */
fun Recurrence.nextDueAfterCompletion(previousDue: ZonedDateTime, completedAt: ZonedDateTime): ZonedDateTime {
    val next = occurrenceAfter(previousDue)
    if (next.isAfter(completedAt)) return next
    // Late: jump straight to the completion date instead of stepping through every missed occurrence.
    val doneLocal = completedAt.withZoneSameInstant(previousDue.zone)
    val onDoneDay = ZonedDateTime.of(
        firstOccurrenceOnOrAfter(doneLocal.toLocalDate()),
        previousDue.toLocalTime(),
        previousDue.zone,
    )
    return if (onDoneDay.isAfter(completedAt)) onDoneDay else occurrenceAfter(onDoneDay)
}
