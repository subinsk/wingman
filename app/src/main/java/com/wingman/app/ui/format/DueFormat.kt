package com.wingman.app.ui.format

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Fixed English locale so "PM" and month names stay consistent with the app's copy.
private val dayMonth = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val clockTime = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

/**
 * "Fri 10 Oct" or "Fri 10 Oct, 6:00 PM". M3 replaces this with relative labels
 * ("Overdue 2d", "Today 6 PM", "In 3 days").
 */
fun formatDueShort(dueAt: Long?, allDay: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
    if (dueAt == null) return "No date"
    val local = Instant.ofEpochMilli(dueAt).atZone(zone)
    return if (allDay) local.format(dayMonth) else "${local.format(dayMonth)}, ${local.format(clockTime)}"
}
