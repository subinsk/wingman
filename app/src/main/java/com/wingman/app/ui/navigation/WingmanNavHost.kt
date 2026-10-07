package com.wingman.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.wingman.app.ui.chat.ChatScreen
import com.wingman.app.ui.debug.DebugScreen
import com.wingman.app.ui.home.HomeScreen
import com.wingman.app.ui.settings.SettingsScreen
import com.wingman.app.ui.tasks.TaskEditScreen
import com.wingman.app.ui.tasks.TaskListScreen

@Composable
fun WingmanNavHost(navController: NavHostController = rememberNavController()) {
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
}
