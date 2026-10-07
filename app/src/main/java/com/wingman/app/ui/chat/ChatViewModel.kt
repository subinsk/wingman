package com.wingman.app.ui.chat

import androidx.lifecycle.ViewModel
import com.wingman.app.ai.ModelFiles
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/** M0 only knows whether a model exists. M4 adds the parse → confirm → save flow. */
@HiltViewModel
class ChatViewModel @Inject constructor(
    private val modelFiles: ModelFiles,
) : ViewModel() {

    private val _aiReady = MutableStateFlow(modelFiles.isImported())
    val aiReady: StateFlow<Boolean> = _aiReady.asStateFlow()

    fun onResume() {
        _aiReady.value = modelFiles.isImported()
    }
}
