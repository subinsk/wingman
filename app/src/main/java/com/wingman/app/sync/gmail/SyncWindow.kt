package com.wingman.app.sync.gmail

import java.time.Duration
import java.time.Instant

/**
 * Which mail a sync reads: everything after the last successful sync's start (minus a small overlap for clock
 * skew; the suggestion key dedupes what's read twice), or the last [FIRST_RUN_DAYS] days on the first run. Never
 * further back than that, so a phone that was off for months doesn't page through months of mail. Plain Kotlin,
 * unit tested.
 */
object SyncWindow {
    const val FIRST_RUN_DAYS = 30L
    val OVERLAP: Duration = Duration.ofMinutes(10)

    /** The `after:` bound in epoch seconds (Gmail reads a bare number as seconds; date forms are midnight PST). */
    fun afterEpochSeconds(lastSuccessAt: Long?, now: Instant): Long {
        val floor = now.minus(Duration.ofDays(FIRST_RUN_DAYS))
        val last = lastSuccessAt?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        val from = when {
            last == null -> floor
            // A watermark in the future means the clock was wrong when it was written: start over (dedupe copes).
            last.isAfter(now) -> floor
            else -> maxOf(last.minus(OVERLAP), floor)
        }
        return from.epochSecond
    }

    /** The list query: new mail, minus Gmail's Promotions and Social tabs. */
    fun query(afterEpochSeconds: Long): String = "after:$afterEpochSeconds -category:promotions -category:social"

    /**
     * The watermark to store after a run that started at [startedAt]: the start (mail arriving during the run is
     * read next time) when the run [completed], else the [previous] one, so nothing is skipped.
     */
    fun nextWatermark(startedAt: Instant, completed: Boolean, previous: Long?): Long? =
        if (completed) startedAt.toEpochMilli() else previous
}
