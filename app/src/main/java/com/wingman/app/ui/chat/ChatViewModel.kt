package com.wingman.app.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.wingman.app.ai.AiParser
import com.wingman.app.ai.AiSettings
import com.wingman.app.ai.ModelFiles
import com.wingman.app.ai.QueryFilter
import com.wingman.app.data.ActionLog
import com.wingman.app.ui.navigation.ChatRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Clock
import javax.inject.Inject

/**
 * Chat for the session: the [ChatController] lives as long as this ViewModel, so the conversation survives
 * rotation (it isn't persisted; the action log keeps the record). A message or question chip passed in the
 * route (from Home) is handled once.
 */
@HiltViewModel
class ChatViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    parser: AiParser,
    tasks: ChatTasks,
    actionLog: ActionLog,
    clock: Clock,
    private val modelFiles: ModelFiles,
    private val settings: AiSettings,
) : ViewModel() {

    private val controller = ChatController(viewModelScope, parser, tasks, actionLog, clock)

    val state: StateFlow<ChatState> = controller.state
    val events: Flow<ChatEvent> = controller.events

    private val _aiReady = MutableStateFlow(readyNow())
    val aiReady: StateFlow<Boolean> = _aiReady.asStateFlow()

    init {
        // Once per screen, even if the ViewModel is recreated after process death.
        if (savedStateHandle.get<Boolean>(ROUTE_HANDLED) != true) {
            savedStateHandle[ROUTE_HANDLED] = true
            val route = savedStateHandle.toRoute<ChatRoute>()
            val filter = route.query?.let(QueryFilter::fromWire)
            when {
                filter != null -> controller.ask(route.message ?: "What's due?", filter)
                route.message != null && _aiReady.value -> controller.send(route.message)
            }
        }
    }

    private fun readyNow() = modelFiles.isImported() || settings.useFakeAi.value

    fun onResume() {
        _aiReady.value = readyNow()
        controller.onResume()
    }

    fun send(text: String) = controller.send(text)
    fun confirm(cardId: Long) = controller.confirm(cardId)
    fun cancel(cardId: Long) = controller.cancel(cardId)
    fun edit(cardId: Long) = controller.edit(cardId)
    fun onFormSaved(cardId: Long) = controller.onFormSaved(cardId)
    fun undo(completed: ChatEvent.Completed) = controller.undo(completed)

    private companion object {
        const val ROUTE_HANDLED = "chat_route_handled"
    }
}
