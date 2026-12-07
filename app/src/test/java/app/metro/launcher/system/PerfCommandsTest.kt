package app.metro.launcher.system

import app.metro.launcher.core.FanMode
import app.metro.launcher.core.PerfMode
import app.metro.launcher.core.RetroidControl
import app.metro.launcher.core.RetroidValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PerfCommandsTest {

    /** Bug: a profile or fan choice sends the wrong raw value (or the wrong key) as root. */
    @Test
    fun writesSendTheExactKeyAndRawValue() {
        val perf = mapOf(
            PerfMode.STANDARD to "settings put system performance_mode 0",
            PerfMode.PERFORMANCE to "settings put system performance_mode 1",
            PerfMode.HIGH to "settings put system performance_mode 2",
        )
        perf.forEach { (mode, cmd) -> assertEquals(mode.name, cmd, PerfCommands.write(mode).text) }
        val fan = mapOf(
            FanMode.OFF to "settings put system fan_mode 0",
            FanMode.QUIET to "settings put system fan_mode 1",
            FanMode.SMART to "settings put system fan_mode 4",
            FanMode.SPORT to "settings put system fan_mode 5",
        )
        fan.forEach { (mode, cmd) -> assertEquals(mode.name, cmd, PerfCommands.write(mode).text) }
        // Refresh: min before peak (the stock tile's order). Controller style: all three keys.
        val p = "settings put system "
        val retroid = mapOf(
            RetroidValue.HZ_60 to listOf("${p}min_refresh_rate 60.0", "${p}peak_refresh_rate 60.0"),
            RetroidValue.HZ_120 to listOf("${p}min_refresh_rate 120.00001", "${p}peak_refresh_rate 120.00001"),
            RetroidValue.STYLE_XBOX to listOf(
                "${p}temp_abxy_layout_mode 0", "${p}flip_button_layout 1", "${p}no_create_gamepad_button_layout 0",
            ),
            RetroidValue.STYLE_RETRO to listOf(
                "${p}temp_abxy_layout_mode 1", "${p}flip_button_layout 0", "${p}no_create_gamepad_button_layout 0",
            ),
            RetroidValue.TRIGGER_ANALOG to listOf("${p}trigger_input_mode 0"),
            RetroidValue.TRIGGER_DIGITAL to listOf("${p}trigger_input_mode 1"),
            RetroidValue.TRIGGER_BOTH to listOf("${p}trigger_input_mode 2"),
            RetroidValue.CHARGE_LIMIT_OFF to listOf("${p}percent_80_charge_limit 0"),
            RetroidValue.CHARGE_LIMIT_ON to listOf("${p}percent_80_charge_limit 1"),
            RetroidValue.BYPASS_OFF to listOf("${p}is_charging_separation 0"),
            RetroidValue.BYPASS_ON to listOf("${p}is_charging_separation 1"),
            RetroidValue.LED_OFF to listOf("${p}joystick_light_enabled 0,0"),
            RetroidValue.LED_ON to listOf("${p}joystick_light_enabled 1,1"),
        )
        retroid.forEach { (v, cmds) -> assertEquals(v.name, cmds, PerfCommands.retroidWrite(v).map { it.text }) }
    }

    /** Bug: a read-back of each written value fails to parse back to the same mode, so every set reports failure. */
    @Test
    fun readBackRoundTripsWithShellNoise() {
        PerfMode.entries.forEach { assertEquals(it, PerfCommands.parseMode(" ${it.raw}\n")) }
        FanMode.entries.forEach { assertEquals(it, PerfCommands.parseFan("${it.raw}\r\n")) }
    }

    /** Bug: garbage or an unknown value read back is treated as a successful write. */
    @Test
    fun garbageReadBackIsNotAMode() {
        val garbage = listOf(null, "", "null", "3", "-1", "1x", "1 2", "Error: permission denied", "2.0")
        garbage.forEach { assertNull("perf '$it'", PerfCommands.parseMode(it)) }
        (garbage + listOf("2", "3", "6")).forEach { assertNull("fan '$it'", PerfCommands.parseFan(it)) }
    }

    /** Bug: a crafted package name injects a second root command, or an overlong one is cut mid-name by PServer. */
    @Test
    fun forceStopAcceptsOnlyPlainPackageNames() {
        assertEquals("am force-stop org.nx2a.sampleport", PerfCommands.forceStop("org.nx2a.sampleport")?.text)
        assertEquals("am force-stop org.dolphinemu.dolphinemu", PerfCommands.forceStop("org.dolphinemu.dolphinemu")?.text)
        val rejected = listOf(
            "com.game;reboot", "com.game\$(reboot)", "com.game reboot", "com.game&&reboot", "com.game\nreboot",
            "com.game\n", "com.game|sh", "com.game`id`", "-a com.game", "com.game*", "com", "", ".com.game", "com..game",
            "com.game.", "1com.game", "com.1game", "com.game/.Main",
            "com." + "a".repeat(196), // 200 characters
        )
        rejected.forEach { assertNull("'$it'", PerfCommands.forceStop(it)) }
        assertNotNull("199 characters", PerfCommands.forceStop("com." + "a".repeat(195)))
    }

    /** Bug: the firmware's float refresh rates (120.00001, 60.000004) map to the wrong option or to none. */
    @Test
    fun refreshReadMapsFirmwareFloats() {
        val cases = mapOf(
            "120.00001" to RetroidValue.HZ_120, "60.000004" to RetroidValue.HZ_60, "60.0" to RetroidValue.HZ_60,
            " 120.00001\n" to RetroidValue.HZ_120, "90" to RetroidValue.HZ_120,
            "garbage" to null, "NaN" to null, "Infinity" to null, "0" to null, "-120" to null,
        )
        cases.forEach { (raw, want) -> assertEquals("'$raw'", want, PerfCommands.parseRetroid(RetroidControl.REFRESH_RATE, raw)) }
    }

    /** Bug: an unknown raw value (or "Disconnect") shows up as a selected option; an absent key shows no selection. */
    @Test
    fun unknownRetroidValuesAreNotOptions() {
        listOf("3", "-1", "1.0", "both", "0,1").forEach {
            assertNull("trigger '$it'", PerfCommands.parseRetroid(RetroidControl.TRIGGER_MODE, it))
        }
        assertNull(PerfCommands.parseRetroid(RetroidControl.CONTROLLER_STYLE, "2"))
        assertNull(PerfCommands.parseRetroid(RetroidControl.LED_LIGHTS, "1,0"))
        // Absent keys read as the firmware default (docs/RETROID-CONTROLS.md).
        assertEquals(RetroidValue.TRIGGER_BOTH, PerfCommands.parseRetroid(RetroidControl.TRIGGER_MODE, null))
        assertEquals(RetroidValue.TRIGGER_BOTH, PerfCommands.parseRetroid(RetroidControl.TRIGGER_MODE, "null"))
        assertEquals(RetroidValue.LED_OFF, PerfCommands.parseRetroid(RetroidControl.LED_LIGHTS, null))
        assertEquals(RetroidValue.LED_ON, PerfCommands.parseRetroid(RetroidControl.LED_LIGHTS, "1,1"))
    }
}
