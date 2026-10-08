package com.wingman.app.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.ai.AiSettings
import com.wingman.app.ai.ImportState
import com.wingman.app.ai.ModelCheck
import com.wingman.app.ai.ModelFiles
import com.wingman.app.ai.ModelImporter
import com.wingman.app.ai.ModelSpec
import com.wingman.app.ai.embed.EmbeddingManager
import com.wingman.app.ai.embed.EmbeddingState
import com.wingman.app.ai.gb
import com.wingman.app.reminders.BriefSettings
import com.wingman.app.reminders.ReminderPermissions
import com.wingman.app.security.AppLock
import com.wingman.app.security.LockAvailability
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import javax.inject.Inject

/** One known model in Settings. [size] is "2.4 GB" when it's on the phone. */
data class ModelRowUi(
    val spec: ModelSpec,
    val present: Boolean,
    val active: Boolean,
    val size: String? = null,
    val check: ModelCheck = ModelCheck.UNKNOWN,
)

data class ModelUi(
    val rows: List<ModelRowUi>,
    /** v3's EmbeddingGemma ("Search by meaning"); never "in use" like the chat models. */
    val embedding: ModelRowUi? = null,
    val import: ImportState = ImportState.Idle(),
) {
    val anyPresent: Boolean get() = rows.any { it.present }
}

/** The import itself lives in [ModelImporter] (a singleton), so it carries on across rotation. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val modelFiles: ModelFiles,
    private val importer: ModelImporter,
    private val settings: AiSettings,
    private val brief: BriefSettings,
    private val permissions: ReminderPermissions,
    val appLock: AppLock,
    private val embeddings: EmbeddingManager,
) : ViewModel() {

    private val resumeTick = MutableStateFlow(0)

    val model: StateFlow<ModelUi> = combine(importer.state, resumeTick) { import, _ -> read(import) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), read(importer.state.value))

    private fun read(import: ImportState): ModelUi {
        val active = modelFiles.activeSpec
        return ModelUi(
            rows = ModelFiles.KNOWN.map { spec ->
                val present = modelFiles.isPresent(spec)
                ModelRowUi(
                    spec = spec,
                    present = present,
                    active = spec == active,
                    size = if (present) gb(modelFiles.fileFor(spec).length()) else null,
                    check = settings.modelCheck(spec),
                )
            },
            embedding = ModelFiles.EMBEDDING.let { spec ->
                val present = modelFiles.isPresent(spec)
                ModelRowUi(
                    spec = spec,
                    present = present,
                    active = false,
                    size = if (present) gb(modelFiles.fileFor(spec).length()) else null,
                    check = settings.modelCheck(spec),
                )
            },
            import = import,
        )
    }

    /** The embedding engine's state, for "Switched off after a crash" and Reset. */
    val embeddingState: StateFlow<EmbeddingState> = embeddings.state

    fun resetEmbedding() = embeddings.resetCrashGuard()

    fun onResume() {
        resumeTick.update { it + 1 }
        _notificationsOn.value = permissions.notificationsEnabled()
        _lockAvailability.value = appLock.availability()
    }

    // Morning brief (v2).
    val briefEnabled: StateFlow<Boolean> = brief.enabled
    val briefTime: StateFlow<LocalTime> = brief.time
    fun setBriefEnabled(on: Boolean) = brief.setEnabled(on)
    fun setBriefTime(time: LocalTime) = brief.setTime(time)

    private val _notificationsOn = MutableStateFlow(permissions.notificationsEnabled())

    /** The brief (and reminders) need notifications; Settings says so when they're off. */
    val notificationsOn: StateFlow<Boolean> = _notificationsOn.asStateFlow()
    fun notificationSettingsIntent() = permissions.notificationSettingsIntent()

    // App lock (v2): turning it on or off needs the user's fingerprint or PIN first (the screen does that).
    val lockEnabled: StateFlow<Boolean> = appLock.enabled
    private val _lockAvailability = MutableStateFlow(appLock.availability())
    val lockAvailability: StateFlow<LockAvailability> = _lockAvailability.asStateFlow()

    fun import(uri: Uri) = importer.start(uri)
    fun cancelImport() = importer.cancel()
    fun useAnyway() = importer.useAnyway()
    fun discard() = importer.discard()
    fun remove(spec: ModelSpec) = importer.remove(spec)
    fun activate(spec: ModelSpec) = importer.activate(spec)
}
