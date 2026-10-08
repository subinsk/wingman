package com.wingman.app.security

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/** How an unlock attempt ended. */
sealed interface AuthResult {
    data object Success : AuthResult

    /** The user backed out (or the prompt was dismissed); stay locked, offer "Unlock" again. */
    data object Cancelled : AuthResult

    /** Too many tries, a hardware problem, …; [message] is the system's text, fit to show. */
    data class Failed(val code: Int, val message: String) : AuthResult
}

/** Whether the phone can lock the app at all (it needs a screen lock: PIN, pattern, password or a strong biometric). */
enum class LockAvailability {
    AVAILABLE,

    /** No screen lock is set up: send the user to [AppLock.enrollIntent]. */
    NO_SCREEN_LOCK,

    /** No usable authenticator (shouldn't happen on a phone with a screen lock). */
    UNAVAILABLE,
}

/**
 * The app lock (v2, off by default). When on, the app's screens are hidden behind an unlock (BiometricPrompt with a
 * strong biometric or the device PIN/pattern/password) at a cold start, and again after the app has been in the
 * background for more than [RELOCK_AFTER_MS] ([ProcessLifecycleOwner]).
 *
 * - [locked] is what the UI gates on. [authenticate] shows the prompt (needs a [FragmentActivity]).
 * - Notifications and the widget stay readable while locked (the user's choice: reminders are the point of the
 *   app). Only the app's own screens are locked.
 * - [applyRecentsPolicy]: while the lock is on, the Recents thumbnail is blank (Android 13+).
 * - If the phone's screen lock is later removed, there's nothing left to check against, so the app unlocks
 *   instead of locking the user out (removing a screen lock needs that lock's PIN anyway).
 */
@Singleton
class AppLock @Inject constructor(@ApplicationContext private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Locked at a cold start when the lock is on. */
    private val _locked = MutableStateFlow(_enabled.value)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** `elapsedRealtime` when the app last went to the background; null while it's in front. */
    @Volatile
    private var backgroundedAt: Long? = null

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) {
                        if (shouldRelock(_enabled.value, backgroundedAt, SystemClock.elapsedRealtime())) {
                            _locked.value = true
                        }
                        backgroundedAt = null
                    }

                    override fun onStop(owner: LifecycleOwner) {
                        backgroundedAt = SystemClock.elapsedRealtime()
                    }
                },
            )
        }
    }

    fun availability(): LockAvailability = when (BiometricManager.from(context).canAuthenticate(AUTHENTICATORS)) {
        BiometricManager.BIOMETRIC_SUCCESS -> LockAvailability.AVAILABLE
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> LockAvailability.NO_SCREEN_LOCK
        else -> LockAvailability.UNAVAILABLE
    }

    /** Opens the system screen for setting up a screen lock / fingerprint ([LockAvailability.NO_SCREEN_LOCK]). */
    fun enrollIntent(): Intent =
        Intent(Settings.ACTION_BIOMETRIC_ENROLL).putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, AUTHENTICATORS)

    /**
     * Turns the lock on or off. Turning it on should follow a successful [authenticate] (so the user knows it
     * works); it's refused (returns false) when the phone has no screen lock. The app stays unlocked right now.
     */
    fun setEnabled(value: Boolean): Boolean {
        if (value && availability() != LockAvailability.AVAILABLE) return false
        prefs.edit { putBoolean(KEY_ENABLED, value) }
        _enabled.value = value
        if (!value) _locked.value = false
        return true
    }

    /**
     * Shows the unlock prompt. On success the app unlocks. If the phone no longer has any screen lock, it unlocks
     * as well (see the class comment). Must be called on the main thread, with the activity at least STARTED.
     */
    suspend fun authenticate(activity: FragmentActivity): AuthResult {
        if (availability() == LockAvailability.NO_SCREEN_LOCK) {
            Log.w(TAG, "No screen lock on the phone any more; unlocking")
            _locked.value = false
            return AuthResult.Success
        }
        return suspendCancellableCoroutine { cont ->
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        _locked.value = false
                        if (cont.isActive) cont.resume(AuthResult.Success)
                    }

                    override fun onAuthenticationError(code: Int, message: CharSequence) {
                        val result = if (code in CANCEL_CODES) AuthResult.Cancelled else AuthResult.Failed(code, message.toString())
                        if (cont.isActive) cont.resume(result)
                    }
                    // onAuthenticationFailed (one wrong finger) isn't final: the prompt stays up and says so.
                },
            )
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock Wingman")
                    .setSubtitle("Your tasks are behind your screen lock.")
                    // With DEVICE_CREDENTIAL there's no negative button (setting one is an error).
                    .setAllowedAuthenticators(AUTHENTICATORS)
                    .build(),
            )
            cont.invokeOnCancellation { runCatching { prompt.cancelAuthentication() } }
        }
    }

    /**
     * Hides the app's Recents thumbnail while the lock is on (Android 13+; earlier versions show it). Call from
     * MainActivity.onCreate and again whenever [enabled] changes.
     */
    fun applyRecentsPolicy(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(!_enabled.value)
    }

    companion object {
        private const val TAG = "AppLock"
        private const val PREFS = "app-lock"
        private const val KEY_ENABLED = "enabled"

        /** A strong biometric, or the device PIN / pattern / password (API 30+ allows the pair). */
        const val AUTHENTICATORS = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

        private val CANCEL_CODES = setOf(
            BiometricPrompt.ERROR_USER_CANCELED,
            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            BiometricPrompt.ERROR_CANCELED,
        )
    }
}
