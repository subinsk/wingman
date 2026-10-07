package com.wingman.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
 * [openTaskId] is a task a reminder notification asked to open; the host navigates to its edit screen and
 * calls [onTaskOpened].
 */
@Composable
fun WingmanNavHost(
    navController: NavHostController = rememberNavController(),
    openTaskId: Long? = null,
    onTaskOpened: () -> Unit = {},
) {
    val back: () -> Unit = { navController.popBackStack() }

    NavHost(navController = navController, startDestination = HomeRoute) {
        composable<HomeRoute> {
            HomeScreen(
                onOpenChat = { navController.navigate(ChatRoute) },
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onSeeAll = { navController.navigate(TaskListRoute) },
                onAddTask = { navController.navigate(TaskEditRoute()) },
            )
        }
        composable<ChatRoute> {
            ChatScreen(
                onBack = back,
                onAddByHand = { navController.navigate(TaskEditRoute()) },
                onOpenSettings = { navController.navigate(SettingsRoute) },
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

    // After the NavHost so the graph is set; works for a cold start and for onNewIntent. If that task's edit
    // screen is already on top, stay there instead of stacking a second one. (Not launchSingleTop: with
    // type-safe routes it would reuse the top entry, and its ViewModel, for a different task id.)
    LaunchedEffect(openTaskId) {
        if (openTaskId != null) {
            val top = navController.currentBackStackEntry
            val alreadyOpen = top?.destination?.hasRoute<TaskEditRoute>() == true &&
                top.toRoute<TaskEditRoute>().taskId == openTaskId
            if (!alreadyOpen) navController.navigate(TaskEditRoute(openTaskId))
            onTaskOpened()
        }
    }
}
