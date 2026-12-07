package app.metro.launcher.core

import android.view.KeyEvent

/** Xbox-named controller actions. A is always CONFIRM; the firmware's controller-style setting does any swap. */
enum class PadAction { CONFIRM, BACK, MENU, VIEW, X, Y, LB, RB, LT, RT }

fun padActionOf(keyCode: Int): PadAction? = when (keyCode) {
    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> PadAction.CONFIRM
    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> PadAction.BACK
    KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> PadAction.MENU
    KeyEvent.KEYCODE_BUTTON_SELECT -> PadAction.VIEW
    KeyEvent.KEYCODE_BUTTON_X -> PadAction.X
    KeyEvent.KEYCODE_BUTTON_Y -> PadAction.Y
    KeyEvent.KEYCODE_BUTTON_L1 -> PadAction.LB
    KeyEvent.KEYCODE_BUTTON_R1 -> PadAction.RB
    KeyEvent.KEYCODE_BUTTON_L2 -> PadAction.LT
    KeyEvent.KEYCODE_BUTTON_R2 -> PadAction.RT
    else -> null
}

/**
 * Converts analog trigger axes (`AXIS_LTRIGGER`/`AXIS_BRAKE` and `AXIS_RTRIGGER`/`AXIS_GAS`) into synthetic
 * `KEYCODE_BUTTON_L2`/`R2` down/up transitions with hysteresis, while deduping devices that already emit digital
 * L2/R2 key events.
 */
class AnalogTriggers {
    private val digitalL2 = HashSet<Int>(4)
    private val digitalR2 = HashSet<Int>(4)
    private val leftDown = HashSet<Int>(4)
    private val rightDown = HashSet<Int>(4)

    /**
     * Records a digital L2/R2 event from [deviceId]. Returns true if this DOWN duplicates an active analog press on
     * the first pull of a hybrid controller, so the caller can consume the duplicate DOWN while keeping the later UP.
     */
    fun onDigital(deviceId: Int, keyCode: Int, down: Boolean): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_L2 -> {
            digitalL2.add(deviceId)
            down && leftDown.remove(deviceId)
        }
        KeyEvent.KEYCODE_BUTTON_R2 -> {
            digitalR2.add(deviceId)
            down && rightDown.remove(deviceId)
        }
        else -> false
    }

    fun onAxes(deviceId: Int, left: Float, right: Float, emit: (keyCode: Int, down: Boolean) -> Unit) {
        step(deviceId, left, digitalL2, leftDown, KeyEvent.KEYCODE_BUTTON_L2, emit)
        step(deviceId, right, digitalR2, rightDown, KeyEvent.KEYCODE_BUTTON_R2, emit)
    }

    private fun step(
        deviceId: Int,
        axis: Float,
        digital: HashSet<Int>,
        pressed: HashSet<Int>,
        keyCode: Int,
        emit: (keyCode: Int, down: Boolean) -> Unit,
    ) {
        if (deviceId in digital) return
        val wasDown = deviceId in pressed
        val next = if (wasDown) axis > RELEASE_THRESHOLD else axis >= PRESS_THRESHOLD
        if (next != wasDown) {
            if (next) pressed.add(deviceId) else pressed.remove(deviceId)
            emit(keyCode, next)
        }
    }

    fun reset() {
        leftDown.clear()
        rightDown.clear()
    }

    companion object {
        private const val PRESS_THRESHOLD = 0.5f
        private const val RELEASE_THRESHOLD = 0.25f
    }
}
