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
import com.wingman.app.ai.gb
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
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
            import = import,
        )
    }

    fun onResume() = resumeTick.update { it + 1 }

    fun import(uri: Uri) = importer.start(uri)
    fun cancelImport() = importer.cancel()
    fun useAnyway() = importer.useAnyway()
    fun discard() = importer.discard()
    fun remove(spec: ModelSpec) = importer.remove(spec)
    fun activate(spec: ModelSpec) = importer.activate(spec)
}
