package com.wingman.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.animation.PathInterpolator
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.rememberNavController
import com.wingman.app.reminders.BriefIntents
import com.wingman.app.reminders.ReminderIntents
import com.wingman.app.security.AppLock
import com.wingman.app.security.AuthResult
import com.wingman.app.share.ShareIntents
import com.wingman.app.sync.gmail.GmailNotifier
import com.wingman.app.ui.StartupGate
import com.wingman.app.ui.components.AppMessages
import com.wingman.app.ui.components.LocalAppMessages
import com.wingman.app.ui.lock.LockGate
import com.wingman.app.ui.lock.LockScreen
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.navigation.LaunchRequest
import com.wingman.app.ui.navigation.WingmanNavHost
import com.wingman.app.ui.theme.WingmanTheme
import com.wingman.app.widget.WidgetIntents
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A FragmentActivity (a ComponentActivity) because the app lock's BiometricPrompt needs one. */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var startupGate: StartupGate
    @Inject lateinit var appMessages: AppMessages
    @Inject lateinit var appLock: AppLock

    /** The unlock prompt's failure message, shown under Unlock. */
    private val lockError = MutableStateFlow<String?>(null)

    /** The prompt is showing (so a resume doesn't open a second one). */
    private var prompting = false

    /** The prompt opened by itself for this lock already (a cancel then waits for a tap on Unlock). */
    private var autoPrompted = false

    /** A screen a notification or the widget asked for, until the NavHost has navigated to it. */
    private val launchRequest = MutableStateFlow<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before super.onCreate: swaps the launch theme (the splash) for the app theme.
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // Hold the splash until Home has read the tasks (usually a few frames), never longer than the cap, so
        // a cold start goes straight to a filled Home. No artificial delay.
        val shownAt = SystemClock.uptimeMillis()
        splash.setKeepOnScreenCondition {
            !startupGate.ready.value && SystemClock.uptimeMillis() - shownAt < SPLASH_CAP_MS
        }
        // Exit: the head shrinks towards Home's avatar while the splash fades. View animators follow the
        // system's animation scale, so "Remove animations" makes this instant.
        splash.setOnExitAnimationListener { provider ->
            val accelerate = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
            provider.iconView.animate()
                .scaleX(0.6f).scaleY(0.6f)
                .setDuration(Motion.LONG.toLong())
                .setInterpolator(accelerate)
                .start()
            provider.view.animate()
                .alpha(0f)
                .setDuration(Motion.LONG.toLong())
                .setInterpolator(accelerate)
                .withEndAction { provider.remove() }
                .start()
        }
        // System bar icons follow the theme (dark icons by day, light at night).
        enableEdgeToEdge()
        // On recreation the back stack is restored, and the launching intent was already handled.
        if (savedInstanceState == null) handleIntent(intent)
        // Home only marks the splash ready when it's the screen on top. A restored back stack (rotation, process
        // death) or a notification/widget launch may land elsewhere, so don't make those wait for the cap.
        // A locked start shows the lock screen, not Home, so there's no data to wait for either.
        if (savedInstanceState != null || launchRequest.value != null || appLock.locked.value) startupGate.markReady()
        // With the lock on, Recents shows a blank card (Android 13+); follow the switch.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                appLock.enabled.collect { appLock.applyRecentsPolicy(this@MainActivity) }
            }
        }
        lifecycleScope.launch {
            appLock.locked.collect { locked -> if (!locked) autoPrompted = false }
        }
        setContent {
            val request by launchRequest.collectAsState()
            val locked by appLock.locked.collectAsState()
            val error by lockError.collectAsState()
            WingmanTheme {
                // One snackbar queue for the app, held outside the composition so a rotation doesn't drop it.
                CompositionLocalProvider(LocalAppMessages provides appMessages) {
                    // The nav controller lives outside the gate, so the back stack (and its ViewModels) survives a
                    // relock while the screens themselves aren't composed at all.
                    val navController = rememberNavController()
                    // Locking is instant (nothing of the app may show, not even for a fade); unlocking fades the
                    // lock screen away.
                    AnimatedContent(
                        targetState = LockGate.showApp(locked),
                        transitionSpec = {
                            if (targetState) {
                                EnterTransition.None togetherWith fadeOut(Motion.exit(Motion.MEDIUM))
                            } else {
                                EnterTransition.None togetherWith ExitTransition.None
                            }
                        },
                        label = "lockGate",
                    ) { showApp ->
                        if (showApp) {
                            // A reminder tap, the widget, a shared text: pending until unlocked (LockGate).
                            WingmanNavHost(
                                navController = navController,
                                launchRequest = LockGate.deliverable(locked, request),
                                onLaunchHandled = { launchRequest.value = null },
                            )
                        } else {
                            LockScreen(
                                error = error,
                                onUnlock = ::unlock,
                                // Back leaves Wingman (to wherever the user came from), never into the app.
                                onBack = { moveTaskToBack(true) },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The prompt opens by itself once per lock, when the activity is in front (it needs a started activity).
        if (appLock.locked.value && !autoPrompted) {
            autoPrompted = true
            unlock()
        }
    }

    private fun unlock() {
        if (prompting) return
        prompting = true
        lockError.value = null
        lifecycleScope.launch {
            try {
                when (val result = appLock.authenticate(this@MainActivity)) {
                    is AuthResult.Failed -> lockError.value = result.message
                    AuthResult.Cancelled, AuthResult.Success -> Unit
                }
            } finally {
                prompting = false
            }
        }
    }

    // singleTop: a notification or widget tap while the app is open lands here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        // Shared text: taken from the in-process inbox once (the intent itself carries nothing; see ShareActivity).
        ShareIntents.takeSharedMessage(intent)?.let {
            launchRequest.value = LaunchRequest.ChatWithMessage(it.message)
            return
        }
        val taskId = ReminderIntents.taskToOpen(intent)
        val fromHistory = intent != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        when {
            taskId != null -> launchRequest.value = LaunchRequest.OpenTask(taskId)
            WidgetIntents.isQuickAdd(intent) -> launchRequest.value = LaunchRequest.QuickAdd
            BriefIntents.isOpenHome(intent) -> launchRequest.value = LaunchRequest.OpenHome
            intent?.action == GmailNotifier.ACTION_OPEN_GMAIL_SETTINGS && !fromHistory ->
                launchRequest.value = LaunchRequest.OpenGmailSettings
        }
    }

    private companion object {
        /** The splash never waits longer than this for Home's data. */
        const val SPLASH_CAP_MS = 1_200L
    }
}
