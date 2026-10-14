package com.wingman.app.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopLatchTest {

    @Test
    fun `a stop during a recording ends it`() {
        val latch = StopLatch()
        assertFalse(latch.begin(now = 1_000))
        assertFalse(latch.stopRequested)
        latch.request(now = 3_000)
        assertTrue(latch.stopRequested)
    }

    @Test
    fun `a stop just before the recording starts is kept for it`() {
        val latch = StopLatch()
        latch.request(now = 1_000)
        assertTrue(latch.begin(now = 1_300))
        assertFalse(latch.stopRequested) // nothing to poll: the recording doesn't start
    }

    @Test
    fun `an old stop doesn't cut the next recording short`() {
        val latch = StopLatch()
        latch.request(now = 1_000)
        assertFalse(latch.begin(now = 1_000 + StopLatch.PRESTART_WINDOW_MS + 1))
        assertFalse(latch.stopRequested)
    }

    @Test
    fun `a stop after the recording ended is forgotten by the end, then expires`() {
        val latch = StopLatch()
        latch.begin(now = 0)
        latch.end()
        assertFalse(latch.stopRequested)
        latch.request(now = 10_000) // tapped Stop after it had stopped on its own
        assertFalse(latch.stopRequested)
        assertFalse(latch.begin(now = 60_000))
    }

    @Test
    fun `end clears a stop that came during the recording`() {
        val latch = StopLatch()
        latch.begin(now = 0)
        latch.request(now = 500)
        latch.end()
        assertFalse(latch.begin(now = 600))
        assertFalse(latch.stopRequested)
    }

    @Test
    fun `a stop while the mic is still opening ends the recording at its first poll`() {
        val latch = StopLatch()
        assertFalse(latch.begin(now = 0)) // record() got going, the mic isn't open yet
        latch.request(now = 40)
        assertTrue(latch.stopRequested) // the capture loop stops at once instead of running to the max length
    }

    @Test
    fun `a stop exactly at the window's edge is still kept`() {
        val latch = StopLatch()
        latch.request(now = 5_000)
        assertTrue(latch.begin(now = 5_000 + StopLatch.PRESTART_WINDOW_MS))
    }

    @Test
    fun `a stop timestamped after begin (clock read earlier) isn't taken as a prestart stop`() {
        val latch = StopLatch()
        latch.request(now = 2_000)
        assertFalse(latch.begin(now = 1_999))
    }
}
