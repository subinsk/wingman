package com.wingman.app.ui.tasks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InFlightTest {

    @Test
    fun `a key can't start twice until it finishes`() {
        val inFlight = InFlight<Long>()
        assertTrue(inFlight.tryStart(1))
        assertFalse(inFlight.tryStart(1))
        assertTrue(inFlight.tryStart(2)) // other tasks aren't blocked
        inFlight.finish(1)
        assertTrue(inFlight.tryStart(1))
    }
}
