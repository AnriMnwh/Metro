package app.metro.launcher.core

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalogTriggersTest {

    @Test
    fun `hysteresis presses at 0_5 and releases at 0_25`() {
        val triggers = AnalogTriggers()
        val events = mutableListOf<Pair<Int, Boolean>>()

        triggers.onAxes(deviceId = 1, left = 0.4f, right = 0f) { k, d -> events += k to d }
        assertEquals(emptyList<Pair<Int, Boolean>>(), events)

        triggers.onAxes(deviceId = 1, left = 0.5f, right = 0f) { k, d -> events += k to d }
        assertEquals(listOf(KeyEvent.KEYCODE_BUTTON_L2 to true), events)

        // Remains held inside the hysteresis band.
        triggers.onAxes(deviceId = 1, left = 0.3f, right = 0.8f) { k, d -> events += k to d }
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_BUTTON_L2 to true,
                KeyEvent.KEYCODE_BUTTON_R2 to true,
            ),
            events,
        )

        triggers.onAxes(deviceId = 1, left = 0.25f, right = 0.1f) { k, d -> events += k to d }
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_BUTTON_L2 to true,
                KeyEvent.KEYCODE_BUTTON_R2 to true,
                KeyEvent.KEYCODE_BUTTON_L2 to false,
                KeyEvent.KEYCODE_BUTTON_R2 to false,
            ),
            events,
        )
    }

    @Test
    fun `digital trigger suppresses analog synthesis for that device and dedupes first pull`() {
        val triggers = AnalogTriggers()
        val events = mutableListOf<Pair<Int, Boolean>>()

        // Hybrid pad: analog crosses 0.5f before digital L2 DOWN arrives on the first pull.
        triggers.onAxes(deviceId = 7, left = 0.6f, right = 0f) { k, d -> events += k to d }
        assertEquals(listOf(KeyEvent.KEYCODE_BUTTON_L2 to true), events)
        // Duplicate digital DOWN is consumed; subsequent digital UP is passed through.
        assertTrue(triggers.onDigital(deviceId = 7, keyCode = KeyEvent.KEYCODE_BUTTON_L2, down = true))
        assertFalse(triggers.onDigital(deviceId = 7, keyCode = KeyEvent.KEYCODE_BUTTON_L2, down = false))

        // Future presses on the same device use digital only (no analog synthesis).
        triggers.onAxes(deviceId = 7, left = 1.0f, right = 1.0f) { k, d -> events += k to d }
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_BUTTON_L2 to true,
                KeyEvent.KEYCODE_BUTTON_R2 to true,
            ),
            events,
        )
        assertFalse(triggers.onDigital(deviceId = 7, keyCode = KeyEvent.KEYCODE_BUTTON_L2, down = true))
    }

    @Test
    fun `multi-device analog triggers are isolated per deviceId`() {
        val triggers = AnalogTriggers()
        val events = mutableListOf<Pair<Int, Boolean>>()

        triggers.onAxes(deviceId = 1, left = 0.9f, right = 0f) { k, d -> events += k to d }
        // Idle axes from a second controller must not release device 1's held trigger.
        triggers.onAxes(deviceId = 2, left = 0f, right = 0f) { k, d -> events += k to d }
        assertEquals(listOf(KeyEvent.KEYCODE_BUTTON_L2 to true), events)

        triggers.onAxes(deviceId = 1, left = 0f, right = 0f) { k, d -> events += k to d }
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_BUTTON_L2 to true,
                KeyEvent.KEYCODE_BUTTON_L2 to false,
            ),
            events,
        )
    }

    @Test
    fun `reset clears active analog press`() {
        val triggers = AnalogTriggers()
        val events = mutableListOf<Pair<Int, Boolean>>()

        triggers.onAxes(deviceId = 2, left = 1.0f, right = 0f) { k, d -> events += k to d }
        triggers.reset()
        triggers.onAxes(deviceId = 2, left = 0f, right = 0f) { k, d -> events += k to d }
        assertEquals(listOf(KeyEvent.KEYCODE_BUTTON_L2 to true), events)
    }
}
