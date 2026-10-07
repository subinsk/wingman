package com.wingman.app.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Holds the system splash screen until the first screen has its data, so a cold start goes straight from the
 * splash to a filled Home (no flash of an empty screen). Home marks it ready on its first real state.
 * MainActivity also lets go after a short cap, so the splash can never hang.
 */
@Singleton
class StartupGate @Inject constructor() {
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    fun markReady() {
        _ready.value = true
    }
}
