package com.wingman.app.ai.embed

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import com.wingman.app.ai.AiUnavailableException
import com.wingman.app.ai.ExitRecord
import com.wingman.app.ai.ModelFiles
import com.wingman.app.ai.crashedDuringGpuTrial
import com.wingman.app.domain.embed.EmbeddingText
import com.wingman.app.domain.embed.Vectors
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

sealed interface EmbeddingState {
    /** The model file isn't on the phone (Settings → Import a model). */
    data object NotImported : EmbeddingState
    data object Idle : EmbeddingState
    data object Loading : EmbeddingState
    data object Ready : EmbeddingState
    data class Failed(val reason: String) : EmbeddingState

    /** It crashed the app, or a native call never returned: off until re-imported / Debug reset / restart. */
    data class Off(val reason: String) : EmbeddingState
}

/**
 * Owns the one LiteRT-LM [EmbeddingEngine] for EmbeddingGemma 2 (`ModelFiles.EMBEDDING`, 165 MB, about 330 MB
 * loaded). The same safety patterns as the chat model's ModelManager:
 *
 * - Lazy: loaded on the first [embed], CPU backend (the model card says not to run it in float16, which LiteRT-LM's
 *   GPU path uses), one dedicated thread for every native call, a mutex so load, embed and close never interleave,
 *   and a load that can't be cancelled half-way.
 * - Released [IDLE_RELEASE_MS] after the last use (it's also used while charging in the background by the indexer).
 * - Each call has a time limit; native code that never returns abandons the engine ([EmbeddingState.Off]) instead of
 *   blocking every later call. A load that fails isn't retried until the app restarts or the model is re-imported.
 * - Crash guard: native work runs with this process's pid in prefs; if Android says that pid later died in a native
 *   crash, embeddings stay off (search falls back to title matching) until [resetCrashGuard] or a re-import.
 */
