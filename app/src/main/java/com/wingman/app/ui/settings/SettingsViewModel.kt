package com.wingman.app.ui.settings

import androidx.lifecycle.ViewModel
import com.wingman.app.ai.ModelFiles
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val modelFiles: ModelFiles,
) : ViewModel() {

    private val _modelImported = MutableStateFlow(modelFiles.isImported())
    val modelImported: StateFlow<Boolean> = _modelImported.asStateFlow()

    fun onResume() {
        _modelImported.value = modelFiles.isImported()
    }
}
