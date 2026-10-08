package com.wingman.app.sync.gmail

import com.wingman.app.data.OfferResult
import com.wingman.app.domain.suggest.Candidate
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** Where found items go: [com.wingman.app.data.SuggestionRepository.offer] with source GMAIL, in the app. */
fun interface SuggestionSink {
    suspend fun offer(sourceKey: String, candidate: Candidate, text: String, origin: String?, zone: ZoneId): OfferResult
}

/**
 * One sync's counts (no email content) and the [cursor] to store after it. [completed]: new mail was read without
 * a failed message, so the watermark moved; [aborted]: the run gave up after [GmailSyncRun.MAX_CONSECUTIVE_FAILURES]
 * failed loads in a row (offline, Gmail down); [backfillLeft]: older mail is still waiting for a later run.
 */
data class SyncOutcome(
    val startedAt: Instant,
    val afterEpochSeconds: Long,
    val listed: Int,
    val read: Int,
    val skipped: Int,
    /** Messages whose JSON couldn't be parsed: skipped for good (they'd fail the same way next time). */
    val malformed: Int,
    val candidates: Int,
    val added: Int,
    val errors: Int,
    val capped: Boolean,
    val completed: Boolean,
    val aborted: Boolean,
    val backfillLeft: Boolean,
    val cursor: SyncCursor,
)

/**
 * The sync itself, without Android. Two passes share [MAX_PER_RUN] messages:
 * 1. new mail since the watermark ([SyncWindow]), newest first; if there's more than the budget, the unread older
 *    part becomes a [Backfill];
 * 2. with what's left, the backfill (also newest first), shrinking it until it's done.
 *
 * Each message is read, run through [GmailExtraction] and offered. A message that fails to load is counted and keeps
 * the cursor where it was, so it's tried again (keys dedupe the rest); a malformed one is skipped and counted.
 * [ReconsentNeededException] and a failed list call are thrown to the worker.
 */
class GmailSyncRun(
    private val api: GmailApi,
    private val sink: SuggestionSink,
    private val clock: Clock,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private class Pass {
        var listed = 0
        var read = 0
        var skipped = 0
        var malformed = 0
        var candidates = 0
        var added = 0
        var errors = 0
        var capped = false
        var aborted = false
        var stopped = false
        var newestMs: Long? = null
        var oldestMs: Long? = null
        val complete get() = errors == 0 && !aborted && !stopped
    }

    suspend fun run(cursor: SyncCursor, isStopped: () -> Boolean = { false }): SyncOutcome {
        val startedAt = clock.instant()
        val after = SyncWindow.afterEpochSeconds(cursor.watermark, startedAt)
        val fresh = pass(SyncWindow.query(after), MAX_PER_RUN, isStopped)

        var watermark = cursor.watermark
        var backfill = SyncWindow.clamp(cursor.backfill, startedAt)
        var older: Pass? = null
        if (fresh.complete) {
            watermark = SyncWindow.nextWatermark(cursor.watermark, fresh.newestMs)
            if (fresh.capped) backfill = SyncWindow.backfillAfterCap(after, fresh.oldestMs, startedAt, backfill, startedAt)
            val left = MAX_PER_RUN - fresh.listed
            val todo = backfill
            if (todo != null && left > 0 && !isStopped()) {
                val p = pass(SyncWindow.query(todo.afterSeconds, todo.beforeSeconds), left, isStopped)
                if (p.complete) backfill = SyncWindow.backfillAfterRead(todo, p.capped, p.oldestMs, startedAt)
                older = p
            }
        }
        val passes = listOfNotNull(fresh, older)
        return SyncOutcome(
            startedAt = startedAt,
            afterEpochSeconds = after,
            listed = passes.sumOf { it.listed },
            read = passes.sumOf { it.read },
            skipped = passes.sumOf { it.skipped },
            malformed = passes.sumOf { it.malformed },
            candidates = passes.sumOf { it.candidates },
            added = passes.sumOf { it.added },
            errors = passes.sumOf { it.errors },
            capped = fresh.capped,
            completed = passes.all { it.complete },
            aborted = passes.any { it.aborted },
            backfillLeft = backfill != null,
            cursor = SyncCursor(watermark, backfill),
        )
    }

    private suspend fun pass(query: String, budget: Int, isStopped: () -> Boolean): Pass {
        val p = Pass()
        val listed = api.listMessageIds(query, budget)
        p.listed = listed.ids.size
        p.capped = listed.capped
        var failuresInARow = 0
        for (id in listed.ids) {
            if (isStopped()) {
                p.stopped = true
                break
            }
            val message = try {
                api.getMessage(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ReconsentNeededException) {
                throw e
            } catch (e: IOException) {
                p.errors++
                if (++failuresInARow >= MAX_CONSECUTIVE_FAILURES) {
                    p.aborted = true
                    break
                }
                continue
            } catch (e: IllegalArgumentException) {
                // kotlinx.serialization's SerializationException: a body that isn't a message. Retrying won't help.
                failuresInARow = 0
                p.malformed++
                continue
            }
            failuresInARow = 0
            if (message == null) {
                p.skipped++
                continue
            }
            p.read++
            message.internalDate?.toLongOrNull()?.let { at ->
                p.newestMs = maxOf(p.newestMs ?: at, at)
                p.oldestMs = minOf(p.oldestMs ?: at, at)
            }
            if (isStopped()) {
                p.stopped = true
                break
            }
            val outcome = try {
                GmailExtraction.extract(EmailParser.parse(message), zone())
            } catch (e: RuntimeException) {
                // A message the parser can't handle must not stop the run (or hold the cursor back).
                p.skipped++
                continue
            }
            when (outcome) {
                is EmailOutcome.Skipped -> p.skipped++
                is EmailOutcome.Read -> {
                    val candidate = outcome.candidate ?: continue
                    p.candidates++
                    val result = sink.offer(GmailExtraction.sourceKey(message.id), candidate, outcome.card, outcome.origin, zone())
                    if (result == OfferResult.ADDED) p.added++
                }
            }
        }
        return p
    }

    companion object {
        /** At most this many messages per run: 200 gets are 4,000 quota units, under the per-minute cap. */
        const val MAX_PER_RUN = 200

        /** Give up on a run after this many failed loads in a row: the network or Gmail is down; try later. */
        const val MAX_CONSECUTIVE_FAILURES = 3
    }
}
