package com.wingman.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.animation.PathInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.wingman.app.reminders.ReminderIntents
import com.wingman.app.ui.StartupGate
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.navigation.LaunchRequest
import com.wingman.app.ui.navigation.WingmanNavHost
import com.wingman.app.ui.theme.WingmanTheme
import com.wingman.app.widget.WidgetIntents
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var startupGate: StartupGate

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
        setContent {
            val request by launchRequest.collectAsState()
            WingmanTheme {
                WingmanNavHost(launchRequest = request, onLaunchHandled = { launchRequest.value = null })
            }
        }
    }

    // singleTop: a notification or widget tap while the app is open lands here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val taskId = ReminderIntents.taskToOpen(intent)
        when {
            taskId != null -> launchRequest.value = LaunchRequest.OpenTask(taskId)
            WidgetIntents.isQuickAdd(intent) -> launchRequest.value = LaunchRequest.QuickAdd
        }
    }

    private companion object {
        /** The splash never waits longer than this for Home's data. */
        const val SPLASH_CAP_MS = 1_200L
    }
}
