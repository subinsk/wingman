package com.wingman.app.widget

import com.wingman.app.domain.WIDGET_MAX_ROWS

/**
 * Widget measurements from Widget.html, in dp. Plain numbers (no Android or Glance types), so the row
 * arithmetic is unit tested.
 */
object WidgetLayout {
    const val PADDING_START = 8f
    const val PADDING_TOP = 12f
    const val PADDING_END = 12f
    const val PADDING_BOTTOM = 10f

    /** The header row: the 44dp "+" button sets its height, plus 4dp below it. */
    const val HEADER_HEIGHT = 44f
    const val HEADER_GAP = 4f

    const val ROW_HEIGHT = 44f

    /** Everything that isn't a task row. */
    const val CHROME_HEIGHT = PADDING_TOP + HEADER_HEIGHT + HEADER_GAP + PADDING_BOTTOM

    /** How many 44dp rows fit in a widget [heightDp] tall: at least one, at most [WIDGET_MAX_ROWS]. */
    fun rowsFitting(heightDp: Float): Int =
        ((heightDp - CHROME_HEIGHT) / ROW_HEIGHT).toInt().coerceIn(1, WIDGET_MAX_ROWS)

    /** The height that fits exactly [rows] rows. */
    fun heightFor(rows: Int): Float = CHROME_HEIGHT + rows * ROW_HEIGHT

    /**
     * The breakpoints for `SizeMode.Responsive`: one layout per row count (1 to 5). The host picks the
     * largest that fits the widget's current size. Width doesn't change the layout, so it's the narrowest
     * width the widget can have.
     */
    const val MIN_WIDTH = 180f
    val responsiveHeights: List<Float> = (1..WIDGET_MAX_ROWS).map(::heightFor)
}
