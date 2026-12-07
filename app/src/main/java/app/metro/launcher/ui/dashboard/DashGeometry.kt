package app.metro.launcher.ui.dashboard

import kotlin.math.max

/**
 * Horizontal geometry of the dashboard strip, in design px. The strip is a left margin, then the panes of [widths]
 * separated by [gap], then enough trailing room for the last pane to reach its anchor. A pane's anchor puts its left
 * edge at the margin; with an item focused, the target moves just enough to keep that item between [margin] and
 * `viewport − keepRightInset`.
 */
internal class DashGeometry(
    private val viewport: Float,
    private val widths: List<Float>,
    private val margin: Float,
    private val gap: Float,
    private val keepRightInset: Float,
) {
    private val lefts: FloatArray = FloatArray(widths.size).also { out ->
        var x = margin
        for (i in widths.indices) {
            out[i] = x
            x += widths[i] + gap
        }
    }

    /** Room after the last pane so it can be scrolled to its anchor. */
    val trailing: Float = if (widths.isEmpty()) 0f else max(0f, viewport - margin - widths.last())

    private val contentWidth: Float = if (widths.isEmpty()) 0f else lefts.last() + widths.last() + trailing

    val maxScroll: Float = max(0f, contentWidth - viewport)

    /** Strip x of pane [index]'s left edge. */
    fun paneLeft(index: Int): Float = lefts[index]

    /** Scroll that puts pane [index]'s left edge at the margin, clamped to the strip. */
    fun anchor(index: Int): Float = if (index !in widths.indices) 0f else (lefts[index] - margin).coerceIn(0f, maxScroll)

    /** Scroll for pane [index] with the pane-local item [itemLeft]..[itemRight] focused, kept fully on screen. */
    fun target(index: Int, itemLeft: Float, itemRight: Float): Float {
        if (index !in widths.indices) return 0f
        var t = anchor(index)
        val left = lefts[index] + itemLeft
        val right = lefts[index] + itemRight
        val keepRight = viewport - keepRightInset
        if (right - t > keepRight) t = right - keepRight
        if (left - t < margin) t = left - margin
        return t.coerceIn(0f, maxScroll)
    }

    /** Index of the pane whose anchor is nearest to scroll [x]; for touch flings, [direction] picks the next one. */
    fun settle(x: Float, direction: Int): Int {
        if (widths.isEmpty()) return 0
        val anchors = widths.indices.map(::anchor)
        return when {
            direction > 0 -> anchors.indexOfFirst { it > x + 1f }.takeIf { it >= 0 } ?: anchors.lastIndex
            direction < 0 -> anchors.indexOfLast { it < x - 1f }.takeIf { it >= 0 } ?: 0
            else -> anchors.indices.minBy { kotlin.math.abs(anchors[it] - x) }
        }
    }
}
