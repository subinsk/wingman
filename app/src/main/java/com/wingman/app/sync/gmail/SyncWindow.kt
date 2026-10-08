package com.wingman.app.sync.gmail

import java.time.Duration
import java.time.Instant

/**
 * Where sync has got to, in Gmail's own time (`internalDate`, set by Gmail's servers), so a wrong phone clock can't
 * skip mail. [watermark]: the newest `internalDate` read by a complete run (UTC millis), null before the first one.
 * [backfill]: mail a capped run couldn't get to, still to be read by later runs.
 */
data class SyncCursor(val watermark: Long? = null, val backfill: Backfill? = null)

/** Gmail's `after:`/`before:` bounds (epoch seconds) of mail not read yet. */
data class Backfill(val afterSeconds: Long, val beforeSeconds: Long)

/**
 * Which mail a sync reads. New mail: after the [SyncCursor.watermark] minus a small overlap (the suggestion key
 * dedupes what's read twice), or the last [FIRST_RUN_DAYS] days on the first run, never further back than that.
 * A run reads at most [GmailSyncRun.MAX_PER_RUN] messages, newest first; when there were more, the older ones
 * become a [Backfill] that the next runs work down with what's left of their budget. Plain Kotlin, unit tested.
 */
object SyncWindow {
    const val FIRST_RUN_DAYS = 30L
    val OVERLAP: Duration = Duration.ofMinutes(10)

    /** A watermark this far past the phone's clock is nonsense (not just skew between the phone and Gmail). */
    private val MAX_AHEAD: Duration = Duration.ofDays(1)

    private fun floor(now: Instant): Long = now.minus(Duration.ofDays(FIRST_RUN_DAYS)).epochSecond

    /** The `after:` bound for new mail, in epoch seconds (Gmail reads a bare number as seconds). */
    fun afterEpochSeconds(watermark: Long?, now: Instant): Long {
        val floor = floor(now)
        val last = watermark?.takeIf { it > 0 }?.let(Instant::ofEpochMilli) ?: return floor
        if (last.isAfter(now.plus(MAX_AHEAD))) return floor
        return maxOf(last.minus(OVERLAP).epochSecond, floor)
    }

    /** The list query: [afterSeconds] (and before [beforeSeconds]), minus Gmail's Promotions and Social tabs. */
    fun query(afterSeconds: Long, beforeSeconds: Long? = null): String =
        "after:$afterSeconds" + (beforeSeconds?.let { " before:$it" } ?: "") + " -category:promotions -category:social"

    /** [backfill] with its start moved up to the 30-day floor; null once nothing is left in it. */
    fun clamp(backfill: Backfill?, now: Instant): Backfill? {
        val b = backfill ?: return null
        val after = maxOf(b.afterSeconds, floor(now))
        return if (b.beforeSeconds <= after) null else Backfill(after, b.beforeSeconds)
    }

    /**
     * A capped read of new mail after [afterSeconds] got down to [oldestReadMs]: everything older than that is still
     * to do. Merged with an [existing] backfill (always older) into one range, so there's only ever one; the part
     * between them is read twice, and the keys dedupe it. [oldestReadMs] null (nothing loaded): the whole range.
     */
    fun backfillAfterCap(afterSeconds: Long, oldestReadMs: Long?, startedAt: Instant, existing: Backfill?, now: Instant): Backfill? {
        // +1: Gmail's bounds are whole seconds; mail in the same second as the oldest one read is read again, not lost.
        val before = oldestReadMs?.let { it / 1000 + 1 } ?: (startedAt.epochSecond + 1)
        val after = existing?.let { minOf(it.afterSeconds, afterSeconds) } ?: afterSeconds
        return clamp(Backfill(after, before), now)
    }

    /** After a complete read of [backfill]: what's left of it (null when done). */
    fun backfillAfterRead(backfill: Backfill, capped: Boolean, oldestReadMs: Long?, now: Instant): Backfill? = when {
        !capped -> null
        oldestReadMs == null -> clamp(backfill, now)
        else -> clamp(Backfill(backfill.afterSeconds, minOf(backfill.beforeSeconds, oldestReadMs / 1000 + 1)), now)
    }

    /** The new watermark after a complete read of new mail: the newest `internalDate` seen, never moving back. */
    fun nextWatermark(previous: Long?, newestReadMs: Long?): Long? = when {
        newestReadMs == null -> previous
        previous == null -> newestReadMs
        else -> maxOf(previous, newestReadMs)
    }
}
