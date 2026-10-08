package com.wingman.app.ui.chat

import com.wingman.app.ai.AiUnavailableException
import com.wingman.app.ai.AudioUnsupportedException
import com.wingman.app.ai.BackgroundedException
import com.wingman.app.ai.EngineStuckException
import com.wingman.app.ai.ModelTimeoutException
import com.wingman.app.voice.MicPermissionException
import com.wingman.app.voice.NoSpeechException
import com.wingman.app.voice.VoiceRecordException

/** The voice input's states, for the bar that replaces the input bar while it runs. Plain Kotlin, unit tested. */
sealed interface VoiceState {
    data object Idle : VoiceState

    /** The mic is open: a level meter and the time so far, tap to stop. */
    data object Listening : VoiceState

    /** The clip is with the model: "Transcribing…". */
    data object Transcribing : VoiceState
}

/** Why voice didn't produce a message, and what to offer. */
data class VoiceFailure(
    val message: String,
    /** The microphone permission is missing: show the card that asks (or opens settings). */
    val needsPermission: Boolean = false,
    /** Worth another go straight away (a timeout, nothing heard). */
    val retry: Boolean = false,
)

const val NO_SPEECH_TEXT = "I didn't catch anything. Try again a little closer to the mic."
const val VOICE_TIMEOUT_TEXT = "That took too long to make out. Try again, or type it?"
const val MIC_PERMISSION_TEXT = "I need the microphone to listen. Your voice stays on the phone; I only turn it into text."

/** What to tell the user for a voice error. Cancellation is never passed here. */
fun voiceFailure(error: Throwable): VoiceFailure = when (error) {
    is MicPermissionException -> VoiceFailure(MIC_PERMISSION_TEXT, needsPermission = true)
    is NoSpeechException -> VoiceFailure(NO_SPEECH_TEXT, retry = true)
    is ModelTimeoutException -> VoiceFailure(VOICE_TIMEOUT_TEXT, retry = true)
    is AudioUnsupportedException, is BackgroundedException, is EngineStuckException ->
        VoiceFailure(error.message ?: "Voice isn't available right now.")
    is AiUnavailableException -> VoiceFailure(
        "Voice isn't working right now: ${error.message.orEmpty().trimEnd('.').replaceFirstChar { it.lowercase() }}. Type it instead?",
    )
    is VoiceRecordException -> VoiceFailure(error.message ?: "The microphone didn't start. Try again?", retry = true)
    else -> VoiceFailure("Something went wrong with the recording. Try again, or type it?", retry = true)
}

/** "0:04" for the recording timer. */
fun clipTime(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0) / 1000).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
