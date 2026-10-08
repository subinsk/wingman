package com.wingman.app.ui.components

import com.wingman.app.ai.EngineState

/** What the screens say about the model engine. Plain Kotlin, unit tested. */
enum class ModelStatus {
    /** Not loaded yet, or ready: nothing to show. */
    QUIET,

    /** Loading the model into memory: "Waking up Wingman…" with an indeterminate bar. */
    WAKING,

    /** Native code never returned; it needs an app restart. */
    STUCK,
}

fun modelStatus(state: EngineState): ModelStatus = when (state) {
    is EngineState.Loading -> ModelStatus.WAKING
    EngineState.Stuck -> ModelStatus.STUCK
    else -> ModelStatus.QUIET
}

const val WAKING_TEXT = "Waking up Wingman…"
const val STUCK_TEXT = "The AI got stuck. Restart Wingman to use it again; your tasks are fine."
