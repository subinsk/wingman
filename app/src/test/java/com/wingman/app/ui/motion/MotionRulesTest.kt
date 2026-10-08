package com.wingman.app.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionRulesTest {

    @Test
    fun `cards stagger 40 ms apart and stop waiting after the eighth`() {
        assertEquals(0, MotionRules.staggerDelay(0))
        assertEquals(40, MotionRules.staggerDelay(1))
        assertEquals(120, MotionRules.staggerDelay(3))
        assertEquals(320, MotionRules.staggerDelay(8))
        assertEquals(320, MotionRules.staggerDelay(30))
        assertEquals(0, MotionRules.staggerDelay(-1))
    }

    @Test
    fun `only cards composed during the first load play the entrance`() {
        assertTrue(MotionRules.shouldEnter(0))
        assertTrue(MotionRules.shouldEnter(MotionRules.ENTRANCE_WINDOW_MS))
        assertFalse(MotionRules.shouldEnter(MotionRules.ENTRANCE_WINDOW_MS + 1))
        assertFalse(MotionRules.shouldEnter(-5))
    }

    @Test
    fun `remove animations is a duration scale of zero`() {
        assertTrue(MotionRules.reduced(0f))
        assertFalse(MotionRules.reduced(0.5f))
        assertFalse(MotionRules.reduced(1f))
        assertFalse(MotionRules.reduced(10f))
        assertEquals(0L, MotionRules.scaledDelay(450, reduced = true))
        assertEquals(450L, MotionRules.scaledDelay(450, reduced = false))
    }

    @Test
    fun `the duration tokens are short, medium and long`() {
        assertEquals(150, Motion.SHORT)
        assertTrue(Motion.MEDIUM in 250..300)
        assertEquals(400, Motion.LONG)
    }

    @Test
    fun `typing dots bounce in turn and rest at the end of the cycle`() {
        // Dot 0 peaks at 20% of the cycle, dot 1 at 40%, dot 2 at 60%.
        assertEquals(1f, dotBounce(0.2f, 0), 0.001f)
        assertEquals(1f, dotBounce(0.4f, 1), 0.001f)
        assertEquals(1f, dotBounce(0.6f, 2), 0.001f)
        // Each is at rest outside its window.
        assertEquals(0f, dotBounce(0.5f, 0), 0f)
        assertEquals(0f, dotBounce(0.1f, 1), 0f)
        assertEquals(0f, dotBounce(0.9f, 2), 0f)
        // All three rest in the last fifth.
        for (i in 0..2) assertEquals(0f, dotBounce(0.85f, i), 0f)
        // Never below 0 or above 1.
        var p = 0f
        while (p <= 1f) {
            for (i in 0..2) assertTrue(dotBounce(p, i) in 0f..1f)
            p += 0.01f
        }
    }
}
