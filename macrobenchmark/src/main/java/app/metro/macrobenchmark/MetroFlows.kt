package app.metro.macrobenchmark

import android.os.SystemClock
import android.view.KeyEvent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

/** The launcher under test. Its `benchmark` build type shares the applicationId with debug and release. */
const val TARGET = "app.metro.launcher"

/** Text of the Home tile and the collection title (`HomePane.COLLECTION_TITLE`). */
private const val COLLECTION_TITLE = "Games & apps"

/** Longest Metro transition is the 350 ms pane slide; keys are spaced so each one animates to the end. */
private const val SETTLE_MS = 400L

fun MacrobenchmarkScope.key(code: Int, times: Int = 1) = repeat(times) {
    device.pressKeyCode(code)
    SystemClock.sleep(SETTLE_MS)
}

/** Brings Metro to the front on a clean Home pane. B never leaves Metro, so extra presses are harmless. */
fun MacrobenchmarkScope.openMetroHome() {
    startActivityAndWait()
    key(KeyEvent.KEYCODE_BACK, times = 3)
    check(device.wait(Until.hasObject(By.text(COLLECTION_TITLE)), 5_000)) { "Metro Home did not appear" }
}

/** Opens "Games & apps" from Home and leaves the grid with D-pad focus. */
fun MacrobenchmarkScope.openCollection() {
    val tile = device.wait(Until.findObject(By.text(COLLECTION_TITLE)), 5_000)
        ?: error("\"$COLLECTION_TITLE\" tile not found on Home")
    tile.click()
    SystemClock.sleep(SETTLE_MS)
    // The first key after a touch only restores focus (FocusMemory); it must not count as a scroll step.
    key(KeyEvent.KEYCODE_DPAD_RIGHT)
}

/** Pages the collection grid with the triggers and walks it with the D-pad, then returns to Home. */
fun MacrobenchmarkScope.scrollCollection() {
    key(KeyEvent.KEYCODE_BUTTON_R2, times = 5)
    key(KeyEvent.KEYCODE_BUTTON_L2, times = 5)
    key(KeyEvent.KEYCODE_DPAD_RIGHT, times = 12)
    key(KeyEvent.KEYCODE_DPAD_LEFT, times = 12)
}

/** Crosses every pane with the bumpers, then sweeps Home and its neighbours with the D-pad. */
fun MacrobenchmarkScope.panDashboard() {
    key(KeyEvent.KEYCODE_BUTTON_R1, times = 4)
    key(KeyEvent.KEYCODE_BUTTON_L1, times = 4)
    key(KeyEvent.KEYCODE_DPAD_RIGHT, times = 10)
    key(KeyEvent.KEYCODE_DPAD_LEFT, times = 14)
}
