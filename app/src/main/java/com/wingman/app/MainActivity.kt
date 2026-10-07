package com.wingman.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.wingman.app.reminders.ReminderIntents
import com.wingman.app.ui.navigation.LaunchRequest
import com.wingman.app.ui.navigation.WingmanNavHost
import com.wingman.app.ui.theme.WingmanTheme
import com.wingman.app.widget.WidgetIntents
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /** A screen a notification or the widget asked for, until the NavHost has navigated to it. */
    private val launchRequest = MutableStateFlow<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Light theme only for v1, so keep dark system-bar icons even when the phone is in dark mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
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
}
