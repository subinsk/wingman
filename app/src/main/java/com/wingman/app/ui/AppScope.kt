package com.wingman.app.ui

import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A scope that lives as long as the process, on the main thread, for user actions that must finish even if the
 * screen that started them goes away (a rotation, Back, the row scrolling off): a tapped ring's completion, an
 * Undo, the snackbar queue. Never cancelled; a failure is logged, never rethrown.
 */
@Singleton
class AppScope @Inject constructor() : CoroutineScope by CoroutineScope(
    SupervisorJob() + Dispatchers.Main.immediate +
        CoroutineExceptionHandler { _, e -> Log.e("AppScope", "App-scoped work failed", e) },
)
