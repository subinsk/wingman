package com.wingman.app.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.wingman.app.ai.AiParser
import com.wingman.app.ai.AiSettings
import com.wingman.app.ai.ModelFiles
import com.wingman.app.ai.ModelManager
import com.wingman.app.ai.QueryFilter
import com.wingman.app.ai.chat.ChatEngine
import com.wingman.app.ai.embed.MemoryAnswerer
import com.wingman.app.data.ActionLog
import com.wingman.app.ui.components.ModelStatus
import com.wingman.app.ui.components.modelStatus
import com.wingman.app.ui.navigation.ChatRoute
import com.wingman.app.voice.NoSpeechException
import com.wingman.app.voice.VoiceParser
import com.wingman.app.voice.VoiceRecorder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
    modelManager: ModelManager,
    private val recorder: VoiceRecorder,
    private val voiceParser: VoiceParser,
    memoryAnswerer: MemoryAnswerer,
    private val chatEngine: ChatEngine,
) : ViewModel() {

    // "When did I last…" goes to v3's history answerer instead of the model.
    private val memory = object : MemoryHook {
        override fun isHistoryQuestion(message: String) = memoryAnswerer.isHistoryQuestion(message)
        override suspend fun answer(message: String) = memoryAnswerer.answer(message)
    }

    // General chat: ordinary questions go to the chat model (routed per message, or all with "Just chat").
    private val controller = ChatController(viewModelScope, parser, tasks, actionLog, clock, memory = memory, chat = chatEngine)

    val state: StateFlow<ChatState> = controller.state
    val events: Flow<ChatEvent> = controller.events

    /** "Waking up Wingman…" while the model loads, the stuck notice when the engine is lost. */
    val modelStatus: StateFlow<ModelStatus> = modelManager.state.map(::modelStatus)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelStatus.QUIET)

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
                // History questions need no model (Home's "When did I last pay electricity?").
                route.message != null && (_aiReady.value || memory.isHistoryQuestion(route.message)) ->
                    controller.send(route.message)
            }
        }
    }

    private fun readyNow() = modelFiles.isImported() || settings.useFakeAi.value

    fun onResume() {
        _aiReady.value = readyNow()
        controller.onResume()
    }

    fun send(text: String, fromVoice: Boolean = false) = controller.send(text, fromVoice)

    // Voice input (v2): record → transcribe → the transcript goes into the input bar to check (Gemma's audio mishears
    // near-misses like "pay"/"paid", which flips a completion into a new task), and the user sends it.

    private val _transcripts = Channel<String>(Channel.CONFLATED)

    /** A finished transcript, for the input bar (never sent by itself). */
    val transcripts: Flow<String> = _transcripts.receiveAsFlow()

    private val _voice = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val voice: StateFlow<VoiceState> = _voice.asStateFlow()

    private val _voiceFailure = MutableStateFlow<VoiceFailure?>(null)

    /** Why the last voice note didn't become a message (shown as a Wingman bubble with what to do). */
    val voiceFailure: StateFlow<VoiceFailure?> = _voiceFailure.asStateFlow()

    /** 0..1, for the level meter while listening. */
    val voiceLevel: StateFlow<Float> = recorder.level
    val voiceElapsed: StateFlow<Long> = recorder.elapsedMs

    private var voiceJob: Job? = null

    fun micPermitted(): Boolean = recorder.hasPermission()

    /**
     * Opens the mic. It stops by itself after a pause once speech was heard, after 8 s of nothing, or at 30 s;
     * [stopVoice] ends it early and keeps what was said; [cancelVoice] (leaving the screen) throws it away.
     */
    fun startVoice() {
        if (voiceJob?.isActive == true || state.value.busy) return
        _voiceFailure.value = null
        voiceJob = viewModelScope.launch {
            try {
                _voice.value = VoiceState.Listening
                val clip = recorder.record()
                if (!clip.heardSpeech) throw NoSpeechException()
                _voice.value = VoiceState.Transcribing
                val transcript = voiceParser.transcribe(clip.wav)
                _voice.value = VoiceState.Idle
                _transcripts.send(transcript)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _voiceFailure.value = voiceFailure(e)
            } finally {
                _voice.value = VoiceState.Idle
            }
        }
    }

    fun stopVoice() = recorder.stop()

    fun cancelVoice() {
        voiceJob?.cancel()
        voiceJob = null
    }

    fun showVoiceFailure(failure: VoiceFailure) {
        _voiceFailure.value = failure
    }

    fun dismissVoiceFailure() {
        _voiceFailure.value = null
    }
    fun retry(itemId: Long) = controller.retry(itemId)
    fun stop() = controller.stop()
    fun newChat() = controller.newChat()
    fun setJustChat(on: Boolean) = controller.setJustChat(on)
    fun askAsChat(itemId: Long) = controller.askAsChat(itemId)
    fun makeTask(itemId: Long) = controller.makeTask(itemId)

    override fun onCleared() {
        // The chat history goes with the screen; free the model's chat conversation too.
        chatEngine.release()
    }
    fun confirm(cardId: Long) = controller.confirm(cardId)
    fun cancel(cardId: Long) = controller.cancel(cardId)
    fun edit(cardId: Long) = controller.edit(cardId)
    fun onFormSaved(cardId: Long) = controller.onFormSaved(cardId)
    suspend fun undo(completed: ChatEvent.Completed): Boolean = controller.undo(completed)

    private companion object {
        const val ROUTE_HANDLED = "chat_route_handled"
    }
}
