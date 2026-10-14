package com.wingman.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.wingman.app.domain.TaskKind
import com.wingman.app.ui.chat.ChatScreen
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.debug.DebugScreen
import com.wingman.app.ui.home.HomeScreen
import com.wingman.app.ui.settings.SettingsScreen
import com.wingman.app.ui.tasks.TaskEditResult
import com.wingman.app.ui.tasks.TaskEditScreen
import com.wingman.app.ui.tasks.TaskForm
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

    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        // Shared axis X forward and back; the same transitions drive the predictive back preview.
        enterTransition = { if (targetState.isChat()) chatEnter() else sharedAxisEnter(forward = true) },
        exitTransition = { if (targetState.isChat()) stayBehind() else sharedAxisExit(forward = true) },
        popEnterTransition = { if (initialState.isChat()) comeBackFromBehind() else sharedAxisEnter(forward = false) },
        popExitTransition = { if (initialState.isChat()) chatExit() else sharedAxisExit(forward = false) },
    ) {
        composable<HomeRoute> {
            HomeScreen(
                onOpenChat = { navController.navigate(ChatRoute()) },
                onAsk = { text -> navController.navigate(ChatRoute(message = text)) },
                onAskQuery = { text, filter -> navController.navigate(ChatRoute(message = text, query = filter.wire)) },
                onOpenSettings = { navController.navigate(SettingsRoute()) },
                onVoice = { navController.navigate(ChatRoute(voice = true)) },
                onSeeAll = { navController.navigate(TaskListRoute) },
                onAddTask = { navController.navigate(TaskEditRoute()) },
                onAddBill = { navController.navigate(TaskEditRoute(prefill = TaskForm().withKind(TaskKind.BILL).encode())) },
                onEditSuggestion = { edit ->
                    navController.navigate(
                        TaskEditRoute(prefill = edit.prefill, sourceText = edit.sourceText, suggestionId = edit.id),
                    )
                },
            )
        }
        composable<ChatRoute> { entry ->
            // A focus request belongs to this back-stack entry (its SavedStateHandle), so another Chat further
            // down the stack never takes it. Pending from the start when "+" opened this Chat; consumed once.
            val handle = entry.savedStateHandle
            val focusPending by remember(handle) {
                handle.getStateFlow(FOCUS_PENDING, entry.toRoute<ChatRoute>().focusInput)
            }.collectAsState()
            // Set by the form an AI card's Edit opened, when it's saved (see TaskEditRoute below).
            val savedCard by remember(handle) { handle.getStateFlow<Long?>(AI_CARD_SAVED, null) }.collectAsState()
            // Home's mic: start listening on arrival, once (consumed like the focus request).
            val voicePending by remember(handle) {
                handle.getStateFlow(VOICE_PENDING, entry.toRoute<ChatRoute>().voice)
            }.collectAsState()
            ChatScreen(
                onBack = back,
                onAddByHand = { navController.navigate(TaskEditRoute()) },
                onOpenSettings = { navController.navigate(SettingsRoute()) },
                onOpenForm = { prefill, sourceText, cardId ->
                    navController.navigate(TaskEditRoute(prefill = prefill, sourceText = sourceText, aiCard = cardId))
                },
                onOpenRawForm = { text -> navController.navigate(TaskEditRoute(title = text)) },
                focusInput = focusPending,
                onInputFocused = { handle[FOCUS_PENDING] = false },
                savedCard = savedCard,
                onSavedCardHandled = { handle[AI_CARD_SAVED] = null },
                startVoice = voicePending,
                onVoiceStarted = { handle[VOICE_PENDING] = false },
            )
        }
        composable<TaskListRoute> {
            TaskListScreen(
                onBack = back,
                onAddTask = { navController.navigate(TaskEditRoute()) },
                onOpenTask = { id -> navController.navigate(TaskEditRoute(id)) },
            )
        }
        composable<TaskEditRoute> { entry ->
            val aiCard = remember(entry) { entry.toRoute<TaskEditRoute>().aiCard }
            TaskEditScreen(
                onBack = back,
                onResult = { result ->
                    if (aiCard != null && result == TaskEditResult.SAVED) {
                        navController.previousBackStackEntry?.savedStateHandle?.set(AI_CARD_SAVED, aiCard)
                    }
                },
            )
        }
        composable<SettingsRoute> { entry ->
            val handle = entry.savedStateHandle
            val section by remember(handle) {
                handle.getStateFlow(SCROLL_TO_SECTION, entry.toRoute<SettingsRoute>().section)
            }.collectAsState()
            SettingsScreen(
                onBack = back,
                onOpenDebug = { navController.navigate(DebugRoute) },
                scrollTo = section,
                onScrolled = { handle[SCROLL_TO_SECTION] = null },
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
            // A new Chat entry even if one is on top: the shared text is its own conversation turn, and the route's
            // message is sent once by that entry.
            is LaunchRequest.ChatWithMessage -> navController.navigate(ChatRoute(message = launchRequest.message))
            LaunchRequest.OpenHome -> {
                if (!navController.popBackStack(HomeRoute, inclusive = false)) navController.navigate(HomeRoute)
            }
            LaunchRequest.OpenGmailSettings -> {
                if (top?.destination?.hasRoute<SettingsRoute>() == true) {
                    top.savedStateHandle[SCROLL_TO_SECTION] = SettingsSection.GMAIL
                } else {
                    navController.navigate(SettingsRoute(section = SettingsSection.GMAIL))
                }
            }
        }
        onLaunchHandled()
    }
}

