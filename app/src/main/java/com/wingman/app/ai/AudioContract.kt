package com.wingman.app.ai

// Additive to AiContract.kt (v2 voice input): audio in, text out. Plain Kotlin, no Android imports.

/** Audio + text in, text out, on the same model and thread as [LlmEngine]. Tests use a fake. */
interface AudioEngine {
    /**
     * One fresh conversation: [prompt]'s system turn, then a user turn of the audio followed by [prompt]'s user
     * text. [wav] is a complete WAV file (16 kHz mono PCM16, at most 30 s). Throws [AudioUnsupportedException]
     * when the loaded model has no audio encoder, and like [LlmEngine.generate] otherwise.
     */
    suspend fun generateAudio(prompt: Prompt, wav: ByteArray): String
}

/** The model in use can't take audio (no audio encoder in the file, or the engine was started without one). */
class AudioUnsupportedException : AiUnavailableException(AUDIO_UNSUPPORTED_MESSAGE)

const val AUDIO_UNSUPPORTED_MESSAGE = "this model can't listen. Voice needs Gemma 4 E2B or E4B"
