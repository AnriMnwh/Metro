package app.metro.macrobenchmark

import android.view.KeyEvent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Startup plus the hot paths a player walks: every pane, the collection, the app menu and the Guide.
 * Run with `./gradlew :app:generateBaselineProfile` (docs/PERF.md); the result is merged into app/src/main.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = TARGET, includeInStartupProfile = true) {
        pressHome()
        openMetroHome()
        panDashboard()
        key(KeyEvent.KEYCODE_BUTTON_START)      // app menu on the focused tile
        key(KeyEvent.KEYCODE_BACK)
        key(KeyEvent.KEYCODE_BUTTON_SELECT)     // Guide
        key(KeyEvent.KEYCODE_BACK)
        openCollection()
        scrollCollection()
        key(KeyEvent.KEYCODE_BACK)
    }
}
