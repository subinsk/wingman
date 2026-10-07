package com.wingman.app.ai.pipeline

import com.wingman.app.ai.ParseContext
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * The per-message user turn (port of the harness's `render_user()`): clock, calendar for today plus the
 * next 7 days (each weekday name once), month end, active tasks as `id | title | due`, the sentence.
 * Placeholders are replaced one after another in the Python's order, quirks included.
 */
internal object ContextRenderer {
    private val DAY3 = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val HH_MM = DateTimeFormatter.ofPattern("HH:mm")
    private val DATE_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")

    /** [hints] fills a `{hints}` placeholder (v3-style templates only; the frozen v2 template has none). */
    fun render(
        template: String,
        input: String,
        ctx: ParseContext,
        hints: (String, java.time.LocalDateTime) -> String = Hints::hints,
    ): String {
        val now = ctx.now
        val zone = now.zone
        val today = now.toLocalDate()
        // A v1-style template (with {next_week}) listed the 14 days after today; v2 lists today plus 7.
        val span = if ("{next_week}" in template) 1..14 else 0..7
        val calendar = span.joinToString("; ") { i ->
            val d = today.plusDays(i.toLong())
            val label = when (i) {
                0 -> " (today, aaj)"
                1 -> " (tomorrow, kal)"
                2 -> " (parso)"
                else -> ""
            }
            "${DAY3[d.dayOfWeek.value - 1]} $d$label"
        }
        val nextWeek = today.plusDays((7 - (today.dayOfWeek.value - 1)).toLong())
        val monthEnd = today.with(TemporalAdjusters.lastDayOfMonth())
        val tasks = ctx.activeTasks.joinToString("\n") { t ->
            val due = t.dueAt?.let { millis ->
                val local = Instant.ofEpochMilli(millis).atZone(zone)
                if (t.allDay) local.toLocalDate().toString() else DATE_TIME.format(local)
            } ?: "-"
            "${t.id} | ${t.title} | $due"
        }.ifEmpty { "(none)" }
        return template
            .replace("{now}", "${DAY3[today.dayOfWeek.value - 1]} $today ${HH_MM.format(now)}")
            .replace("{timezone}", zone.id)
            .replace("{calendar}", calendar)
            .replace("{next_week}", nextWeek.toString())
            .replace("{month_end}", monthEnd.toString())
            .replace("{tasks}", tasks)
            .replace("{hints}", hints(input, now.toLocalDateTime()).ifEmpty { "none" })
            .replace("{input}", input)
    }
}
