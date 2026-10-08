package com.wingman.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteTest {

    private val schemes = listOf(Palette.Light, Palette.Dark)

    /** Every text/background pair the screens use, per scheme. */
    private fun textPairs(s: Scheme) = mapOf(
        "ink on ground" to (s.ink to s.ground),
        "ink on card" to (s.ink to s.card),
        "ink on soft violet" to (s.ink to s.softViolet),
        "muted on card" to (s.muted to s.card),
        "muted on ground" to (s.muted to s.ground),
        "accent (links) on card" to (s.accent to s.card),
        "accent on ground" to (s.accent to s.ground),
        "white on violet" to (s.onViolet to s.violet),
        "briefing body on violet" to (s.onVioletSoft to s.violet),
        "violet text on soft violet" to (s.violetText to s.softViolet),
        "violet text on card" to (s.violetText to s.card),
        "ink on sunny" to (s.onSunny to s.sunny),
        "overdue on card" to (s.overdue to s.card),
        "overdue on ground" to (s.overdue to s.ground),
        "white on danger" to (Palette.WHITE to s.danger),
        "snackbar text" to (s.onSnackbar to s.snackbar),
        "snackbar action (sunny)" to (s.sunny to s.snackbar),
        // Material's text buttons and selected days at night: the accent on the card, ink on the accent.
        "text button on card" to ((if (s.isDark) s.accent else s.violet) to s.card),
        "on primary (selected day)" to ((if (s.isDark) Palette.INK else Palette.WHITE) to s.accent),
    )

    @Test
    fun `every text pair is at least 4_5 to 1 in both themes`() {
        for (s in schemes) {
            for ((name, pair) in textPairs(s)) {
                val ratio = Palette.contrast(pair.first, pair.second)
                assertTrue("${if (s.isDark) "dark" else "light"}: $name is %.2f".format(ratio), ratio >= 4.5)
            }
        }
    }

    @Test
    fun `rings and the accent line are at least 3 to 1 against the card (non-text)`() {
        for (s in schemes) {
            assertTrue(Palette.contrast(s.accent, s.card) >= 3.0)
            assertTrue(Palette.contrast(s.overdue, s.card) >= 3.0)
            // Progress bars: the accent on a soft-violet track (Settings import, Chat "Waking up").
            assertTrue(Palette.contrast(s.accent, s.softViolet) >= 3.0)
        }
    }

    @Test
    fun `the brand colours stay the spec's`() {
        assertEquals(0xFF5B3FD9, Palette.Light.violet)
        assertEquals(0xFF5B3FD9, Palette.Dark.violet)
        assertEquals(0xFFFFD23F, Palette.Dark.sunny)
        assertEquals(0xFF1C1240, Palette.Dark.onSunny)
        assertEquals(0xFFF6F4FE, Palette.Light.ground)
        assertFalse(Palette.Light.isDark)
        assertTrue(Palette.Dark.isDark)
    }

    @Test
    fun `contrast and luminance match WCAG reference values`() {
        assertEquals(21.0, Palette.contrast(0xFFFFFFFF, 0xFF000000), 0.01)
        assertEquals(1.0, Palette.contrast(0xFF777777, 0xFF777777), 0.0001)
        assertEquals(1.0, Palette.luminance(0xFFFFFFFF), 0.0001)
        assertEquals(0.0, Palette.luminance(0xFF000000), 0.0001)
        // #767676 is the classic "just passes 4.5:1 on white" grey.
        assertEquals(4.54, Palette.contrast(0xFF767676, 0xFFFFFFFF), 0.01)
        // Order doesn't matter.
        assertEquals(Palette.contrast(Palette.INK, Palette.GROUND), Palette.contrast(Palette.GROUND, Palette.INK), 0.0)
    }
}