@Singleton
class EmbeddingManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: ModelFiles,
) {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "embedding").apply { isDaemon = true }
    }
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.w(TAG, "Background embedding work failed", e) },
    )
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()

    // Touched only on the embedding thread.
    private var engine: EmbeddingEngine? = null

    // Written only under [lock].
    @Volatile
    private var loaded = false

    @Volatile
    private var failedThisRun: String? = null

    @Volatile
    private var stuck = false

    private var releaseJob: Job? = null

    private val _state = MutableStateFlow<EmbeddingState>(initialState())
    val state: StateFlow<EmbeddingState> = _state.asStateFlow()

    /** Milliseconds of the last load and the last [embed] call, for Debug. */
    @Volatile
    var lastLoadMs: Long? = null
        private set

    @Volatile
    var lastEmbedMs: Long? = null
        private set

    private val crashCheck: Job = scope.launch(Dispatchers.IO) { checkLastTrial() }

    /** The model is here and not switched off: [embed] can be tried. */
    val isAvailable: Boolean
        get() = files.isPresent(ModelFiles.EMBEDDING) && !stuck && !prefs.getBoolean(KEY_BROKEN, false) &&
            failedThisRun == null

    /** The stored-vector tag: model plus prompt scheme and dimension, so a change re-embeds everything. */
    val modelTag: String get() = MODEL_TAG

    /**
     * Embeds [texts] (already prefixed, see [EmbeddingText]) and returns one [EmbeddingText.DIM]-d, L2-normalised
     * vector each, in order. Throws [AiUnavailableException] when the model can't run, or the first text's error.
     */
    suspend fun embed(texts: List<String>): List<FloatArray> =
        embedEach(texts).mapIndexed { i, v -> v ?: throw AiUnavailableException("The embedding model couldn't read text ${i + 1}.") }

    /**
     * Like [embed], but one text failing natively (an odd character sequence, an input the engine refuses) gives
     * null for that text and the rest go on, so one bad task can't stall the index. Texts are cut to
     * [EmbeddingText.MAX_TEXT_CHARS] first. Throws [AiUnavailableException] when the model can't run at all.
     */
    suspend fun embedEach(texts: List<String>): List<FloatArray?> {
        if (texts.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            lock.withLock {
                ensureLoaded()
                val started = SystemClock.elapsedRealtime()
                val raw = onThread(EMBED_TIMEOUT_MS + texts.size * PER_TEXT_MS, "embedding ${texts.size} texts") {
                    guarded {
                        val current = engine ?: throw AiUnavailableException("The embedding model isn't loaded.")
                        val options = EmbeddingOptions(normalize = true, outputSize = EmbeddingText.DIM)
                        texts.map { text ->
                            try {
                                current.computeEmbedding(listOf(InputData.Text(EmbeddingText.fit(text))), options).embedding
                            } catch (e: Exception) {
                                Log.w(TAG, "Embedding one text failed (${text.length} chars); skipping it", e)
                                null
                            }
                        }
                    }
                }
                lastEmbedMs = SystemClock.elapsedRealtime() - started
                scheduleRelease()
                // Whatever the engine did with outputSize: cut to DIM and normalise here, so stored vectors agree.
                raw.map { v -> v?.takeIf { it.isNotEmpty() }?.let { Vectors.truncateAndNormalize(it, EmbeddingText.DIM) } }
            }
        }
    }

    /** Releases the engine now (Debug, removing the model). */
    suspend fun unload() {
        withUnloaded { }
    }

    /** Runs [block] with the engine released and held released (replacing or removing the model file). */
    suspend fun <T> withUnloaded(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            close()
            try {
                block()
            } finally {
                _state.value = initialState()
            }
        }
    }

    /** A new model file is in place: forget an earlier failure or crash. */
    fun onModelInstalled() {
        prefs.edit { putBoolean(KEY_BROKEN, false) }
        scope.launch { lock.withLock { failedThisRun = null } }
        _state.value = initialState()
    }

    /** Debug: try again after a crash switched embeddings off. */
    fun resetCrashGuard() = onModelInstalled()

    private fun initialState(): EmbeddingState = when {
        stuck -> EmbeddingState.Off("a native call never returned; restart the app")
        prefs.getBoolean(KEY_BROKEN, false) -> EmbeddingState.Off("it crashed the app last time")
        !files.isPresent(ModelFiles.EMBEDDING) -> EmbeddingState.NotImported
        else -> EmbeddingState.Idle
    }

    // ---- under [lock] ----

    private suspend fun ensureLoaded() {
        if (stuck) throw AiUnavailableException("The embedding model got stuck. Restart Wingman.")
        if (loaded) return
        crashCheck.join()
        if (prefs.getBoolean(KEY_BROKEN, false)) throw AiUnavailableException("Search by meaning is off after a crash.")
        failedThisRun?.let { throw AiUnavailableException("The embedding model didn't load ($it).") }
        val file = files.fileFor(ModelFiles.EMBEDDING)
        if (!files.isPresent(ModelFiles.EMBEDDING)) throw AiUnavailableException("The embedding model isn't imported.")
        _state.value = EmbeddingState.Loading
        val started = SystemClock.elapsedRealtime()
        try {
            withContext(NonCancellable) {
                onThread(LOAD_TIMEOUT_MS, "loading") {
                    guarded {
                        val cache = files.cacheFor(ModelFiles.EMBEDDING).apply { mkdirs() }
                        val created = EmbeddingEngine(
                            EmbeddingEngineConfig(
                                modelPath = file.absolutePath,
                                backend = Backend.CPU(),
                                cacheDir = cache.absolutePath,
                                maxInputLength = MAX_INPUT_TOKENS,
                            ),
                        )
                        created.initialize()
                        engine = created
                    }
                }
            }
        } catch (e: AiUnavailableException) {
            throw e
        } catch (e: Exception) {
            val reason = e.message ?: e.javaClass.simpleName
            Log.e(TAG, "Embedding model failed to load", e)
            failedThisRun = reason
            _state.value = EmbeddingState.Failed(reason)
            throw AiUnavailableException("The embedding model didn't load ($reason).", e)
        }
        loaded = true
        lastLoadMs = SystemClock.elapsedRealtime() - started
        _state.value = EmbeddingState.Ready
        Log.i(TAG, "EmbeddingGemma loaded on CPU in $lastLoadMs ms")
    }

    /** Runs [block] on the embedding thread, waiting at most [timeoutMs]; a thread that doesn't return is abandoned. */
    private suspend fun <T> onThread(timeoutMs: Long, what: String, block: () -> T): T {
        val result = CompletableDeferred<T>()
        executor.execute {
            try {
                result.complete(block())
            } catch (e: Throwable) {
                result.completeExceptionally(e)
            }
        }
        return withTimeoutOrNull(timeoutMs) { result.await() } ?: run {
            Log.e(TAG, "Embedding engine stuck: $what took over ${timeoutMs / 1000} s")
            stuck = true
            loaded = false
            _state.value = EmbeddingState.Off("a native call never returned; restart the app")
            throw AiUnavailableException("The embedding model got stuck. Restart Wingman.")
        }
    }

    /** On the embedding thread: native work with this pid recorded, so a crash is recognised at the next start. */
    private inline fun <T> guarded(block: () -> T): T {
        prefs.edit(commit = true) { putInt(KEY_TRIAL_PID, Process.myPid()) }
        try {
            return block()
        } finally {
            prefs.edit { putInt(KEY_TRIAL_PID, 0) }
        }
    }

    private suspend fun close() {
        releaseJob?.cancel()
        releaseJob = null
        if (!loaded || stuck) return
        loaded = false
        runCatching {
            withContext(NonCancellable) {
                onThread(CLOSE_TIMEOUT_MS, "closing") {
                    engine?.let { runCatching { it.close() } }
                    engine = null
                }
            }
        }
        if (!stuck) _state.value = initialState()
    }

    private fun scheduleRelease() {
        releaseJob?.cancel()
        releaseJob = scope.launch {
            delay(IDLE_RELEASE_MS)
            lock.withLock { close() }
        }
    }

    private fun checkLastTrial() {
        val pid = prefs.getInt(KEY_TRIAL_PID, 0)
        if (pid == 0) return
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val exits = runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, EXIT_HISTORY).map { ExitRecord(it.pid, it.reason) }
        }.getOrDefault(emptyList())
        if (crashedDuringGpuTrial(pid, exits, CRASH_REASONS)) {
            Log.w(TAG, "The app crashed during embedding work last time; search by meaning is off")
            prefs.edit { putBoolean(KEY_BROKEN, true) }
            _state.value = initialState()
        }
        prefs.edit { putInt(KEY_TRIAL_PID, 0) }
    }

    companion object {
        private const val TAG = "Embedding"
        private const val PREFS = "embedding"
        private const val KEY_TRIAL_PID = "trial_pid"
        private const val KEY_BROKEN = "broken"

        /** Stored with each vector: a different model, scheme or size means re-embedding. */
        const val MODEL_TAG = "embeddinggemma-2-text-270m/${EmbeddingText.SCHEME}/${EmbeddingText.DIM}"

        /** Tokens per input (the model has 128/256/512… signatures; a task's text is short). */
        const val MAX_INPUT_TOKENS = 256
        const val IDLE_RELEASE_MS = 60_000L
        const val LOAD_TIMEOUT_MS = 90_000L
        const val EMBED_TIMEOUT_MS = 20_000L
        const val PER_TEXT_MS = 2_000L
        const val CLOSE_TIMEOUT_MS = 20_000L
        private const val EXIT_HISTORY = 16
        private val CRASH_REASONS = setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE)
    }
}
