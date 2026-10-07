package com.wingman.app.ai

import android.content.Context
import androidx.core.content.edit
import com.wingman.app.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** What the model-file check said when it was imported. */
enum class ModelCheck {
    /** Size and SHA-256 match the known release. */
    MATCH,

    /** It didn't match (or there was no reference to check it against) and the user chose "Use anyway". */
    MISMATCH_USED_ANYWAY,

    /** Not checked: copied in by hand (adb), or imported before this was recorded. */
    UNKNOWN,
}

/** Small AI switches and bookkeeping, in SharedPreferences (`ai-settings`). */
@Singleton
class AiSettings @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("ai-settings", Context.MODE_PRIVATE)

    private val _forceCpu = MutableStateFlow(prefs.getBoolean(KEY_FORCE_CPU, false))

    /** Debug: skip the GPU backend. */
    val forceCpu: StateFlow<Boolean> = _forceCpu.asStateFlow()

    fun setForceCpu(value: Boolean) {
        prefs.edit { putBoolean(KEY_FORCE_CPU, value) }
        _forceCpu.value = value
    }

    private val _useFakeAi = MutableStateFlow(BuildConfig.DEBUG && prefs.getBoolean(KEY_FAKE_AI, false))

    /** Debug builds only: Chat uses [FakeAiParser] instead of the model, for UI checks without the 2.6 GB file. */
    val useFakeAi: StateFlow<Boolean> = _useFakeAi.asStateFlow()

    fun setUseFakeAi(value: Boolean) {
        if (!BuildConfig.DEBUG) return
        prefs.edit { putBoolean(KEY_FAKE_AI, value) }
        _useFakeAi.value = value
    }

    /**
     * The pid of the process doing native GPU work on [spec] right now (set while a GPU engine starts, prefills or
     * gives its first reply), or 0. Written with commit on the model thread so it survives a native crash; at the
     * next start [ModelManager] asks Android how that process ended.
     */
    fun gpuTrialPid(spec: ModelSpec): Int = prefs.getInt(KEY_GPU_TRIAL + spec.id, 0)

    fun setGpuTrialPid(spec: ModelSpec, pid: Int) = prefs.edit(commit = true) { putInt(KEY_GPU_TRIAL + spec.id, pid) }

    private val _gpuBroken = MutableStateFlow(
        ModelFiles.KNOWN.filter { prefs.getBoolean(KEY_GPU_BROKEN + it.id, false) }.map { it.id }.toSet(),
    )

    /** Ids of the models whose GPU run crashed the app; they load on the CPU until Debug → Reset GPU. */
    val gpuBroken: StateFlow<Set<String>> = _gpuBroken.asStateFlow()

    fun isGpuBroken(spec: ModelSpec): Boolean = spec.id in _gpuBroken.value

    fun setGpuBroken(spec: ModelSpec, broken: Boolean) {
        prefs.edit { putBoolean(KEY_GPU_BROKEN + spec.id, broken) }
        _gpuBroken.value = if (broken) _gpuBroken.value + spec.id else _gpuBroken.value - spec.id
    }

    /** What the import check said about [spec]'s file. */
    fun modelCheck(spec: ModelSpec): ModelCheck =
        prefs.getString(KEY_MODEL_CHECK + spec.id, null)
            ?.let { runCatching { ModelCheck.valueOf(it) }.getOrNull() } ?: ModelCheck.UNKNOWN

    fun setModelCheck(spec: ModelSpec, check: ModelCheck) = prefs.edit { putString(KEY_MODEL_CHECK + spec.id, check.name) }

    private companion object {
        const val KEY_FORCE_CPU = "force_cpu"
        const val KEY_FAKE_AI = "use_fake_ai"
        const val KEY_GPU_TRIAL = "gpu_trial_pid_"
        const val KEY_GPU_BROKEN = "gpu_broken_"
        const val KEY_MODEL_CHECK = "model_check_"
    }
}
