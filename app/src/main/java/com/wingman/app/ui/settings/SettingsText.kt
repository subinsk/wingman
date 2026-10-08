package com.wingman.app.ui.settings

import com.wingman.app.backup.ExportResult
import com.wingman.app.data.RestoreMode
import com.wingman.app.data.RestoreResult
import com.wingman.app.domain.formatDay
import com.wingman.app.sync.gmail.SyncStatus
import com.wingman.app.sync.gmail.SyncSummary
import java.time.Instant
import java.time.ZoneId

/** Settings copy that depends on data. Plain Kotlin, unit tested (`SettingsTextTest`). */

/** How good a backup passphrase looks, for the hint under the field. */
enum class PassphraseStrength(val hint: String) {
    TOO_SHORT("At least 8 characters."),
    WEAK("Works, but it's easy to guess. Longer is better."),
    OK("Good. A few more words make it even harder."),
    STRONG("Strong. Keep it somewhere safe: I can't recover it."),
}

/**
 * A rough strength check (length plus character variety), only to guide the user. The backup's real protection
 * is PBKDF2 with 600,000 rounds; [PassphraseStrength.TOO_SHORT] matches the backup's own minimum of 8.
 */
fun passphraseStrength(passphrase: CharSequence): PassphraseStrength {
    val length = passphrase.length
    if (length < 8) return PassphraseStrength.TOO_SHORT
    var classes = 0
    if (passphrase.any { it.isLowerCase() }) classes++
    if (passphrase.any { it.isUpperCase() }) classes++
    if (passphrase.any { it.isDigit() }) classes++
    if (passphrase.any { !it.isLetterOrDigit() }) classes++
    val distinct = passphrase.toSet().size
    return when {
        distinct <= 3 -> PassphraseStrength.WEAK
        length >= 16 && classes >= 2 -> PassphraseStrength.STRONG
        length >= 12 && classes >= 3 -> PassphraseStrength.STRONG
        length >= 10 || classes >= 3 -> PassphraseStrength.OK
        else -> PassphraseStrength.WEAK
    }
}

private fun tasks(n: Int) = if (n == 1) "1 task" else "$n tasks"

/** "Saved 23 tasks, locked with your passphrase." */
fun exportSummary(result: ExportResult): String {
    val how = if (result.encrypted) "locked with your passphrase" else "as plain text"
    val log = result.logEntries?.let { " and $it AI log entries" } ?: ""
    return "Saved ${tasks(result.tasks)}$log, $how."
}

/** "Added 3 tasks, 20 were already here." / "Replaced everything with 23 tasks from the backup." */
fun restoreSummary(result: RestoreResult): String = when (result.mode) {
    RestoreMode.REPLACE -> "Replaced everything with ${tasks(result.tasksAdded)} from the backup."
    RestoreMode.MERGE -> when {
        result.tasksAdded == 0 && result.tasksSkipped == 0 -> "That backup had no tasks in it."
        result.tasksAdded == 0 -> "Everything in it was already here. Nothing changed."
        result.tasksSkipped == 0 -> "Added ${tasks(result.tasksAdded)}."
        else -> "Added ${tasks(result.tasksAdded)}, ${result.tasksSkipped} ${if (result.tasksSkipped == 1) "was" else "were"} already here."
    }
}

/** "23 tasks, saved Thu 8 Oct" for the restore dialog. */
fun backupDescription(tasks: Int, exportedAt: Long, now: Instant, zone: ZoneId): String {
    val today = now.atZone(zone).toLocalDate()
    return "${tasks(tasks)}, saved ${formatDay(Instant.ofEpochMilli(exportedAt).atZone(zone).toLocalDate(), today)}"
}

/** "just now", "5 min ago", "3 h ago", "yesterday", "Thu 8 Oct" (in the past only; a future time is "just now"). */
fun timeAgo(at: Long, now: Instant, zone: ZoneId): String {
    val minutes = (now.toEpochMilli() - at) / 60_000
    val today = now.atZone(zone).toLocalDate()
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        day == today -> "${minutes / 60} h ago"
        day == today.minusDays(1) -> "yesterday"
        else -> formatDay(day, today)
    }
}

/** "Last checked 5 min ago · found 2 new" / "…· couldn't finish: No connection". */
fun gmailStatusLine(lastSync: Long?, last: SyncSummary?, now: Instant, zone: ZoneId): String {
    if (lastSync == null && last == null) return "Not checked yet. The first check reads the last 30 days."
    val checked = (last?.at ?: lastSync)?.let { "Last checked ${timeAgo(it, now, zone)}" } ?: "Not checked yet"
    val outcome = when (last?.status) {
        null -> null
        SyncStatus.OK -> if (last.found == 0) "nothing new" else "found ${last.found} new"
        SyncStatus.PARTIAL -> "found ${last.found} new, didn't finish${last.error?.let { ": $it" } ?: ""}"
        SyncStatus.FAILED -> "couldn't finish${last.error?.let { ": $it" } ?: ""}"
        SyncStatus.NEEDS_SIGN_IN -> "needs you to sign in again"
    }
    return if (outcome == null) checked else "$checked · $outcome"
}
