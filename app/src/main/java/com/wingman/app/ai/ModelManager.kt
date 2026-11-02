package com.wingman.app.ai

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.SamplerConfig
import com.wingman.app.ai.chat.CHAT_MAX_OUTPUT_TOKENS
import com.wingman.app.ai.chat.CHAT_TEMPERATURE
import com.wingman.app.ai.chat.CHAT_TOP_K
import com.wingman.app.ai.chat.CHAT_TOP_P
import com.wingman.app.ai.chat.ChatEnd
import com.wingman.app.ai.chat.ChatReply
import com.wingman.app.ai.chat.ChatRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class AiBackend { GPU, CPU }

sealed interface EngineState {
    data object NotLoaded : EngineState
    data class Loading(val backend: AiBackend) : EngineState
    data class Ready(val backend: AiBackend) : EngineState
    data class Failed(val reason: String) : EngineState

    /** A native call never came back; the engine is abandoned until the app restarts. */
    data object Stuck : EngineState
}

/** Numbers for the Debug screen. Times in milliseconds; memory is the whole process's PSS. */
data class EngineStats(
    /** The model loaded (or last loaded): "Gemma 4 E2B · 2.4 GB". */
    val model: String? = null,
    val loadMs: Map<AiBackend, Long> = emptyMap(),
    /** The first reply after a load (includes compiling GPU programs on a cold cache). */
    val firstResponseMs: Map<AiBackend, Long> = emptyMap(),
    val lastResponseMs: Map<AiBackend, Long> = emptyMap(),
    val pssKb: Long? = null,
    val lastRawOutput: String? = null,
    /** "2180 in at 310 tok/s, 46 out at 8.1 tok/s" from LiteRT-LM's benchmark info, when it has one. */
    val lastSpeed: String? = null,
    /** Why the GPU isn't in use, when it was tried and failed. */
    val gpuNote: String? = null,
    /** Whether the loaded engine has the audio encoder (voice input); null before a load. */
    val audio: Boolean? = null,
)

/** One model call: text only (the parser), or a voice clip plus text (v2 voice input). */
private sealed interface Turn {
    val prompt: Prompt

    data class Text(override val prompt: Prompt) : Turn

    class Audio(override val prompt: Prompt, val wav: ByteArray) : Turn
}

/**
 * Owns the one LiteRT-LM [Engine] for the active model. Everything native runs on one dedicated thread, so loads,
 * replies and closes never overlap; public calls hop off the main thread first.
 *
 * - Loaded lazily (first message, or Debug → Load now), GPU first, CPU if the GPU won't start, or a GPU reply
 *   times out or fails natively (that reply is retried on the CPU; [isGpuBackendFailure]). A model whose GPU run
 *   *crashed* the app (Android's exit reason for that pid, [crashedDuringGpuTrial]) loads on the CPU from then on,
 *   until Debug → Reset GPU.
 * - Kept warm while the app is in the foreground, released [IDLE_RELEASE_MS] after it goes to the background
 *   ([ProcessLifecycleOwner]). Never used in the background: going there cancels a reply in progress, and
 *   [generate] refuses.
 * - One fresh conversation per call (system prompt from the [Prompt]), greedy sampling, thinking off, at most
 *   [MAX_OUTPUT_TOKENS] out. The next conversation is created ahead of time with the system prompt prefilled.
 * - Voice ([generateAudio]): the engine is created with `audioBackend = Backend.CPU()` when the model file has an
 *   audio encoder (`ModelInfo`; E2B and E4B do). Same thread, lock, timeouts, cancel and background rules as text.
 * - General chat ([chat]): one persistent multi-turn conversation, streamed, with its own sampler; same thread, lock,
 *   timeouts, cancel and background rules. A parse or a clip closes it (one conversation at a time) and the next chat
 *   message rebuilds it from the history it carries.
 * - Cancelling the caller calls `cancelProcess()` ([GuardedCall], so it can't race the conversation's close); a
 *   reply over the backend's timeout is cancelled the same way. If native code still doesn't return, the engine is
 *   abandoned ([EngineState.Stuck]) instead of blocking every later call.
 */
