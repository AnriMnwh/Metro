package app.metro.launcher

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * The Home layout lands on the measured 2014 anchors, in design px (1920x1080; one design px is window height / 1080).
 * Catches: a token or shell change that shifts the pane strip, the hero, the recents row, the pivot or the chrome
 * off the reference grid (the strip no longer anchoring Home at the left margin, the clock losing its right margin).
 */
@RunWith(AndroidJUnit4::class)
class LayoutSpecTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        rule.showMetro()
        // Precondition: a 16:9 window, so the 1920-wide design canvas fills it exactly. The root is measured in the
        // test's own dp; convert to window px.
        val root = rule.onRoot().getUnclippedBoundsInRoot()
        val d = rule.density.density
        assertNear("root width in design px", 1920f, (root.right - root.left).value / (root.bottom - root.top).value * 1080f)
        assertNear("root height in px", rule.activity.window.decorView.height.toFloat(), (root.bottom - root.top).value * d)
    }

    @Test
    fun heroAndFirstRecentSitOnTheGrid() {
        assertRect("hero", Rect(99f, 291f, 957f, 717f))
        assertRect("recent-0", Rect(99f, 723f, 309f, 933f))
    }

    @Test
    fun pivotStartsAtTheLeftMargin() {
        assertNear("pivot left", 99f, design("pivot").left)
    }

    @Test
    fun clockEndsAtTheRightMargin() {
        assertNear("clock right", 1824f, design("clock").right)
    }

    @Test
    fun notificationSquareSitsInTheTopLeftChrome() {
        assertRect("chrome-notifications", Rect(99f, 63f, 153f, 117f))
    }

    /** Nodes inside MetroTheme report their bounds in its dp, which is the design px. */
    private fun design(tag: String): Rect {
        val b = rule.onNode(hasTestTag(tag)).getUnclippedBoundsInRoot()
        return Rect(b.left.value, b.top.value, b.right.value, b.bottom.value)
    }

    private fun assertRect(tag: String, expected: Rect) {
        val b = design(tag)
        assertNear("$tag left", expected.left, b.left)
        assertNear("$tag top", expected.top, b.top)
        assertNear("$tag right", expected.right, b.right)
        assertNear("$tag bottom", expected.bottom, b.bottom)
    }

    private fun assertNear(what: String, expected: Float, actual: Float) {
        if (abs(expected - actual) > TOLERANCE) assertEquals(what, expected, actual, 0f)
    }

    private companion object {
        /** Rounding of design px to window px. */
        const val TOLERANCE = 1f
    }
}
