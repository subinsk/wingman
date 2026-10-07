package com.wingman.app.ai

import kotlinx.coroutines.currentCoroutineContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [LlmEngine] on the phone: Gemma 4 E2B through LiteRT-LM, via [ModelManager] (lazy load, GPU→CPU fallback,
 * timeout, cancelProcess on cancellation). Each reply, and each failure, is also added to the caller's
 * [RawOutputCapture] for the action log.
 */
@Singleton
class LiteRtEngine @Inject constructor(
    private val manager: ModelManager,
) : LlmEngine {

    override suspend fun generate(prompt: Prompt): String {
        val capture = currentCoroutineContext()[RawOutputCapture]
        val reply = try {
            manager.generate(prompt)
        } catch (e: Exception) {
            capture?.errors?.add(e.message ?: e.javaClass.simpleName)
            throw e
        }
        capture?.outputs?.add(reply)
        return reply
    }
}
