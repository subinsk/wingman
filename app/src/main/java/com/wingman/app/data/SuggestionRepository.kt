package com.wingman.app.data

import android.util.Log
import com.wingman.app.data.db.SuggestionDao
import com.wingman.app.data.db.SuggestionEntity
import com.wingman.app.domain.suggest.Candidate
import com.wingman.app.domain.suggest.Suggestion
import com.wingman.app.domain.suggest.SuggestionSource
import com.wingman.app.domain.suggest.SuggestionStatus
import com.wingman.app.domain.suggest.fingerprint
import com.wingman.app.domain.suggest.isCurrent
import com.wingman.app.domain.suggest.snippetOf
import com.wingman.app.domain.suggest.toTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Why [SuggestionRepository.offer] did or didn't add a suggestion (logged, and handy in tests and Debug). */
enum class OfferResult { ADDED, SEEN_BEFORE, SAME_AS_ANOTHER, ALREADY_A_TASK, PAST }

/**
 * The "Wingman noticed" inbox: the one writer of the `suggestions` table. Sources ([com.wingman.app.suggest]) call
 * [offer]; the UI shows [observeNew] and calls [accept] or [dismiss]. Nothing becomes a task without [accept] (or
 * [markAdded] after the user saved it from the form), and every task goes through [TaskRepository], so reminders,
 * the widget, geofences and the search index follow as for any other task.
 */
