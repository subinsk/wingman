package com.wingman.app.sync.gmail

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** How the last sync went, for Settings. Counts only, never email content. */
data class SyncSummary(
    val at: Long,
    val status: SyncStatus,
    /** New suggestions added. */
    val found: Int,
    /** Messages read. */
    val scanned: Int,
    val errors: Int,
    /** A short, content-free reason ("No connection", "Gmail HTTP 503"), for a failed or partial run. */
    val error: String? = null,
)

enum class SyncStatus { OK, PARTIAL, FAILED, NEEDS_SIGN_IN }

/** Everything Gmail sync keeps on disk. No tokens: those live in memory for one run only. */
data class GmailSnapshot(
    /** The signed-in address; null when signed out. */
    val email: String? = null,
    /** The user's "Gmail sync" switch (on after signing in). */
    val enabled: Boolean = true,
    /** When the last complete sync ran (phone time, for Settings); 0 = never. */
    val lastSyncAt: Long = 0,
    /** Where sync has got to in Gmail's own time (watermark and backfill). */
    val cursor: SyncCursor = SyncCursor(),
    /** Consent expired or was revoked: sync stops until the user signs in again from Settings. */
    val needsReconsent: Boolean = false,
    /** The last sign-in failed because the app isn't registered in the Google Cloud project (DEVELOPER_ERROR). */
    val notConfigured: Boolean = false,
    val lastResult: SyncSummary? = null,
)

/** SharedPreferences `gmail-sync`. One instance (Hilt singleton), so [snapshot] follows every write in the process. */
@Singleton
class GmailPrefs @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("gmail-sync", Context.MODE_PRIVATE)
    private val _snapshot = MutableStateFlow(read())
    val snapshot: StateFlow<GmailSnapshot> = _snapshot.asStateFlow()

    val current: GmailSnapshot get() = _snapshot.value

    @Synchronized
    fun signedIn(email: String) {
        val switched = prefs.getString(KEY_EMAIL, null)?.equals(email, ignoreCase = true) == false
        prefs.edit {
            putString(KEY_EMAIL, email)
            putBoolean(KEY_RECONSENT, false)
            putBoolean(KEY_NOT_CONFIGURED, false)
            // Another account: its mail hasn't been read yet, so the next sync catches up from scratch.
            if (switched) {
                remove(KEY_LAST_SYNC)
                clearCursor()
                clearSummary()
            }
        }
        refresh()
    }

    @Synchronized
    fun signedOut() {
        prefs.edit {
            remove(KEY_EMAIL)
            remove(KEY_LAST_SYNC)
            clearCursor()
            remove(KEY_RECONSENT)
            remove(KEY_ENABLED)
            clearSummary()
        }
        refresh()
    }

    @Synchronized
    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLED, on) }
        refresh()
    }

    @Synchronized
    fun setNeedsReconsent(on: Boolean) {
        prefs.edit { putBoolean(KEY_RECONSENT, on) }
        refresh()
    }

    @Synchronized
    fun setNotConfigured(on: Boolean) {
        prefs.edit { putBoolean(KEY_NOT_CONFIGURED, on) }
        refresh()
    }

    /**
     * Records a run: its [summary], the [cursor] to continue from (null: unchanged) and, for a complete run,
     * [completedAt] as the "last checked" time.
     */
    @Synchronized
    fun recordRun(summary: SyncSummary, cursor: SyncCursor? = null, completedAt: Long? = null) {
        prefs.edit {
            if (completedAt != null) putLong(KEY_LAST_SYNC, completedAt)
            if (cursor != null) {
                clearCursor()
                cursor.watermark?.let { putLong(KEY_WATERMARK, it) }
                cursor.backfill?.let {
                    putLong(KEY_BACKFILL_AFTER, it.afterSeconds)
                    putLong(KEY_BACKFILL_BEFORE, it.beforeSeconds)
                }
            }
            putLong(KEY_RUN_AT, summary.at)
            putString(KEY_RUN_STATUS, summary.status.name)
            putInt(KEY_RUN_FOUND, summary.found)
            putInt(KEY_RUN_SCANNED, summary.scanned)
            putInt(KEY_RUN_ERRORS, summary.errors)
            if (summary.error != null) putString(KEY_RUN_ERROR, summary.error) else remove(KEY_RUN_ERROR)
        }
        refresh()
    }

    private fun android.content.SharedPreferences.Editor.clearCursor() {
        remove(KEY_WATERMARK)
        remove(KEY_BACKFILL_AFTER)
        remove(KEY_BACKFILL_BEFORE)
    }

    private fun android.content.SharedPreferences.Editor.clearSummary() {
        listOf(KEY_RUN_AT, KEY_RUN_STATUS, KEY_RUN_FOUND, KEY_RUN_SCANNED, KEY_RUN_ERRORS, KEY_RUN_ERROR).forEach(::remove)
    }

    private fun refresh() {
        _snapshot.value = read()
    }

    private fun read(): GmailSnapshot {
        val runAt = prefs.getLong(KEY_RUN_AT, 0L)
        val status = prefs.getString(KEY_RUN_STATUS, null)?.let { s -> SyncStatus.entries.firstOrNull { it.name == s } }
        val summary = if (runAt > 0 && status != null) {
            SyncSummary(
                at = runAt,
                status = status,
                found = prefs.getInt(KEY_RUN_FOUND, 0),
                scanned = prefs.getInt(KEY_RUN_SCANNED, 0),
                errors = prefs.getInt(KEY_RUN_ERRORS, 0),
                error = prefs.getString(KEY_RUN_ERROR, null),
            )
        } else {
            null
        }
        return GmailSnapshot(
            email = prefs.getString(KEY_EMAIL, null),
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            lastSyncAt = prefs.getLong(KEY_LAST_SYNC, 0L),
            cursor = SyncCursor(
                watermark = prefs.getLong(KEY_WATERMARK, 0L).takeIf { it > 0 },
                backfill = if (prefs.contains(KEY_BACKFILL_AFTER) && prefs.contains(KEY_BACKFILL_BEFORE)) {
                    Backfill(prefs.getLong(KEY_BACKFILL_AFTER, 0L), prefs.getLong(KEY_BACKFILL_BEFORE, 0L))
                } else {
                    null
                },
            ),
            needsReconsent = prefs.getBoolean(KEY_RECONSENT, false),
            notConfigured = prefs.getBoolean(KEY_NOT_CONFIGURED, false),
            lastResult = summary,
        )
    }

    private companion object {
        const val KEY_EMAIL = "email"
        const val KEY_ENABLED = "enabled"
        const val KEY_LAST_SYNC = "last_sync_at"
        const val KEY_WATERMARK = "watermark"
        const val KEY_BACKFILL_AFTER = "backfill_after"
        const val KEY_BACKFILL_BEFORE = "backfill_before"
        const val KEY_RECONSENT = "needs_reconsent"
        const val KEY_NOT_CONFIGURED = "not_configured"
        const val KEY_RUN_AT = "run_at"
        const val KEY_RUN_STATUS = "run_status"
        const val KEY_RUN_FOUND = "run_found"
        const val KEY_RUN_SCANNED = "run_scanned"
        const val KEY_RUN_ERRORS = "run_errors"
        const val KEY_RUN_ERROR = "run_error"
    }
}
