package com.wingman.app.ai

import kotlinx.coroutines.currentCoroutineContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [LlmEngine] on the phone: Gemma 4 E2B through LiteRT-LM, via [ModelManager] (lazy load, GPU→CPU fallback,
 * timeout, cancelProcess on cancellation). Each reply, and each failure, is also added to the caller's
 * [RawOutputCapture] for the action log. Also the [AudioEngine] for voice input (v2), on the same engine.
 */
@Singleton
class LiteRtEngine @Inject constructor(
    private val manager: ModelManager,
) : LlmEngine, AudioEngine {

    override suspend fun generate(prompt: Prompt): String = captured { manager.generate(prompt) }

    override suspend fun generateAudio(prompt: Prompt, wav: ByteArray): String =
        captured { manager.generateAudio(prompt, wav) }

    private suspend fun captured(call: suspend () -> String): String {
        val capture = currentCoroutineContext()[RawOutputCapture]
        val reply = try {
            call()
        } catch (e: Exception) {
            capture?.errors?.add(e.message ?: e.javaClass.simpleName)
            throw e
        }
        capture?.outputs?.add(reply)
        return reply
    }
}
