package app.metro.launcher

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metro.launcher.core.Feature
import app.metro.launcher.core.Pane
import app.metro.launcher.ui.components.PreviewGraph
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The five-pane strip: Pins, Home, Activity, What's on, Store.
 * Catches: LB/RB or the D-pad skipping or sticking on a pane (an optional pane missing from geometric focus search),
 * the pivot highlighting a different pane than the one shown, and switching a feature off stranding the user on a
 * pane that no longer exists.
 */
@RunWith(AndroidJUnit4::class)
class PaneNavTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavModel

    @Before
    fun setUp() {
        nav = rule.showMetro()
        assertEquals("all five panes present", STRIP, nav.state.value.panes)
        assertPane(Pane.HOME)
    }

    @Test
    fun bumpersWalkTheWholeStripAndStopAtTheEnds() {
        // From Home: LB once to Pins, then RB through every pane to Store.
        rule.press(KeyEvent.KEYCODE_BUTTON_L1)
        assertPane(Pane.PINS)
        rule.press(KeyEvent.KEYCODE_BUTTON_L1)
        assertPane(Pane.PINS)
        for (pane in STRIP.drop(1)) {
            rule.press(KeyEvent.KEYCODE_BUTTON_R1)
            assertPane(pane)
        }
        rule.press(KeyEvent.KEYCODE_BUTTON_R1)
        assertPane(Pane.STORE)
    }

    @Test
    fun dpadCrossesEveryPaneInOrder() {
        // Home → Store, then all the way back to Pins.
        assertEquals(STRIP.drop(2), walk(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(STRIP.reversed().drop(1), walk(KeyEvent.KEYCODE_DPAD_LEFT))
    }

    @Test
    fun switchingActivityOffWhileOnItLandsOnHomeHero() {
        rule.press(KeyEvent.KEYCODE_BUTTON_R1)
        assertPane(Pane.ACTIVITY)
        runBlocking { PreviewGraph.settings.update { it.copy(featuresOff = it.featuresOff + Feature.ACTIVITY.key) } }
        rule.waitUntil(5_000) { Pane.ACTIVITY !in nav.state.value.panes }
        rule.waitForIdle()
        assertPane(Pane.HOME)
        rule.onNode(hasTestTag("hero")).assertIsFocused()
    }

    @Test
    fun upToChromeAndBackDownReturnsToPane() {
        rule.onNode(hasTestTag("hero")).assertIsFocused()

        // Up from Home hero reaches Profile chip ("P"); Down returns to the hero.
        rule.press(KeyEvent.KEYCODE_DPAD_UP)
        rule.onNode(hasTestTag("chrome-profile")).assertIsFocused()
        rule.press(KeyEvent.KEYCODE_DPAD_DOWN)
        rule.onNode(hasTestTag("hero")).assertIsFocused()

        // Up to Profile chip, Left to Notifications, Down returns to the hero.
        rule.press(KeyEvent.KEYCODE_DPAD_UP)
        rule.press(KeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNode(hasTestTag("chrome-notifications")).assertIsFocused()
        rule.press(KeyEvent.KEYCODE_DPAD_DOWN)
        rule.onNode(hasTestTag("hero")).assertIsFocused()
    }

    /** Presses [keyCode] until the pane stops changing at the end of the strip; returns the panes visited in order. */
    private fun walk(keyCode: Int): List<Pane> {
        val visited = mutableListOf(nav.state.value.pane)
        var unchanged = 0
        while (unchanged < MAX_PRESSES_PER_PANE) {
            rule.press(keyCode)
            val pane = nav.state.value.pane
            if (pane != visited.last()) {
                visited += pane
                pivotTitle(pane).assertIsSelected()
                unchanged = 0
            } else {
                unchanged++
            }
        }
        return visited.drop(1)
    }

    private fun assertPane(pane: Pane) {
        assertEquals(pane, nav.state.value.pane)
        pivotTitle(pane).assertIsSelected()
    }

    private fun pivotTitle(pane: Pane) = rule.onNode(hasText(TITLES.getValue(pane)) and hasAnyAncestor(hasTestTag("pivot")))

    private companion object {
        val STRIP = listOf(Pane.PINS, Pane.HOME, Pane.ACTIVITY, Pane.WHATS_ON, Pane.STORE)
        val TITLES = mapOf(
            Pane.PINS to "Pins", Pane.HOME to "Home", Pane.ACTIVITY to "Activity",
            Pane.WHATS_ON to "What's on", Pane.STORE to "Store",
        )

        /** More presses than the widest pane has columns: if the pane has not changed by then, focus is stuck. */
        const val MAX_PRESSES_PER_PANE = 12
    }
}
