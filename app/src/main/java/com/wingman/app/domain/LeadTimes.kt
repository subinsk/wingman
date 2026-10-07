package com.wingman.app.domain

private const val MINUTES_PER_DAY = 24 * 60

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
