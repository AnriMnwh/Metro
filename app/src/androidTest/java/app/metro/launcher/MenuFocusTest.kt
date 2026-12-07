package app.metro.launcher

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metro.launcher.core.Overlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Start menu focus round trip from the hero.
 * Catches: B on the "Manage app" page closing the whole menu (or leaving focus on a vanished row) instead of going
 * back to the main page on "Manage app", and closing the menu dropping focus instead of returning it to the tile.
 */
@RunWith(AndroidJUnit4::class)
class MenuFocusTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavModel

    @Before
    fun setUp() {
        nav = rule.showMetro()
        rule.onNode(hasTestTag("hero")).assertIsFocused()
    }

    @Test
    fun backFromManageReturnsToManageAppThenToTheTile() {
        rule.press(KeyEvent.KEYCODE_BUTTON_START)
        assertTrue("Start opens the app menu", nav.state.value.overlays.lastOrNull() is Overlay.AppMenu)

        var presses = 0
        while (!isFocused(MANAGE) && presses++ < MAX_ROWS) rule.press(KeyEvent.KEYCODE_DPAD_DOWN)
        rule.onNode(hasText(MANAGE)).assertIsFocused()

        rule.press(KeyEvent.KEYCODE_BUTTON_A)
        rule.onNode(hasText("App info")).assertExists()
        assertEquals("Manage page is still the app menu", 1, nav.state.value.overlays.size)

        rule.press(KeyEvent.KEYCODE_BUTTON_B)
        assertTrue("B on Manage keeps the menu open", nav.state.value.overlays.lastOrNull() is Overlay.AppMenu)
        rule.onNode(hasText("App info")).assertDoesNotExist()
        rule.onNode(hasText(MANAGE)).assertIsFocused()

        rule.press(KeyEvent.KEYCODE_BUTTON_B)
        rule.waitUntil(2_000) { nav.state.value.overlays.isEmpty() }
        rule.waitForIdle()
        rule.onNode(hasTestTag("hero")).assertIsFocused()
    }

    private fun isFocused(text: String): Boolean =
        rule.onAllNodes(hasText(text) and SemanticsMatcher.expectValue(SemanticsProperties.Focused, true))
            .fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val MANAGE = "Manage app"
        const val MAX_ROWS = 8
    }
}
