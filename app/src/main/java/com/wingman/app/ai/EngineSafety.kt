package com.wingman.app.ai

import kotlinx.coroutines.CancellationException
import java.util.Locale

// Plain-Kotlin rules ModelManager runs on, kept apart so they're unit tested.

/** The model can't be used right now; [message] is plain enough to show. */
open class AiUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A reply took longer than its backend's limit (and was cancelled with `cancelProcess()`). */
class ModelTimeoutException(message: String) : AiUnavailableException(message)

/** The app went to the background mid-reply, so the reply was stopped (the model never runs in the background). */
class BackgroundedException : AiUnavailableException(BACKGROUNDED_MESSAGE)

/** A native call didn't come back even after `cancelProcess()`; the engine is abandoned until the app restarts. */
class EngineStuckException : AiUnavailableException(STUCK_MESSAGE)

const val BACKGROUNDED_MESSAGE = "Wingman went to the background, so I stopped"
const val STUCK_MESSAGE = "the AI got stuck. Restart Wingman to use it again"

/** Longest message the parser takes. The prompt is about 2,200 tokens of a 4,096-token budget; this keeps a long
 * paste from overflowing it (and from being mistaken for a GPU failure). */
const val MAX_INPUT_CHARS = 500

/**
 * Whether a failed GPU reply should make the engine fall back to the CPU: a timeout, or a native error that isn't
 * about the input (a message too long for the context window fails the same way on any backend). Our own
 * "can't run" reasons and cancellation never count.
 */
fun isGpuBackendFailure(e: Throwable, isNative: (Throwable) -> Boolean = ::isLiteRtNativeError): Boolean = when {
    e is ModelTimeoutException -> true
    e is AiUnavailableException || e is CancellationException -> false
    isNative(e) -> !looksLikeInputError(e.message)
    else -> false
}

/**
 * LiteRT-LM's native failure (`LiteRtLmJniException`), matched by name: the AAR is Java 21 bytecode, which the JDK 17
 * unit tests can't load, so the rules above never touch the class itself.
 */
fun isLiteRtNativeError(e: Throwable): Boolean = e.javaClass.name == "com.google.ai.edge.litertlm.LiteRtLmJniException"

/** A native error that says the input didn't fit ("too many tokens", "exceeds max_num_tokens", …). */
fun looksLikeInputError(message: String?): Boolean {
    val m = message?.lowercase(Locale.ROOT) ?: return false
    val aboutSize = listOf("token", "context", "sequence", "input").any { it in m }
    val tooBig = listOf("too long", "too many", "exceed", "larger than", "greater than", "out of range", "overflow")
        .any { it in m }
    return (aboutSize && tooBig) || "max_num_tokens" in m || "maxnumtokens" in m
}

/** One process exit as Android reports it (`ApplicationExitInfo`): its pid and reason code. */
data class ExitRecord(val pid: Int, val reason: Int)

/**
 * The GPU crash rule: a model's GPU is only switched off when the process that was doing native GPU work
 * ([trialPid]) is reported to have ended in a crash ([crashReasons]: Android's REASON_CRASH and
 * REASON_CRASH_NATIVE). Being killed for memory, swiped away, reinstalled or anything else doesn't count.
 */
fun crashedDuringGpuTrial(trialPid: Int, exits: List<ExitRecord>, crashReasons: Set<Int>): Boolean =
    trialPid > 0 && exits.any { it.pid == trialPid && it.reason in crashReasons }

/**
 * A native call that another thread may cancel while it runs, then closed exactly once. `cancelProcess()` and
 * `close()` take the same lock, so a cancel can never reach a conversation that is being (or has been) freed.
 * After [cancel], [attach] refuses, so the call is skipped instead of started.
 */
class GuardedCall<T : Any>(
    private val cancelNative: (T) -> Unit,
    private val closeNative: (T) -> Unit,
) {
    private val lock = Any()
    private var target: T? = null
    private var closed = false

    @Volatile
    var cancelled: Boolean = false
        private set

    /** Why it was cancelled, when it was the app going to the background. */
    @Volatile
    var backgrounded: Boolean = false
        private set

    /** Hands over the live object. False (and [target] is closed at once) if the call was already cancelled. */
    fun attach(value: T): Boolean = synchronized(lock) {
        if (cancelled || closed) {
            runCatching { closeNative(value) }
            closed = true
            return false
        }
        target = value
        true
    }

    fun cancel(background: Boolean = false) = synchronized(lock) {
        if (background) backgrounded = true
        cancelled = true
        val live = target
        if (live != null && !closed) runCatching { cancelNative(live) }
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            target?.let { runCatching { closeNative(it) } }
            target = null
        }
    }
}
