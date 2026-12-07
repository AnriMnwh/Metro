package app.metro.launcher.ui.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashGeometryTest {
    // Pins (3 columns), Home with pins, a 2,580-wide Activity pane, Store.
    private val geometry = DashGeometry(
        viewport = 1920f, widths = listOf(642f, 1506f, 2580f, 1122f), margin = 99f, gap = 60f, keepRightInset = 60f,
    )
    private val activity = 2

    private fun onScreen(paneLocalLeft: Float, paneLocalRight: Float): Pair<Float, Float> {
        val t = geometry.target(activity, paneLocalLeft, paneLocalRight)
        val left = geometry.paneLeft(activity)
        return (left + paneLocalLeft - t) to (left + paneLocalRight - t)
    }

    // Bug: an item in a wide pane is focused off-screen (the strip only scrolls to pane anchors).
    @Test fun focusedItemInWidePaneStaysBetweenMarginAndRightEdge() {
        // Screenshots at x=1824 are past the right edge at the pane's anchor.
        val (farLeft, farRight) = onScreen(1824f, 1824f + 758f)
        assertTrue("left $farLeft", farLeft >= 99f)
        assertTrue("right $farRight", farRight <= 1860f)

        // Coming back to the profile block returns to the anchor: the pane's left edge on the margin.
        val (nearLeft, _) = onScreen(0f, 426f)
        assertEquals(99f, nearLeft, 0.01f)
    }

    // Bug: the last pane cannot be brought to its anchor because the strip ends too early.
    @Test fun lastPaneReachesItsAnchor() {
        val store = 3
        assertEquals(geometry.paneLeft(store) - 99f, geometry.anchor(store), 0.01f)
    }

    @Test fun wideAndNarrowViewportsKeepItemsInView() {
        for (viewport in listOf(1080f, 1440f, 1920f, 2400f)) {
            val g = DashGeometry(
                viewport = viewport, widths = listOf(642f, 1506f, 2580f, 1122f),
                margin = 120f, gap = 60f, keepRightInset = 90f,
            )
            val t = g.target(2, 1824f, 1824f + 758f)
            val left = g.paneLeft(2) + 1824f - t
            val right = g.paneLeft(2) + 1824f + 758f - t
            assertTrue("viewport=$viewport left=$left", left >= 120f - 0.01f)
            assertTrue("viewport=$viewport right=$right", right <= viewport - 90f + 0.01f)
        }
    }
}
