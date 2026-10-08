package com.wingman.app.ui.components

import com.wingman.app.ai.AiBackend
import com.wingman.app.ai.EngineState
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelStatusTest {

    @Test
    fun `loading is waking up, stuck is stuck, everything else is quiet`() {
        AiBackend.entries.forEach { assertEquals(ModelStatus.WAKING, modelStatus(EngineState.Loading(it))) }
        assertEquals(ModelStatus.STUCK, modelStatus(EngineState.Stuck))
        assertEquals(ModelStatus.QUIET, modelStatus(EngineState.NotLoaded))
        AiBackend.entries.forEach { assertEquals(ModelStatus.QUIET, modelStatus(EngineState.Ready(it))) }
        assertEquals(ModelStatus.QUIET, modelStatus(EngineState.Failed("no GPU")))
    }
}
