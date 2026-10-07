package com.wingman.app.domain

private const val MINUTES_PER_HOUR = 60
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR

/**
 * Default time between the first reminder and the due time. Editable per task.
 * EXPIRY 1 day, BILL 3 days, DOCUMENTS 30 days, everything else at the due time.
 */
fun defaultLeadMinutes(kind: TaskKind, category: Category): Int = when {
    category == Category.DOCUMENTS -> 30 * MINUTES_PER_DAY
    kind == TaskKind.BILL -> 3 * MINUTES_PER_DAY
    kind == TaskKind.EXPIRY -> 1 * MINUTES_PER_DAY
    else -> 0
}

/** The "Remind me" choices in the form: at due time, 1 hour, 1/2/3 days, 1 week, 30 days before. */
val LEAD_OPTIONS: List<Int> = listOf(
    0,
    MINUTES_PER_HOUR,
    MINUTES_PER_DAY,
    2 * MINUTES_PER_DAY,
    3 * MINUTES_PER_DAY,
    7 * MINUTES_PER_DAY,
    30 * MINUTES_PER_DAY,
)

/** "At due time", "1 hour before", "3 days before", "1 week before"… Works for values outside [LEAD_OPTIONS]. */
fun describeLead(minutes: Int): String {
    if (minutes <= 0) return "At due time"
    val amount = when {
        minutes % (7 * MINUTES_PER_DAY) == 0 && minutes < 30 * MINUTES_PER_DAY ->
            plural(minutes / (7 * MINUTES_PER_DAY), "week")
        minutes % MINUTES_PER_DAY == 0 -> plural(minutes / MINUTES_PER_DAY, "day")
        minutes % MINUTES_PER_HOUR == 0 -> plural(minutes / MINUTES_PER_HOUR, "hour")
        else -> plural(minutes, "minute")
    }
    return "$amount before"
}

private fun plural(n: Int, unit: String) = if (n == 1) "1 $unit" else "$n ${unit}s"
