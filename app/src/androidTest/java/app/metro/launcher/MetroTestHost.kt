package app.metro.launcher

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.ui.components.PreviewGraph
import kotlinx.coroutines.runBlocking

typealias MetroRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

/**
 * Shows the real [MetroHost] over [PreviewGraph] in a full-screen, edge-to-edge window, out of touch mode (as with a
 * gamepad), with setup done and every feature on. Returns the nav model so tests can read the nav state.
 */
fun MetroRule.showMetro(prefs: LauncherPrefs = LauncherPrefs(setupDone = true)): NavModel {
    runBlocking { PreviewGraph.settings.update { prefs } }
    val nav = NavModel()
    InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    runOnUiThread {
        activity.enableEdgeToEdge()
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    setContent {
        MetroHost(PreviewGraph, PreviewGraph.settings.prefs.collectAsState(initial = null), nav)
    }
    waitUntil(5_000) { nav.state.value.panes.isNotEmpty() }
    waitForIdle()
    return nav
}

/** One full press of [keyCode], as a gamepad sends it, then lets the UI settle. */
fun MetroRule.press(keyCode: Int) {
    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
    waitForIdle()
}
