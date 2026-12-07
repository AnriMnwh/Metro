package app.metro.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideHoldTest {
    private val m2 = ANDROID_KEYCODE_BUTTON_C
    private val a = 96

    @Test
    fun `short press and stale timer open nothing`() {
        // Bug: a tap of M2 (a game button) pops the Guide; or the timer from an earlier press fires after release.
        val g = GuideHold()
        assertEquals(HoldOut.ARM, g.onKey(m2, true, 0, true, true))
        assertEquals(HoldOut.DISARM, g.onKey(m2, false, 0, true, true))
        assertFalse(g.onTimer(true))
    }

    @Test
    fun `hold opens once and repeats do not re-arm`() {
        // Bug: key repeats while held restart the timer, so the Guide never opens or toggles repeatedly.
        val g = GuideHold()
        assertEquals(HoldOut.ARM, g.onKey(m2, true, 0, true, true))
        assertEquals(HoldOut.NONE, g.onKey(m2, true, 1, true, true))
        assertTrue(g.onTimer(true))
        assertFalse(g.onTimer(true))
        assertEquals(HoldOut.NONE, g.onKey(m2, false, 0, true, true))
    }

    @Test
    fun `chord cancels and virtual or inactive presses are ignored`() {
        // Bug: M2 used as a modifier pops the Guide; an injected (virtual) M2 or a press with the feature off arms it.
        val chord = GuideHold()
        chord.onKey(m2, true, 0, true, true)
        assertEquals(HoldOut.DISARM, chord.onKey(a, true, 0, true, true))
        assertFalse(chord.onTimer(true))

        val cases = listOf("virtual device" to (false to true), "feature off or locked" to (true to false))
        for ((name, c) in cases) {
            val g = GuideHold()
            assertEquals(name, HoldOut.NONE, g.onKey(m2, true, 0, c.first, c.second))
            assertFalse(name, g.onTimer(true))
        }
    }

    @Test
    fun `lock between DOWN and timer opens nothing`() {
        // Bug (security finding 1): the Guide opens above the lock screen when the device locks during the hold.
        val g = GuideHold()
        g.onKey(m2, true, 0, true, true)
        assertFalse(g.onTimer(active = false))
    }

    @Test
    fun `two-key and three-key chords arm only when all keys held`() {
        val g = GuideHold()
        val l3r3 = GuideTrigger.L3_R3.keys
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBL, true, 0, true, true, l3r3))
        assertEquals(HoldOut.ARM, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBR, true, 0, true, true, l3r3))
        assertTrue(g.onTimer(true))
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBL, false, 0, true, true, l3r3))
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBR, false, 0, true, true, l3r3))

        val g3 = GuideHold()
        val three = GuideTrigger.L1_R1_SELECT.keys
        assertEquals(HoldOut.NONE, g3.onKey(ANDROID_KEYCODE_BUTTON_L1, true, 0, true, true, three))
        assertEquals(HoldOut.NONE, g3.onKey(ANDROID_KEYCODE_BUTTON_R1, true, 0, true, true, three))
        assertEquals(HoldOut.ARM, g3.onKey(ANDROID_KEYCODE_BUTTON_SELECT, true, 0, true, true, three))
        // Releasing one key or pressing a stray key disarms.
        assertEquals(HoldOut.DISARM, g3.onKey(ANDROID_KEYCODE_BUTTON_R1, false, 0, true, true, three))
        assertFalse(g3.onTimer(true))

        val stray = GuideHold()
        stray.onKey(ANDROID_KEYCODE_BUTTON_SELECT, true, 0, true, true, GuideTrigger.SELECT_START.keys)
        assertEquals(HoldOut.ARM, stray.onKey(ANDROID_KEYCODE_BUTTON_START, true, 0, true, true, GuideTrigger.SELECT_START.keys))
        assertEquals(HoldOut.DISARM, stray.onKey(a, true, 0, true, true, GuideTrigger.SELECT_START.keys))
        assertFalse(stray.onTimer(true))
    }

    @Test
    fun `effectiveGuideTrigger defaults and RP6 gating`() {
        assertEquals(GuideTrigger.M2, LauncherPrefs().effectiveGuideTrigger(isRp6 = true))
        assertEquals(GuideTrigger.L3_R3, LauncherPrefs().effectiveGuideTrigger(isRp6 = false))
        assertEquals(GuideTrigger.L3_R3, LauncherPrefs(guideTrigger = GuideTrigger.M2).effectiveGuideTrigger(isRp6 = false))
        assertEquals(GuideTrigger.SELECT_START, LauncherPrefs(guideTrigger = GuideTrigger.SELECT_START).effectiveGuideTrigger(isRp6 = false))
    }

    @Test
    fun `onTimer, stray key, and reset clear held chord keys`() {
        val g = GuideHold()
        val chord = GuideTrigger.L3_R3.keys
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBL, true, 0, true, true, chord))
        assertEquals(HoldOut.ARM, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBR, true, 0, true, true, chord))
        assertTrue(g.onTimer(true))
        // After timer fires, bouncing THUMBR alone must not re-arm.
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBR, true, 0, true, true, chord))
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBR, false, 0, true, true, chord))

        // Stray non-trigger key pressed while !armed clears partial held chord.
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBL, true, 0, true, true, chord))
        assertEquals(HoldOut.NONE, g.onKey(a, true, 0, true, true, chord))
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBR, true, 0, true, true, chord))
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBR, false, 0, true, true, chord))

        // reset() clears held and armed.
        assertEquals(HoldOut.NONE, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBL, true, 0, true, true, chord))
        assertEquals(HoldOut.ARM, g.onKey(ANDROID_KEYCODE_BUTTON_THUMBR, true, 0, true, true, chord))
        g.reset()
        assertFalse(g.onTimer(true))
    }
}