/** A Chat entry's SavedStateHandle key: Home's mic asked it to start listening. */
private const val VOICE_PENDING = "voicePending"

/** A Settings entry's SavedStateHandle key: the section to scroll to. */
private const val SCROLL_TO_SECTION = "scrollToSection"

/** A Chat entry's SavedStateHandle key: the widget's "+" asked it to focus the input bar. */
private const val FOCUS_PENDING = "focusInputPending"

/** A Chat entry's SavedStateHandle key: the id of the card whose Edit form was just saved. */
private const val AI_CARD_SAVED = "aiCardSaved"

private fun NavBackStackEntry.isChat(): Boolean = destination.hasRoute<ChatRoute>()

/** How far a screen slides on the shared X axis, as a fraction of its width. */
private const val AXIS_SHIFT = 0.12f

/** Shared axis X: the new screen slides in a little from the side it's coming from and fades in. */
private fun sharedAxisEnter(forward: Boolean): EnterTransition =
    slideInHorizontally(Motion.enter(Motion.MEDIUM)) { w -> ((if (forward) 1 else -1) * w * AXIS_SHIFT).toInt() } +
        fadeIn(Motion.enter(Motion.MEDIUM, delay = Motion.SHORT / 3))

/** Shared axis X: the old screen slides a little the other way and fades out quickly. */
private fun sharedAxisExit(forward: Boolean): ExitTransition =
    slideOutHorizontally(Motion.exit(Motion.MEDIUM)) { w -> ((if (forward) -1 else 1) * w * AXIS_SHIFT).toInt() } +
        fadeOut(Motion.exit(Motion.SHORT))

/** Chat rises from the input bar at the bottom. */
private fun chatEnter(): EnterTransition =
    slideInVertically(Motion.enter(Motion.MEDIUM)) { h -> h / 4 } + fadeIn(Motion.enter(Motion.MEDIUM))

private fun chatExit(): ExitTransition =
    slideOutVertically(Motion.exit(Motion.MEDIUM)) { h -> h / 4 } + fadeOut(Motion.exit(Motion.MEDIUM))

/** The screen under Chat stays put and dims away a little. */
private fun stayBehind(): ExitTransition = fadeOut(Motion.exit(Motion.MEDIUM), targetAlpha = 0.4f)

private fun comeBackFromBehind(): EnterTransition = fadeIn(Motion.enter(Motion.MEDIUM), initialAlpha = 0.4f)
