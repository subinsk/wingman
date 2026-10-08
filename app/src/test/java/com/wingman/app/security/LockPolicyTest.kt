package com.wingman.app.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockPolicyTest {

    @Test
    fun `more than a minute away re-locks`() {
        assertTrue(shouldRelock(enabled = true, backgroundedAt = 1_000, now = 1_000 + 60_001))
        assertTrue(shouldRelock(enabled = true, backgroundedAt = 0, now = 10 * 60_000))
    }

    @Test
    fun `a minute or less doesn't`() {
        assertFalse(shouldRelock(enabled = true, backgroundedAt = 1_000, now = 1_000 + 60_000))
        assertFalse(shouldRelock(enabled = true, backgroundedAt = 1_000, now = 1_500))
    }

    @Test
    fun `never when the lock is off, or the app never left`() {
        assertFalse(shouldRelock(enabled = false, backgroundedAt = 0, now = 10 * 60_000))
        assertFalse(shouldRelock(enabled = true, backgroundedAt = null, now = 10 * 60_000))
    }

    @Test
    fun `the timeout can be changed`() {
        assertTrue(shouldRelock(enabled = true, backgroundedAt = 0, now = 5_001, after = 5_000))
        assertFalse(shouldRelock(enabled = true, backgroundedAt = 0, now = 5_000, after = 5_000))
        assertTrue(RELOCK_AFTER_MS == 60_000L)
    }
}