@Singleton
class ModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: ModelFiles,
    private val settings: AiSettings,
    private val pipeline: Provider<ParsePipeline>,
    private val clock: Clock,
) {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "litertlm").apply { isDaemon = true }
    }
    private val llmDispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.w(TAG, "Background model work failed", e) },
    )

    /** Guards load, generate and unload so they never interleave. */
    private val lock = Mutex()

    // Touched only on the llm thread.
    private var engine: Engine? = null
    private var warm: Conversation? = null
    private var warmSystem: String? = null

    // General chat: the one persistent chat conversation, the request's conversation it holds
    // ([ChatRequest.conversationId]) and how many finished turns are in it. One conversation at a time: a parse or a
    // clip closes it, and the next chat message rebuilds it from the history it carries.
    private var chatConv: Conversation? = null
    private var chatConvId: Long = -1
    private var chatConvTurns: Int = -1

    /** The model whose GPU engine hasn't given a good reply yet (its first native calls may still crash). */
    @Volatile
    private var gpuUnproven: ModelSpec? = null

    /** The reply in progress, so going to the background can stop it. */
    @Volatile
    private var liveCall: GuardedCall<Conversation>? = null

    /** Set once a native call never returned: the llm thread is lost, nothing more is attempted. */
    @Volatile
    private var stuck = false

    // Touched only under [lock].
    private var backend: AiBackend? = null
    private var loadedSpec: ModelSpec? = null
    private var firstReplyPending = false
    private var gpuFailedThisRun = false

    /** Whether the loaded engine was created with an audio backend (the model has an audio encoder). */
    @Volatile
    private var audioReady = false

    private val _state = MutableStateFlow<EngineState>(EngineState.NotLoaded)
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _stats = MutableStateFlow(EngineStats())
    val stats: StateFlow<EngineStats> = _stats.asStateFlow()

    private var releaseJob: Job? = null

    /** The GPU crash check from the last run; loads wait for it. */
    private val crashCheck: Job = scope.launch(Dispatchers.IO) { checkLastGpuTrials() }

    init {
        scope.launch(Dispatchers.Main) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) {
                        releaseJob?.cancel()
                        releaseJob = null
                    }

                    override fun onStop(owner: LifecycleOwner) {
                        // Never in the background: stop a reply that's still going.
                        liveCall?.cancel(background = true)
                        releaseJob?.cancel()
                        releaseJob = scope.launch {
                            delay(IDLE_RELEASE_MS)
                            unload()
                        }
                    }
                },
            )
        }
    }

    private fun inForeground(): Boolean =
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    /** Loads the model if it isn't loaded yet. Returns the backend in use. */
    suspend fun load(): AiBackend = withContext(Dispatchers.IO) { lock.withLock { ensureLoaded() } }

    /** One model call in a fresh conversation. Throws [AiUnavailableException] when it can't run. */
    suspend fun generate(prompt: Prompt): String = reply(Turn.Text(prompt))

    /**
     * One model call with a voice clip: [wav] (a complete 16 kHz mono WAV, at most 30 s) then [prompt]'s user text,
     * in a fresh conversation with [prompt]'s system turn. Throws [AudioUnsupportedException] when the model has
     * no audio encoder, otherwise like [generate].
     */
    suspend fun generateAudio(prompt: Prompt, wav: ByteArray): String = reply(Turn.Audio(prompt, wav))

    private suspend fun reply(turn: Turn): String = withContext(Dispatchers.IO) {
        lock.withLock {
            val used = ensureLoaded()
            if (turn is Turn.Audio && !audioReady) throw AudioUnsupportedException()
            try {
                replyOn(used, turn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A native error on a clip may be about the audio itself, so only a timeout moves voice to the CPU.
                val gpuFailed = if (turn is Turn.Audio) e is ModelTimeoutException else isGpuBackendFailure(e)
                if (used != AiBackend.GPU || !gpuFailed || stuck) throw e
                // GPU failures (or a GPU too slow to answer) can show up at inference time, not only at init: retry
                // this call on the CPU, and stay there for the rest of the run.
                Log.w(TAG, "GPU reply failed; switching to CPU", e)
                gpuFailedThisRun = true
                _stats.update { it.copy(gpuNote = "GPU failed on a reply: ${e.message ?: e.javaClass.simpleName}") }
                closeEngine()
                val retry = ensureLoaded()
                if (turn is Turn.Audio && !audioReady) throw AudioUnsupportedException()
                replyOn(retry, turn)
            }
        }
    }

    // ---- General chat (additive; ai/chat) ----

    /**
     * One streamed reply in the persistent chat conversation. Same llm thread, lock, foreground rule, input cap,
     * [GuardedCall] cancel and stuck detection as [generate]; the chat sampler (temperature 0.7, top-p 0.95, at most
     * [CHAT_MAX_OUTPUT_TOKENS] out) instead of the parser's greedy one. The live conversation is reused while the
     * request's conversation id and turn count match; otherwise it's rebuilt from the request's system prompt and
     * history. Limits: the first token within the backend's limit (GPU 45 s, CPU 120 s, else [ModelTimeoutException]);
     * the whole reply within [CHAT_GPU_TOTAL_MS] / [CHAT_CPU_TOTAL_MS], after which it's stopped and what came so far
     * is returned as [ChatEnd.TIME_CAP]. A GPU that fails or times out before the first token moves the run to the CPU,
     * as for tasks. [onPartial] gets the text so far, on a native thread. Cancelling the caller (Stop) calls
     * `cancelProcess()`: cancelling a Flow wouldn't stop native generation, so the callback API is used.
     */
    suspend fun chat(request: ChatRequest, onPartial: (String) -> Unit): ChatReply = withContext(Dispatchers.IO) {
        if (request.message.length > MAX_INPUT_CHARS) throw AiUnavailableException("That message is too long for me.")
        lock.withLock {
            val used = ensureLoaded(prewarmParser = false)
            val streamed = AtomicBoolean(false)
            try {
                chatOn(used, request, onPartial, streamed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Only before any text: a half-streamed reply can't be quietly redone elsewhere.
                if (used != AiBackend.GPU || !isGpuBackendFailure(e) || stuck || streamed.get()) throw e
                Log.w(TAG, "GPU chat reply failed; switching to CPU", e)
                gpuFailedThisRun = true
                _stats.update { it.copy(gpuNote = "GPU failed on a reply: ${e.message ?: e.javaClass.simpleName}") }
                closeEngine()
                val retry = ensureLoaded(prewarmParser = false)
                chatOn(retry, request, onPartial, streamed)
            }
        }
    }

    /** Frees the chat conversation (a new chat, Chat closed). It runs after whatever is already on the llm thread. */
    fun releaseChat() {
        if (stuck) return
        executor.execute { closeChatConversation() }
    }

    /** Releases the engine (Debug → Unload, going to the background, removing a model). */
    suspend fun unload() {
        withUnloaded { }
    }

    /**
     * Runs [block] with the engine released and held released: no message can load a model until it's done. For
     * replacing, removing or switching model files, so a reload can't map a file that's about to change.
     */
    suspend fun <T> withUnloaded(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            if (backend != null || _state.value is EngineState.Failed) {
                closeEngine()
                if (!stuck) _state.value = EngineState.NotLoaded
            }
            refreshMemory()
            block()
        }
    }

    /** Debug → Force CPU. */
    suspend fun setForceCpu(value: Boolean) {
        settings.setForceCpu(value)
        if (!value) lock.withLock { gpuFailedThisRun = false }
        unload()
    }

    /** Debug → Reset GPU: the active model gets the GPU tried again (after a crash, or a failure this run). */
    suspend fun resetGpu() {
        files.activeSpec?.let { settings.setGpuBroken(it, false) }
        lock.withLock { gpuFailedThisRun = false }
        unload()
    }

    /** Re-reads the process PSS in the background (it walks /proc/self/smaps, slow with the model mapped). */
    fun refreshMemory() {
        scope.launch {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            _stats.update { it.copy(pssKb = info.totalPss.toLong()) }
        }
    }

    /** At start-up: did a previous run die *by crashing* while doing native GPU work? Then that model's GPU is off. */
    private fun checkLastGpuTrials() {
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val exits = runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, EXIT_HISTORY).map { ExitRecord(it.pid, it.reason) }
        }.getOrDefault(emptyList())
        ModelFiles.KNOWN.forEach { spec ->
            val pid = settings.gpuTrialPid(spec)
            if (pid == 0) return@forEach
            if (crashedDuringGpuTrial(pid, exits, CRASH_REASONS)) {
                Log.w(TAG, "${spec.label}: the app crashed during native GPU work last time; using the CPU")
                settings.setGpuBroken(spec, true)
            }
            settings.setGpuTrialPid(spec, 0)
        }
    }

    // ---- under [lock], off the main thread ----

    /** [prewarmParser]: after a load, prefill the parser's conversation (not for chat, which would only close it). */
    private suspend fun ensureLoaded(prewarmParser: Boolean = true): AiBackend {
        if (stuck) throw EngineStuckException()
        val spec = files.activeSpec
        val current = backend
        if (current != null && spec == loadedSpec) return current
        // The active model changed in Settings (or its file went): drop the old engine first.
        if (current != null) {
            closeEngine()
            if (stuck) throw EngineStuckException()
            _state.value = EngineState.NotLoaded
        }
        if (!inForeground()) throw BackgroundedException()
        if (spec == null) throw AiUnavailableException("The AI model isn't imported yet.")
        if (spec != loadedSpec) {
            val label = "${spec.label} · ${gb(files.fileFor(spec).length())}"
            _stats.value = EngineStats(model = label, pssKb = _stats.value.pssKb)
            loadedSpec = spec
        }
        crashCheck.join()
        val tryGpu = !settings.forceCpu.value && !settings.isGpuBroken(spec) && !gpuFailedThisRun
        // Not cancellable: a half-finished load would leave an engine nobody owns (and a second one next time).
        val loaded = try {
            withContext(NonCancellable) { start(spec, tryGpu) }
        } catch (e: Exception) {
            Log.e(TAG, "Model failed to load", e)
            val reason = e.message ?: e.javaClass.simpleName
            _state.value = EngineState.Failed(reason)
            throw AiUnavailableException("The AI model didn't load ($reason).", e)
        }
        backend = loaded
        firstReplyPending = true
        _state.value = EngineState.Ready(loaded)
        refreshMemory()
        if (prewarmParser) prewarm(systemPromptGuess())
        return loaded
    }

    private suspend fun start(spec: ModelSpec, tryGpu: Boolean): AiBackend =
        if (tryGpu) {
            try {
                startEngine(spec, AiBackend.GPU)
            } catch (e: Exception) {
                Log.w(TAG, "GPU engine failed to start; using CPU", e)
                gpuFailedThisRun = true
                _stats.update { it.copy(gpuNote = "GPU didn't start: ${e.message ?: e.javaClass.simpleName}") }
                startEngine(spec, AiBackend.CPU)
            }
        } else {
            startEngine(spec, AiBackend.CPU)
        }

    private suspend fun startEngine(spec: ModelSpec, target: AiBackend): AiBackend {
        _state.value = EngineState.Loading(target)
        val started = SystemClock.elapsedRealtime()
        withContext(llmDispatcher) {
            val gpu = target == AiBackend.GPU
            val path = files.fileFor(spec).absolutePath
            val audio = hasAudioEncoder(path)
            if (gpu) settings.setGpuTrialPid(spec, Process.myPid())
            try {
                val cache = files.cacheFor(spec).apply { mkdirs() }
                val created = Engine(
                    EngineConfig(
                        modelPath = path,
                        backend = if (gpu) Backend.GPU() else Backend.CPU(),
                        // Voice: the audio encoder must run on the CPU. It's loaded on demand, so a text-only
                        // session doesn't pay for it.
                        audioBackend = if (audio) Backend.CPU() else null,
                        maxNumTokens = MAX_NUM_TOKENS,
                        cacheDir = cache.absolutePath,
                    ),
                )
                // A failed initialize() leaves an engine that throws on close(); just drop it.
                created.initialize()
                engine = created
                audioReady = audio
                _stats.update { it.copy(audio = audio) }
            } finally {
                if (gpu) settings.setGpuTrialPid(spec, 0)
            }
        }
        gpuUnproven = spec.takeIf { target == AiBackend.GPU }
        val took = SystemClock.elapsedRealtime() - started
        _stats.update { it.copy(loadMs = it.loadMs + (target to took)) }
        Log.i(TAG, "Loaded ${spec.label} on $target in $took ms")
        return target
    }

    /**
     * On the llm thread: whether the model file has an audio encoder. A known release (E2B, E4B) that `ModelInfo`
     * can't read is assumed to have one, as both do.
     */
    private fun hasAudioEncoder(path: String): Boolean =
        runCatching { ModelInfo.from(path).use { it.inputModalities().audio } }
            .onFailure { Log.w(TAG, "Couldn't read the model's input modalities; assuming it has audio", it) }
            .getOrDefault(true)

    /** Closes the engine on the llm thread, waiting at most [CLOSE_TIMEOUT_MS]; a thread that's stuck is abandoned. */
    private suspend fun closeEngine() {
        backend = null
        audioReady = false
        if (stuck) return
        val done = CompletableDeferred<Unit>()
        executor.execute {
            try {
                closeChatConversation()
                warm?.let { runCatching { it.close() } }
                warm = null
                warmSystem = null
                engine?.let { runCatching { it.close() } }
                engine = null
            } finally {
                done.complete(Unit)
            }
        }
        val closed = withContext(NonCancellable) { withTimeoutOrNull(CLOSE_TIMEOUT_MS) { done.await() } }
        if (closed == null) markStuck("closing the engine didn't finish in ${CLOSE_TIMEOUT_MS / 1000} s")
    }

    private fun markStuck(why: String) {
        Log.e(TAG, "Engine stuck: $why")
        stuck = true
        backend = null
        _state.value = EngineState.Stuck
    }

    private suspend fun replyOn(used: AiBackend, turn: Turn): String {
        if (!inForeground()) throw BackgroundedException()
        val timeout = if (used == AiBackend.GPU) GPU_TIMEOUT_MS else CPU_TIMEOUT_MS
        val started = SystemClock.elapsedRealtime()
        val nativeDone = CompletableDeferred<Unit>()
        val reply = withTimeoutOrNull(timeout) { runConversation(turn, nativeDone) }
        if (reply == null) {
            // cancelProcess() was called; native code should come back promptly. If it doesn't, give up on it.
            val back = withContext(NonCancellable) { withTimeoutOrNull(STUCK_GRACE_MS) { nativeDone.await() } }
            if (back == null) {
                markStuck("a reply ignored cancelProcess() for ${STUCK_GRACE_MS / 1000} s")
                throw EngineStuckException()
            }
            throw ModelTimeoutException("the model took too long to answer (over ${timeout / 1000} s)")
        }
        val took = SystemClock.elapsedRealtime() - started
        _stats.update {
            it.copy(
                firstResponseMs = if (firstReplyPending) it.firstResponseMs + (used to took) else it.firstResponseMs,
                lastResponseMs = it.lastResponseMs + (used to took),
                lastRawOutput = reply,
            )
        }
        firstReplyPending = false
        refreshMemory()
        // After a clip, the transcript goes to the parser next: get its conversation ready.
        prewarm(if (turn is Turn.Audio) systemPromptGuess() else turn.prompt.system)
        return reply
    }

    /**
     * Runs one blocking `sendMessage` on the llm thread. Cancelling the caller (or the timeout, or going to the
     * background) calls `cancelProcess()` on the live conversation so native generation stops too. [nativeDone]
     * completes when the llm thread is free again.
     */
    private suspend fun runConversation(turn: Turn, nativeDone: CompletableDeferred<Unit>): String =
        suspendCancellableCoroutine { cont ->
            val call = GuardedCall<Conversation>(cancelNative = { it.cancelProcess() }, closeNative = { it.close() })
            val task = executor.submit {
                try {
                    if (call.cancelled) throw CancellationException("cancelled before it started")
                    liveCall = call
                    cont.resume(guardGpu { converse(turn, call) })
                } catch (e: Throwable) {
                    cont.resumeWithException(if (call.backgrounded) BackgroundedException() else e)
                } finally {
                    liveCall = null
                    call.close()
                    nativeDone.complete(Unit)
                }
            }
            cont.invokeOnCancellation {
                call.cancel()
                if (task.cancel(false)) nativeDone.complete(Unit) // never started
            }
        }

    /** On the llm thread: one fresh (or prewarmed) conversation, one reply. [call] closes it. */
    private fun converse(turn: Turn, call: GuardedCall<Conversation>): String {
        val current = engine ?: throw AiUnavailableException("The AI model isn't loaded.")
        val system = turn.prompt.system
        // One conversation at a time: a parse (or a clip) closes the chat's; the next chat message rebuilds it.
        closeChatConversation()
        val conversation = when (turn) {
            is Turn.Text -> takeWarm(system) ?: current.createConversation(conversationConfig(system))
            is Turn.Audio -> {
                // One conversation at a time: the prewarmed parser one goes, and is made again after the clip.
                dropWarm()
                current.createConversation(conversationConfig(system))
            }
        }
        // Cancelled meanwhile (timeout, background): don't start generating at all.
        if (!call.attach(conversation)) throw if (call.backgrounded) BackgroundedException() else CancellationException()
        val reply = when (turn) {
            is Turn.Text -> conversation.sendMessage(turn.prompt.user)
            // The clip first, then the instruction (the order the LiteRT-LM samples use).
            is Turn.Audio -> conversation.sendMessage(Contents.of(Content.AudioBytes(turn.wav), Content.Text(turn.prompt.user)))
        }.toString()
        if (call.backgrounded) throw BackgroundedException()
        gpuUnproven = null
        recordSpeed(conversation)
        return reply
    }

    /** Under [lock]: one chat reply on [used], with the first-token and overall limits. */
    private suspend fun chatOn(
        used: AiBackend,
        request: ChatRequest,
        onPartial: (String) -> Unit,
        streamed: AtomicBoolean,
    ): ChatReply {
        if (!inForeground()) throw BackgroundedException()
        val firstLimit = if (used == AiBackend.GPU) GPU_TIMEOUT_MS else CPU_TIMEOUT_MS
        val totalLimit = if (used == AiBackend.GPU) CHAT_GPU_TOTAL_MS else CHAT_CPU_TOTAL_MS
        val started = SystemClock.elapsedRealtime()
        val firstToken = CompletableDeferred<Unit>()
        val outcome = CompletableDeferred<ChatReply>()
        val nativeDone = CompletableDeferred<Unit>()
        // A reply that finished cleanly keeps its conversation for the next message; anything else closes it (a
        // stopped or failed reply leaves the conversation in a state we can't vouch for; the next one is rebuilt).
        val keep = AtomicBoolean(false)
        val call = GuardedCall<Conversation>(cancelNative = { it.cancelProcess() }, closeNative = { if (!keep.get()) it.close() })
        val task = executor.submit {
            try {
                if (call.cancelled) throw CancellationException("cancelled before it started")
                liveCall = call
                val reply = guardGpu { streamChat(request, call, firstToken, streamed, onPartial) }
                if (reply.end == ChatEnd.DONE) keep.set(true)
                outcome.complete(reply)
            } catch (e: Throwable) {
                outcome.completeExceptionally(if (call.backgrounded) BackgroundedException() else e)
            } finally {
                liveCall = null
                call.close()
                firstToken.complete(Unit)
                nativeDone.complete(Unit)
            }
        }
        try {
            if (withTimeoutOrNull(firstLimit) { firstToken.await() } == null) {
                stopNative(call, task, nativeDone)
                throw ModelTimeoutException("the model took too long to answer (over ${firstLimit / 1000} s)")
            }
            val left = (totalLimit - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(1)
            val reply = withTimeoutOrNull(left) { outcome.await() } ?: run {
                // Over the overall cap mid-reply: stop it and keep what came.
                stopNative(call, task, nativeDone)
                outcome.await().copy(end = ChatEnd.TIME_CAP)
            }
            val took = SystemClock.elapsedRealtime() - started
            _stats.update {
                it.copy(
                    firstResponseMs = if (firstReplyPending) it.firstResponseMs + (used to took) else it.firstResponseMs,
                    lastResponseMs = it.lastResponseMs + (used to took),
                )
            }
            firstReplyPending = false
            refreshMemory()
            return reply
        } catch (e: CancellationException) {
            // Stop, or the caller went away: cancelProcess() through the guard; a call that never started is dropped.
            call.cancel()
            if (task.cancel(false)) nativeDone.complete(Unit)
            throw e
        }
    }

    /** cancelProcess() on [call], then waits for native code to return; if it doesn't, the engine is abandoned. */
    private suspend fun stopNative(
        call: GuardedCall<Conversation>,
        task: java.util.concurrent.Future<*>,
        nativeDone: CompletableDeferred<Unit>,
    ) {
        call.cancel()
        if (task.cancel(false)) nativeDone.complete(Unit) // never started
        val back = withContext(NonCancellable) { withTimeoutOrNull(STUCK_GRACE_MS) { nativeDone.await() } }
        if (back == null) {
            markStuck("a chat reply ignored cancelProcess() for ${STUCK_GRACE_MS / 1000} s")
            throw EngineStuckException()
        }
    }

    /**
     * On the llm thread: the chat conversation (reused or rebuilt), one streamed reply through the callback API. The
     * llm thread waits for `onDone`/`onError`, so nothing else runs natively meanwhile. [call] closes the
     * conversation unless the reply finished cleanly (then it's kept in [chatConv] for the next message).
     */
    private fun streamChat(
        request: ChatRequest,
        call: GuardedCall<Conversation>,
        firstToken: CompletableDeferred<Unit>,
        streamed: AtomicBoolean,
        onPartial: (String) -> Unit,
    ): ChatReply {
        val current = engine ?: throw AiUnavailableException("The AI model isn't loaded.")
        dropWarm() // one conversation at a time
        val held = chatConv
        val reuse = held?.takeIf { chatConvId == request.conversationId && chatConvTurns == request.history.size }
        if (reuse == null) {
            closeChatConversation()
        } else {
            // Taken over by [call] for this reply; put back only if it finishes cleanly.
            chatConv = null
            chatConvId = -1
            chatConvTurns = -1
        }
        val conversation = reuse ?: current.createConversation(chatConfig(request))
        if (!call.attach(conversation)) throw if (call.backgrounded) BackgroundedException() else CancellationException()
        val text = AtomicReference("")
        val error = AtomicReference<Throwable?>(null)
        val done = CountDownLatch(1)
        conversation.sendMessageAsync(
            request.message,
            object : MessageCallback {
                override fun onMessage(message: Message) {
                    val piece = message.toString()
                    if (piece.isEmpty()) return
                    val soFar = text.updateAndGet { it + piece }
                    streamed.set(true)
                    firstToken.complete(Unit)
                    runCatching { onPartial(soFar) }.onFailure { Log.w(TAG, "Chat chunk handler failed", it) }
                }

                override fun onDone() = done.countDown()

                override fun onError(throwable: Throwable) {
                    error.set(throwable)
                    done.countDown()
                }
            },
        )
        done.await()
        val reply = text.get()
        if (call.backgrounded) {
            if (reply.isBlank()) throw BackgroundedException()
            return ChatReply(reply, ChatEnd.BACKGROUND)
        }
        // Stopped (Stop, a time limit): whatever came is the reply; the error is just the cancellation.
        if (call.cancelled) return ChatReply(reply, ChatEnd.STOPPED)
        error.get()?.let { throw it }
        gpuUnproven = null
        recordSpeed(conversation)
        chatConv = conversation
        chatConvId = request.conversationId
        chatConvTurns = request.history.size + 1
        return ChatReply(reply, ChatEnd.DONE, runCatching { conversation.getTokenCount() }.getOrNull())
    }

    /** On the llm thread: closes the chat conversation, if there is one. */
    private fun closeChatConversation() {
        chatConv?.let { runCatching { it.close() } }
        chatConv = null
        chatConvId = -1
        chatConvTurns = -1
    }

    private fun chatConfig(request: ChatRequest) = ConversationConfig(
        systemInstruction = Contents.of(request.system),
        initialMessages = request.history.flatMap { listOf(Message.user(it.user), Message.model(it.reply)) },
        // Some variety for conversation, unlike the parser's greedy sampler.
        samplerConfig = SamplerConfig(topK = CHAT_TOP_K, topP = CHAT_TOP_P, temperature = CHAT_TEMPERATURE),
        extraContext = mapOf("enable_thinking" to false),
        maxOutputToken = CHAT_MAX_OUTPUT_TOKENS,
    )

    /** Creates the next conversation now, so its system prompt is prefilled before the next message. */
    private fun prewarm(system: String?) {
        if (system.isNullOrEmpty()) return
        executor.execute {
            val current = engine ?: return@execute
            if (!inForeground() || (warm != null && warmSystem == system)) return@execute
            warm?.let { runCatching { it.close() } }
            warm = runCatching {
                guardGpu { current.createConversation(conversationConfig(system, prefill = true)) }
            }.onFailure { Log.w(TAG, "Prewarm failed", it) }.getOrNull()
            warmSystem = system.takeIf { warm != null }
        }
    }

    /**
     * On the llm thread: until a GPU engine has given one good reply, its native work runs with the model's
     * GPU trial pid recorded, so a driver crash that kills the process is recognised at the next start.
     */
    private inline fun <T> guardGpu(block: () -> T): T {
        val trial = gpuUnproven
        if (trial != null) settings.setGpuTrialPid(trial, Process.myPid())
        try {
            return block()
        } finally {
            if (trial != null) settings.setGpuTrialPid(trial, 0)
        }
    }

    /** On the llm thread: closes the prewarmed conversation, if there is one. */
    private fun dropWarm() {
        warm?.let { runCatching { it.close() } }
        warm = null
        warmSystem = null
    }

    /** On the llm thread: the prewarmed conversation if it was made for [system]. */
    private fun takeWarm(system: String): Conversation? {
        val ready = warm ?: return null
        warm = null
        val matches = warmSystem == system
        warmSystem = null
        if (!matches) {
            runCatching { ready.close() }
            return null
        }
        return ready
    }

    /** Debug only: LiteRT-LM's benchmark info is an experimental API, and may be missing (then nothing shows). */
    @OptIn(ExperimentalApi::class)
    private fun recordSpeed(conversation: Conversation) {
        val info = runCatching { conversation.getBenchmarkInfo() }.getOrNull() ?: return
        val speed = "%d in at %.0f tok/s, %d out at %.1f tok/s".format(
            Locale.ROOT,
            info.lastPrefillTokenCount,
            info.lastPrefillTokensPerSecond,
            info.lastDecodeTokenCount,
            info.lastDecodeTokensPerSecond,
        )
        _stats.update { it.copy(lastSpeed = speed) }
    }

    /** The parser's system prompt is static (the per-message context goes in the user turn). */
    private fun systemPromptGuess(): String? = runCatching {
        pipeline.get().buildPrompt("", ParseContext(clock.instant().atZone(ZoneId.systemDefault()), emptyList())).system
    }.getOrNull()

    private fun conversationConfig(system: String, prefill: Boolean = false) = ConversationConfig(
        systemInstruction = Contents.of(system),
        // Greedy: extraction gains nothing from sampling, and it keeps the action log reproducible.
        samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0, seed = 1),
        extraContext = mapOf("enable_thinking" to false),
        prefillPrefaceOnInit = prefill,
        maxOutputToken = MAX_OUTPUT_TOKENS,
    )

    companion object {
        private const val TAG = "ModelManager"
        const val IDLE_RELEASE_MS = 2 * 60_000L
        const val MAX_NUM_TOKENS = 4096
        const val MAX_OUTPUT_TOKENS = 256
        const val GPU_TIMEOUT_MS = 45_000L
        const val CPU_TIMEOUT_MS = 120_000L

        /** A whole chat reply (first-token limits above); then it's stopped and kept as far as it got. */
        const val CHAT_GPU_TOTAL_MS = 150_000L
        const val CHAT_CPU_TOTAL_MS = 300_000L

        /** How long native code gets to return after `cancelProcess()` before the engine counts as stuck. */
        const val STUCK_GRACE_MS = 20_000L

        /** How long closing the engine may take (it waits behind a reply being cancelled). */
        const val CLOSE_TIMEOUT_MS = 30_000L

        private const val EXIT_HISTORY = 16
        private val CRASH_REASONS = setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE)
    }
}
