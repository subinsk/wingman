package com.wingman.app.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import com.wingman.app.BuildConfig
import com.wingman.app.data.DataSnapshot
import com.wingman.app.data.RestoreMode
import com.wingman.app.data.RestoreResult
import com.wingman.app.data.TaskRepository
import com.wingman.app.data.TaskStateReset
import com.wingman.app.data.db.WingmanDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Where an export or restore is up to, for a progress line ("Encrypting…"). */
enum class BackupStep { READING, ENCRYPTING, WRITING, DECRYPTING, CHECKING, RESTORING }

/** What an export wrote. */
data class ExportResult(
    val tasks: Int,
    val completions: Int,
    /** Null when the action log wasn't included. */
    val logEntries: Int?,
    val bytes: Int,
    val encrypted: Boolean,
)

/** A backup that has been read, decrypted and checked, ready for [BackupManager.apply]. */
class LoadedBackup internal constructor(
    val info: BackupInfo,
    val encrypted: Boolean,
    internal val snapshot: DataSnapshot,
)

/**
 * Export and restore through the Storage Access Framework (the UI gets the [Uri] from `CreateDocument` /
 * `OpenDocument`). Everything runs on IO, one operation at a time; [progress] says which step is running (null
 * when idle). Errors are [BackupException]s with a message fit to show.
 *
 * - **Export:** tasks, their completions and, if asked, the action log, as JSON with a schema version and the app
 *   version ([BackupFormat]). With a passphrase it's encrypted ([BackupCrypto]: PBKDF2 600k + AES-256-GCM, a
 *   `.wgmx` file); without one it's plain JSON (`.json`, readable by anything).
 * - **Restore:** [load] reads, decrypts (a wrong passphrase is [BackupException.WrongPassphrase]) and checks the
 *   whole file before anything is written, then [apply] merges or replaces in one transaction
 *   ([TaskRepository.restore]); afterwards every reminder is re-armed and the widget redraws (through the
 *   repository's change listeners). [restore] does both. Replace wipes the current tasks: confirm it in the UI
 *   first ([LoadedBackup.info] has the counts and date for the dialog).
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: TaskRepository,
    private val database: WingmanDatabase,
    private val clock: Clock,
    private val taskState: TaskStateReset,
) {
    private val lock = Mutex()

    private val _progress = MutableStateFlow<BackupStep?>(null)
    val progress: StateFlow<BackupStep?> = _progress.asStateFlow()

    /** Writes a backup to [uri]: encrypted with [passphrase] (at least 8 characters), or plain JSON when it's null. */
    suspend fun export(uri: Uri, passphrase: CharArray?, includeActionLog: Boolean = false): ExportResult =
        operation {
            if (passphrase != null && passphrase.size < BackupException.MIN_PASSPHRASE_LENGTH) {
                throw BackupException.WeakPassphrase()
            }
            step(BackupStep.READING)
            val snapshot = repository.snapshot(includeActionLog)
            val json = BackupFormat.encode(
                snapshot,
                appVersion = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE.toLong(),
                databaseVersion = database.openHelper.readableDatabase.version,
                exportedAt = clock.millis(),
            )
            val bytes = if (passphrase != null) {
                step(BackupStep.ENCRYPTING)
                BackupCrypto.encrypt(json, passphrase)
            } else {
                json
            }
            step(BackupStep.WRITING)
            fileOp {
                // "wt": plain "w" may leave the end of a longer old file in place. Some providers don't take "wt";
                // CreateDocument hands over a new, empty file, so "w" is safe there.
                val out = try {
                    context.contentResolver.openOutputStream(uri, "wt")
                } catch (e: IllegalArgumentException) {
                    context.contentResolver.openOutputStream(uri, "w")
                } catch (e: java.io.FileNotFoundException) {
                    context.contentResolver.openOutputStream(uri, "w")
                } ?: throw IOException("no output stream")
                out.use { it.write(bytes) }
            }
            Log.i(TAG, "Exported ${snapshot.tasks.size} tasks (${bytes.size} bytes, encrypted: ${passphrase != null})")
            ExportResult(
                tasks = snapshot.tasks.size,
                completions = snapshot.completions.size,
                logEntries = snapshot.actionLog?.size,
                bytes = bytes.size,
                encrypted = passphrase != null,
            )
        }

    /** Whether [uri] is an encrypted backup, so the UI knows to ask for the passphrase first. */
    suspend fun isEncrypted(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        BackupCrypto.isEncrypted(fileOp { open(uri).use { readUpTo(it, MAGIC_PEEK) } })
    }

    /**
     * Reads, decrypts and checks the backup at [uri] without changing anything. An encrypted file needs
     * [passphrase] ([BackupException.PassphraseRequired] otherwise); a plain one ignores it.
     */
    suspend fun load(uri: Uri, passphrase: CharArray?): LoadedBackup = operation {
        step(BackupStep.READING)
        val bytes = try {
            fileOp { open(uri).use(::readCapped) }
        } catch (e: OutOfMemoryError) {
            // Only possible for something huge that still looked like a backup at the start.
            throw BackupException.NotABackup()
        }
        decode(bytes, passphrase)
    }

    /** Restores a [load]ed backup. Replace wipes the current tasks first: the UI confirms before calling it. */
    suspend fun apply(backup: LoadedBackup, mode: RestoreMode): RestoreResult = operation {
        step(BackupStep.RESTORING)
        // Replace reuses ids for other tasks: shown reminders and catch-up times of the old ones must not stick.
        if (mode == RestoreMode.REPLACE) taskState.forgetAllTaskState()
        repository.restore(backup.snapshot, mode).also {
            Log.i(TAG, "Restored ($mode): $it")
        }
    }

    /** [load] then [apply]. */
    suspend fun restore(uri: Uri, passphrase: CharArray?, mode: RestoreMode): RestoreResult =
        apply(load(uri, passphrase), mode)

    private fun decode(bytes: ByteArray, passphrase: CharArray?): LoadedBackup {
        val encrypted = BackupCrypto.isEncrypted(bytes)
        val json = if (encrypted) {
            if (passphrase == null) throw BackupException.PassphraseRequired()
            step(BackupStep.DECRYPTING)
            BackupCrypto.decrypt(bytes, passphrase)
        } else {
            bytes
        }
        step(BackupStep.CHECKING)
        val (info, snapshot) = BackupFormat.decode(json)
        return LoadedBackup(info, encrypted, snapshot)
    }

    private fun open(uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw IOException("no input stream")

    /**
     * Reads the start first and gives up at once on anything that doesn't begin like a backup (a video picked by
     * mistake), so only a plausible file is read in full, and never more than [MAX_BYTES].
     */
    private fun readCapped(input: InputStream): ByteArray {
        val head = readUpTo(input, BackupFormat.PEEK_BYTES)
        if (!BackupFormat.looksLikeBackup(head)) throw BackupException.NotABackup()
        val rest = readUpTo(input, MAX_BYTES + 1 - head.size)
        if (head.size + rest.size > MAX_BYTES) throw BackupException.TooLarge()
        return head + rest
    }

    /** At most [limit] bytes (InputStream.readNBytes is API 33+). */
    private fun readUpTo(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val read = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun step(value: BackupStep) {
        _progress.value = value
    }

    private suspend fun <T> operation(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                block()
            } finally {
                _progress.value = null
            }
        }
    }

    /** File errors (SAF providers throw several kinds) become [BackupException.FileProblem]. */
    private inline fun <T> fileOp(block: () -> T): T = try {
        block()
    } catch (e: BackupException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw BackupException.FileProblem(e)
    } catch (e: SecurityException) {
        throw BackupException.FileProblem(e)
    } catch (e: IllegalArgumentException) {
        throw BackupException.FileProblem(e)
    } catch (e: IllegalStateException) {
        throw BackupException.FileProblem(e)
    }

    companion object {
        private const val TAG = "WingmanBackup"
        private const val MAGIC_PEEK = 4

        /**
         * No real backup comes near this: a thousand tasks with their history is well under 1 MB, and the action
         * log (at most 1,000 rows) adds a couple of MB at most. Parsing takes several times the file size in memory.
         */
        const val MAX_BYTES = 8 * 1024 * 1024

        const val MIME_ENCRYPTED = "application/octet-stream"
        const val MIME_PLAIN = "application/json"

        /** For `CreateDocument`: "wingman-backup-2026-10-08.wgmx" (encrypted) or ".json". */
        fun suggestedFileName(encrypted: Boolean, today: LocalDate): String =
            "wingman-backup-$today.${if (encrypted) "wgmx" else "json"}"
    }
}
