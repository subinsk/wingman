package com.wingman.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.wingman.app.ui.chat.ChatScreen
import com.wingman.app.ui.debug.DebugScreen
import com.wingman.app.ui.home.HomeScreen
import com.wingman.app.ui.settings.SettingsScreen
import com.wingman.app.ui.tasks.TaskEditScreen
import com.wingman.app.ui.tasks.TaskListScreen

/**
 * [launchRequest] is a screen a notification or the widget asked for; the host navigates there and calls
 * [onLaunchHandled].
 */
@Composable
fun WingmanNavHost(
    navController: NavHostController = rememberNavController(),
    launchRequest: LaunchRequest? = null,
    onLaunchHandled: () -> Unit = {},
) {
    val back: () -> Unit = { navController.popBackStack() }

    NavHost(navController = navController, startDestination = HomeRoute) {
        composable<HomeRoute> {
            HomeScreen(
                onOpenChat = { navController.navigate(ChatRoute()) },
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onSeeAll = { navController.navigate(TaskListRoute) },
                onAddTask = { navController.navigate(TaskEditRoute()) },
            )
        }
        composable<ChatRoute> { entry ->
            // A focus request belongs to this back-stack entry (its SavedStateHandle), so another Chat further
            // down the stack never takes it. Pending from the start when "+" opened this Chat; consumed once.
            val handle = entry.savedStateHandle
            val focusPending by remember(handle) {
                handle.getStateFlow(FOCUS_PENDING, entry.toRoute<ChatRoute>().focusInput)
            }.collectAsState()
            ChatScreen(
                onBack = back,
                onAddByHand = { navController.navigate(TaskEditRoute()) },
                onOpenSettings = { navController.navigate(SettingsRoute) },
                focusInput = focusPending,
                onInputFocused = { handle[FOCUS_PENDING] = false },
            )
        }
        composable<TaskListRoute> {
            TaskListScreen(
                onBack = back,
                onAddTask = { navController.navigate(TaskEditRoute()) },
                onOpenTask = { id -> navController.navigate(TaskEditRoute(id)) },
            )
        }
        composable<TaskEditRoute> {
            TaskEditScreen(onBack = back)
        }
        composable<SettingsRoute> {
            SettingsScreen(
                onBack = back,
                onOpenDebug = { navController.navigate(DebugRoute) },
            )
        }
        composable<DebugRoute> {
            DebugScreen(onBack = back)
        }
    }

    // After the NavHost so the graph is set; works for a cold start and for onNewIntent. If the screen asked
    // for is already on top, stay there instead of stacking a second one. (Not launchSingleTop: with
    // type-safe routes it would reuse the top entry, and its ViewModel, for a different task id.)
    LaunchedEffect(launchRequest) {
        val top = navController.currentBackStackEntry
        when (launchRequest) {
            null -> return@LaunchedEffect
            is LaunchRequest.OpenTask -> {
                val alreadyOpen = top?.destination?.hasRoute<TaskEditRoute>() == true &&
                    top.toRoute<TaskEditRoute>().taskId == launchRequest.taskId
                if (!alreadyOpen) navController.navigate(TaskEditRoute(launchRequest.taskId))
            }
            LaunchRequest.QuickAdd -> {
                if (top?.destination?.hasRoute<ChatRoute>() == true) {
                    top.savedStateHandle[FOCUS_PENDING] = true
                } else {
                    navController.navigate(ChatRoute(focusInput = true))
                }
            }
        }
        onLaunchHandled()
    }
}

/** A Chat entry's SavedStateHandle key: the widget's "+" asked it to focus the input bar. */
private const val FOCUS_PENDING = "focusInputPending"