@Singleton
class SuggestionRepository @Inject constructor(
    private val dao: SuggestionDao,
    private val tasks: TaskRepository,
    private val clock: Clock,
) {
    /** Offers are checked and inserted one at a time (the listener, the SMS receiver and a scan can overlap). */
    private val offerLock = Mutex()

    /** Guards [accept] so a double tap can't make two tasks. */
    private val acceptLock = Mutex()

    fun observeNew(): Flow<List<Suggestion>> = dao.observeNew().map { rows -> rows.map(SuggestionEntity::toDomain) }

    fun observeNewCount(): Flow<Int> = dao.observeNewCount()

    suspend fun get(id: Long): Suggestion? = dao.get(id)?.toDomain()

    /**
     * Adds [candidate] as a NEW suggestion unless it's been seen: same [sourceKey] (any status, so a dismissed one
     * stays dismissed), the same thing from another source in the last [DEDUPE_DAYS] days ([fingerprint]), an open
     * task with the same title on the same day, or due before today.
     */
    suspend fun offer(
        source: SuggestionSource,
        sourceKey: String,
        candidate: Candidate,
        text: String,
        origin: String?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): OfferResult = offerLock.withLock {
        val now = clock.instant()
        if (!candidate.isCurrent(now, zone)) return@withLock OfferResult.PAST
        if (dao.hasKey(sourceKey)) return@withLock OfferResult.SEEN_BEFORE
        val fingerprint = candidate.fingerprint(zone)
        // An undated nudge ("LIC premium due") repeats every cycle: only dedupe it over a shorter window.
        val window = if (candidate.dueAt == null) UNDATED_DAYS else DEDUPE_DAYS
        if (dao.hasFingerprint(fingerprint, now.minus(Duration.ofDays(window)).toEpochMilli())) {
            return@withLock OfferResult.SAME_AS_ANOTHER
        }
        val open = tasks.observeOpenTasks().first()
        val title = candidate.title.normalized()
        val day = candidate.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val duplicate = open.any { task ->
            task.title.normalized() == title &&
                (task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } == day)
        }
        if (duplicate) return@withLock OfferResult.ALREADY_A_TASK
        val id = dao.insert(
            SuggestionEntity(
                source = source,
                sourceKey = sourceKey,
                title = candidate.title,
                kind = candidate.kind,
                category = candidate.category,
                dueAt = candidate.dueAt,
                allDay = candidate.allDay,
                amount = candidate.amount,
                snippet = snippetOf(text),
                createdAt = now.toEpochMilli(),
                status = SuggestionStatus.NEW,
                taskId = null,
                fingerprint = fingerprint,
                origin = origin?.take(MAX_ORIGIN),
            ),
        )
        if (id > 0) {
            Log.i(TAG, "Suggestion $id from $source: ${candidate.title}")
            OfferResult.ADDED
        } else {
            OfferResult.SEEN_BEFORE
        }
    }

    /**
     * The user's Add: makes the task (through [TaskRepository.add], so every M1/M2/M3 hook runs) and marks the
     * suggestion ADDED with its task id. Returns the new task's id, or null if the suggestion is gone or no longer
     * NEW (already added or dismissed: a double tap). If saving the task fails, the suggestion goes back to NEW and the
     * exception is rethrown.
     */
    suspend fun accept(id: Long): Long? = acceptLock.withLock {
        val suggestion = dao.get(id)?.toDomain() ?: return@withLock null
        if (suggestion.status != SuggestionStatus.NEW || dao.claim(id) == 0) return@withLock null
        val taskId = try {
            tasks.add(suggestion.toTask(clock.instant()))
        } catch (e: Throwable) {
            withContext(NonCancellable) { dao.reopen(id) }
            if (e !is CancellationException) Log.w(TAG, "Adding suggestion $id failed", e)
            throw e
        }
        dao.setTask(id, taskId)
        taskId
    }

    /**
     * Undo for [accept]: deletes the task if nothing has changed it since ([TaskRepository.deleteIfUntouched]) and puts
     * the suggestion back in the inbox. False if the task was already changed (then both stay).
     */
    suspend fun undoAccept(id: Long, taskId: Long): Boolean {
        if (!tasks.deleteIfUntouched(taskId)) return false
        dao.reopen(id)
        return true
    }

    /**
     * The form path: the user opened the suggestion in the task form (prefilled from [Suggestion.toTask]) and saved
     * it as task [taskId]. Claims it as ADDED, but only if it's still NEW: **false** means it was already added (Add
     * was tapped meanwhile, so [taskId] is a second task) or dismissed. The UI decides, e.g. deletes [taskId] with
     * `TaskRepository.deleteIfUntouched` and says "That one was already on your list."
     */
    suspend fun markAdded(id: Long, taskId: Long): Boolean = acceptLock.withLock { dao.claimForTask(id, taskId) > 0 }

    /** "Not this one". True if it was NEW. [undoDismiss] puts it back. */
    suspend fun dismiss(id: Long): Boolean = dao.dismiss(id) > 0

    suspend fun undoDismiss(id: Long) {
        val row = dao.get(id) ?: return
        if (row.status == SuggestionStatus.DISMISSED) dao.reopen(id)
    }

    /**
     * Housekeeping (daily scan): NEW suggestions whose due day is over go, and history older than [HISTORY_DAYS]
     * (longer than any rescan window, so a dismissed SMS can't come back). Undated NEW ones go after [UNDATED_DAYS].
     */
    suspend fun prune(zone: ZoneId = ZoneId.systemDefault()) {
        val now = clock.instant()
        val startOfToday = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        dao.deleteExpired(startOfToday)
        dao.deleteStaleUndated(now.minus(Duration.ofDays(UNDATED_DAYS)).toEpochMilli())
        dao.pruneHistory(now.minus(Duration.ofDays(HISTORY_DAYS)).toEpochMilli())
    }

    /** Debug: the latest rows of any status. */
    suspend fun recent(limit: Int = 30): List<Suggestion> = dao.recent(limit).map(SuggestionEntity::toDomain)

    /** Debug → clear the inbox (and its history, so everything can be found again). */
    suspend fun clearAll() = dao.deleteAll()

    /** Calendar rescans: drop NEW calendar suggestions in [from, to) whose instance is gone or moved. */
    suspend fun forgetUnseenCalendar(from: Long, to: Long, seenKeys: Collection<String>) {
        if (seenKeys.isEmpty()) dao.deleteAllCalendarIn(from, to) else dao.deleteUnseenCalendar(from, to, seenKeys.toList())
    }

    private fun String.normalized() = lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    companion object {
        private const val TAG = "Suggestions"
        const val DEDUPE_DAYS = 45L

        /** Undated suggestions: pruned after this, and deduped only over this window (the nudge comes back monthly). */
        const val UNDATED_DAYS = 14L
        const val HISTORY_DAYS = 120L
        private const val MAX_ORIGIN = 60
    }
}

fun SuggestionEntity.toDomain(): Suggestion = Suggestion(
    id = id,
    source = source,
    sourceKey = sourceKey,
    title = title,
    kind = kind,
    category = category,
    dueAt = dueAt,
    allDay = allDay,
    amount = amount,
    snippet = snippet,
    createdAt = createdAt,
    status = status,
    taskId = taskId,
    fingerprint = fingerprint,
    origin = origin,
)
