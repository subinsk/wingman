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
 * One sync's counts (no email content). [completed]: the list was read and every message was handled, so the
 * watermark may move to [startedAt].
 */
data class SyncOutcome(
    val startedAt: Instant,
    val afterEpochSeconds: Long,
    val listed: Int,
    val read: Int,
    val skipped: Int,
    val candidates: Int,
    val added: Int,
    val errors: Int,
    val capped: Boolean,
    val completed: Boolean,
)

/**
 * The sync itself, without Android: list new mail since the watermark ([SyncWindow]), read each message, run
 * [GmailExtraction] and offer what it finds. A message that fails to load is counted and the watermark stays put,
 * so it's tried again next time (the suggestion key dedupes the rest). Auth problems
 * ([ReconsentNeededException]) and a failed list call are thrown to the worker.
 */
class GmailSyncRun(
    private val api: GmailApi,
    private val sink: SuggestionSink,
    private val clock: Clock,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    suspend fun run(lastSuccessAt: Long?, isStopped: () -> Boolean = { false }): SyncOutcome {
        val startedAt = clock.instant()
        val after = SyncWindow.afterEpochSeconds(lastSuccessAt, startedAt)
        val listed = api.listMessageIds(SyncWindow.query(after), MAX_PER_RUN)
        var read = 0
        var skipped = 0
        var candidates = 0
        var added = 0
        var errors = 0
        var stoppedEarly = false
        for (id in listed.ids) {
            if (isStopped()) {
                stoppedEarly = true
                break
            }
            val message = try {
                api.getMessage(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ReconsentNeededException) {
                throw e
            } catch (e: IOException) {
                errors++
                continue
            }
            if (message == null) {
                skipped++
                continue
            }
            read++
            val outcome = try {
                GmailExtraction.extract(EmailParser.parse(message), zone())
            } catch (e: RuntimeException) {
                // A message the parser can't handle must not stop the run (and must not block the watermark).
                skipped++
                continue
            }
            when (outcome) {
                is EmailOutcome.Skipped -> skipped++
                is EmailOutcome.Read -> {
                    val candidate = outcome.candidate ?: continue
                    candidates++
                    val result = sink.offer(
                        GmailExtraction.sourceKey(message.id),
                        candidate,
                        outcome.card,
                        outcome.origin,
                        zone(),
                    )
                    if (result == OfferResult.ADDED) added++
                }
            }
        }
        return SyncOutcome(
            startedAt = startedAt,
            afterEpochSeconds = after,
            listed = listed.ids.size,
            read = read,
            skipped = skipped,
            candidates = candidates,
            added = added,
            errors = errors,
            capped = listed.capped,
            completed = errors == 0 && !stoppedEarly,
        )
    }

    companion object {
        /** At most this many messages per run (newest first): 200 gets are 4,000 quota units, under the per-minute cap. */
        const val MAX_PER_RUN = 200
    }
}
