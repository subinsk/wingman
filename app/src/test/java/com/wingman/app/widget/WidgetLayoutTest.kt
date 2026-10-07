package com.wingman.app.widget

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class WidgetLayoutTest {

    @Test
    fun `chrome is the mockup's padding plus the header`() {
        // 12 top + 44 header + 4 gap + 10 bottom.
        assertEquals(70f, WidgetLayout.CHROME_HEIGHT)
        assertEquals(290f, WidgetLayout.heightFor(5)) // the mockup's five-row card
    }

    @Test
    fun `rows that fit, at the breakpoints and between them`() {
        assertEquals(1, WidgetLayout.rowsFitting(114f))
        assertEquals(1, WidgetLayout.rowsFitting(157.9f))
        assertEquals(2, WidgetLayout.rowsFitting(158f))
        assertEquals(3, WidgetLayout.rowsFitting(202f))
        assertEquals(4, WidgetLayout.rowsFitting(289f))
        assertEquals(5, WidgetLayout.rowsFitting(290f))
    }

    @Test
    fun `never fewer than one row or more than five`() {
        assertEquals(1, WidgetLayout.rowsFitting(40f))
        assertEquals(1, WidgetLayout.rowsFitting(0f))
        assertEquals(5, WidgetLayout.rowsFitting(800f))
    }

    @Test
    fun `each responsive breakpoint fits exactly its row count`() {
        assertEquals(listOf(114f, 158f, 202f, 246f, 290f), WidgetLayout.responsiveHeights)
        WidgetLayout.responsiveHeights.forEachIndexed { i, h -> assertEquals(i + 1, WidgetLayout.rowsFitting(h)) }
    }

    @Test
    fun `the provider's minimum height fits the one-row layout`() {
        // Gradle runs unit tests from the module directory.
        val xml = File("src/main/res/xml/wingman_widget_info.xml").readText()
        fun dp(attr: String) = Regex("""android:$attr="(\d+)dp"""").find(xml)!!.groupValues[1].toFloat()
        assertEquals(WidgetLayout.heightFor(1), dp("minHeight"))
        assertEquals(WidgetLayout.heightFor(1), dp("minResizeHeight"))
    }
}
