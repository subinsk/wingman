package com.wingman.app.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import com.wingman.app.backup.BackupException
import com.wingman.app.backup.BackupManager
import com.wingman.app.backup.BackupStep
import com.wingman.app.backup.LoadedBackup
import com.wingman.app.data.RestoreMode
import com.wingman.app.ui.AppScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** Where the backup flow is. The screen shows a dialog or a status line for each. */
sealed interface BackupUi {
    data object Idle : BackupUi

    /** The export dialog (passphrase twice, or plain). */
    data object ChoosingExport : BackupUi

    /** Exporting or restoring; [step] from [BackupManager.progress]. */
    data class Working(val what: String) : BackupUi

    /** The picked backup is locked: ask for its passphrase ([error] after a wrong one). */
    data class NeedsPassphrase(val uri: Uri, val error: String? = null) : BackupUi

    /** Read and checked: Merge or Replace. */
    data class ConfirmRestore(val backup: LoadedBackup, val description: String) : BackupUi

    /** Replace, second confirmation. */
    data class ConfirmReplace(val backup: LoadedBackup) : BackupUi

    data class Done(val message: String) : BackupUi

    data class Failed(val message: String) : BackupUi
}

/** What the export dialog chose, kept until the file picker returns a place to write. */
private class PendingExport(val passphrase: CharArray?, val includeLog: Boolean)

/**
 * Settings → Backup & restore (v2's [BackupManager]). Writing and restoring run in the app scope, so leaving
 * Settings can't cut a restore off half-way; results come back here. Passphrases are char arrays, wiped after use.
 */
@HiltViewModel
class BackupViewModel @Inject constructor(
    private val backups: BackupManager,
    private val appScope: AppScope,
    private val clock: Clock,
) : ViewModel() {

    private val _ui = MutableStateFlow<BackupUi>(BackupUi.Idle)
    val ui: StateFlow<BackupUi> = _ui.asStateFlow()

    val progress: StateFlow<BackupStep?> = backups.progress

    private var pending: PendingExport? = null

    fun startExport() {
        _ui.value = BackupUi.ChoosingExport
    }

    /** From the export dialog; returns the file name to suggest to the picker. */
    fun chooseExport(passphrase: CharArray?, includeLog: Boolean): String {
        pending?.passphrase?.fill(' ')
        pending = PendingExport(passphrase, includeLog)
        _ui.value = BackupUi.Idle
        val today = LocalDate.now(clock.withZone(ZoneId.systemDefault()))
        return BackupManager.suggestedFileName(encrypted = passphrase != null, today = today)
    }

    val exportMime: String
        get() = if (pending?.passphrase != null) BackupManager.MIME_ENCRYPTED else BackupManager.MIME_PLAIN

    /** The picker's answer; null (cancelled) just drops the pending export. */
    fun exportTo(uri: Uri?) {
        val request = pending ?: return
        pending = null
        if (uri == null) {
            request.passphrase?.fill(' ')
            return
        }
        _ui.value = BackupUi.Working(if (request.passphrase != null) "Encrypting your backup…" else "Saving your backup…")
        appScope.launch {
            _ui.value = try {
                BackupUi.Done(exportSummary(backups.export(uri, request.passphrase, request.includeLog)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupUi.Failed(e.shownMessage())
            } finally {
                request.passphrase?.fill(' ')
            }
        }
    }

    /** A backup file was picked to restore. */
    fun restoreFrom(uri: Uri?) {
        if (uri == null) return
        _ui.value = BackupUi.Working("Reading the backup…")
        appScope.launch {
            try {
                if (backups.isEncrypted(uri)) _ui.value = BackupUi.NeedsPassphrase(uri) else load(uri, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = BackupUi.Failed(e.shownMessage())
            }
        }
    }

    fun unlockBackup(uri: Uri, passphrase: CharArray) {
        _ui.value = BackupUi.Working("Unlocking the backup…")
        appScope.launch {
            try {
                load(uri, passphrase)
            } finally {
                passphrase.fill(' ')
            }
        }
    }

    private suspend fun load(uri: Uri, passphrase: CharArray?) {
        _ui.value = try {
            val loaded = backups.load(uri, passphrase)
            val zone = ZoneId.systemDefault()
            BackupUi.ConfirmRestore(loaded, backupDescription(loaded.info.tasks, loaded.info.exportedAt, clock.instant(), zone))
        } catch (e: BackupException.WrongPassphrase) {
            BackupUi.NeedsPassphrase(uri, e.message)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackupUi.Failed(e.shownMessage())
        }
    }

    fun askReplace(backup: LoadedBackup) {
        _ui.value = BackupUi.ConfirmReplace(backup)
    }

    fun apply(backup: LoadedBackup, mode: RestoreMode) {
        _ui.value = BackupUi.Working(if (mode == RestoreMode.MERGE) "Adding what's missing…" else "Replacing your tasks…")
        appScope.launch {
            _ui.value = try {
                BackupUi.Done(restoreSummary(backups.apply(backup, mode)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupUi.Failed(e.shownMessage())
            }
        }
    }

    fun dismiss() {
        if (_ui.value !is BackupUi.Working) _ui.value = BackupUi.Idle
    }

    override fun onCleared() {
        pending?.passphrase?.fill(' ')
        pending = null
    }

    private fun Throwable.shownMessage(): String =
        if (this is BackupException) message.orEmpty() else "That didn't work: ${message ?: javaClass.simpleName}."
}
