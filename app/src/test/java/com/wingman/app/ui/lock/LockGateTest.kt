package com.wingman.app.ui.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockGateTest {

    @Test
    fun `nothing of the app is shown while locked`() {
        assertFalse(LockGate.showApp(locked = true))
        assertTrue(LockGate.showApp(locked = false))
    }

    @Test
    fun `launch requests wait for the unlock`() {
        assertNull(LockGate.deliverable(locked = true, pending = "open task 12"))
        assertEquals("open task 12", LockGate.deliverable(locked = false, pending = "open task 12"))
        assertNull(LockGate.deliverable<String>(locked = false, pending = null))
    }
}
