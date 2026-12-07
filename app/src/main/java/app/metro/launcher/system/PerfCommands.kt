package app.metro.launcher.system

import app.metro.launcher.core.FanMode
import app.metro.launcher.core.PerfMode
import app.metro.launcher.core.RetroidControl
import app.metro.launcher.core.RetroidValue

/**
 * The only commands [PServer] will run as root. The constructor is private, so every value is one of the
 * compile-time literals below, with ONE deliberate exception: [forceStop] appends a package name, and only one that
 * matches a strict Java package-name pattern (letters, digits, `_` and single dots; under 200 characters), so no
 * shell metacharacter, space or newline can reach the shell. No other code path can build a root command from
 * arbitrary text. Retroid literals come from `docs/RETROID-CONTROLS.md`.
 */
@JvmInline
value class PerfCommands private constructor(val text: String) {
    init {
        // PServer runs only about the first 256 bytes of an inline command.
        require(text.length < MAX_LENGTH)
    }

    companion object {
        private const val MAX_LENGTH = 256
        private const val MAX_PACKAGE_LENGTH = 200
        private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
        private const val GET_SYSTEM = "settings get system "

        val READ_MODE = PerfCommands("settings get system performance_mode")
        val READ_FAN = PerfCommands("settings get system fan_mode")

        /** Output-free command that only proves the binder answers. */
        val PROBE = PerfCommands("true")

        private val MODE_STANDARD = PerfCommands("settings put system performance_mode 0")
        private val MODE_PERFORMANCE = PerfCommands("settings put system performance_mode 1")
        private val MODE_HIGH = PerfCommands("settings put system performance_mode 2")

        private val FAN_OFF = PerfCommands("settings put system fan_mode 0")
        private val FAN_QUIET = PerfCommands("settings put system fan_mode 1")
        private val FAN_SMART = PerfCommands("settings put system fan_mode 4")
        private val FAN_SPORT = PerfCommands("settings put system fan_mode 5")

        private val READ_REFRESH = PerfCommands("settings get system peak_refresh_rate")
        private val READ_STYLE = PerfCommands("settings get system temp_abxy_layout_mode")
        private val READ_TRIGGER = PerfCommands("settings get system trigger_input_mode")
        private val READ_CHARGE_LIMIT = PerfCommands("settings get system percent_80_charge_limit")
        private val READ_BYPASS = PerfCommands("settings get system is_charging_separation")
        private val READ_LED = PerfCommands("settings get system joystick_light_enabled")

        // Each list is in the order the stock tile writes it.
        private val WRITE_HZ_60 = listOf(
            PerfCommands("settings put system min_refresh_rate 60.0"),
            PerfCommands("settings put system peak_refresh_rate 60.0"),
        )
        private val WRITE_HZ_120 = listOf(
            PerfCommands("settings put system min_refresh_rate 120.00001"),
            PerfCommands("settings put system peak_refresh_rate 120.00001"),
        )
        private val WRITE_STYLE_XBOX = listOf(
            PerfCommands("settings put system temp_abxy_layout_mode 0"),
            PerfCommands("settings put system flip_button_layout 1"),
            PerfCommands("settings put system no_create_gamepad_button_layout 0"),
        )
        private val WRITE_STYLE_RETRO = listOf(
            PerfCommands("settings put system temp_abxy_layout_mode 1"),
            PerfCommands("settings put system flip_button_layout 0"),
            PerfCommands("settings put system no_create_gamepad_button_layout 0"),
        )
        private val WRITE_TRIGGER_ANALOG = listOf(PerfCommands("settings put system trigger_input_mode 0"))
        private val WRITE_TRIGGER_DIGITAL = listOf(PerfCommands("settings put system trigger_input_mode 1"))
        private val WRITE_TRIGGER_BOTH = listOf(PerfCommands("settings put system trigger_input_mode 2"))
        private val WRITE_CHARGE_LIMIT_OFF = listOf(PerfCommands("settings put system percent_80_charge_limit 0"))
        private val WRITE_CHARGE_LIMIT_ON = listOf(PerfCommands("settings put system percent_80_charge_limit 1"))
        private val WRITE_BYPASS_OFF = listOf(PerfCommands("settings put system is_charging_separation 0"))
        private val WRITE_BYPASS_ON = listOf(PerfCommands("settings put system is_charging_separation 1"))
        private val WRITE_LED_OFF = listOf(PerfCommands("settings put system joystick_light_enabled 0,0"))
        private val WRITE_LED_ON = listOf(PerfCommands("settings put system joystick_light_enabled 1,1"))

        fun write(mode: PerfMode): PerfCommands = when (mode) {
            PerfMode.STANDARD -> MODE_STANDARD
            PerfMode.PERFORMANCE -> MODE_PERFORMANCE
            PerfMode.HIGH -> MODE_HIGH
        }

        fun write(mode: FanMode): PerfCommands = when (mode) {
            FanMode.OFF -> FAN_OFF
            FanMode.QUIET -> FAN_QUIET
            FanMode.SMART -> FAN_SMART
            FanMode.SPORT -> FAN_SPORT
        }

        /** `settings get` output → mode; anything but an exact known raw value (e.g. "null", errors) → null. */
        fun parseMode(reply: String?): PerfMode? {
            val raw = reply?.trim()?.toIntOrNull() ?: return null
            return PerfMode.entries.firstOrNull { it.raw == raw }
        }

        /** Like [parseMode]; unexposed raw values such as 6 (Custom) → null. */
        fun parseFan(reply: String?): FanMode? {
            val raw = reply?.trim()?.toIntOrNull() ?: return null
            return FanMode.entries.firstOrNull { it.raw == raw }
        }

        /** Every control is SUPPORTED on the RP6 through `settings put system` alone (docs/RETROID-CONTROLS.md). */
        fun retroidWrite(v: RetroidValue): List<PerfCommands> = when (v) {
            RetroidValue.HZ_60 -> WRITE_HZ_60
            RetroidValue.HZ_120 -> WRITE_HZ_120
            RetroidValue.STYLE_XBOX -> WRITE_STYLE_XBOX
            RetroidValue.STYLE_RETRO -> WRITE_STYLE_RETRO
            RetroidValue.TRIGGER_ANALOG -> WRITE_TRIGGER_ANALOG
            RetroidValue.TRIGGER_DIGITAL -> WRITE_TRIGGER_DIGITAL
            RetroidValue.TRIGGER_BOTH -> WRITE_TRIGGER_BOTH
            RetroidValue.CHARGE_LIMIT_OFF -> WRITE_CHARGE_LIMIT_OFF
            RetroidValue.CHARGE_LIMIT_ON -> WRITE_CHARGE_LIMIT_ON
            RetroidValue.BYPASS_OFF -> WRITE_BYPASS_OFF
            RetroidValue.BYPASS_ON -> WRITE_BYPASS_ON
            RetroidValue.LED_OFF -> WRITE_LED_OFF
            RetroidValue.LED_ON -> WRITE_LED_ON
        }

        fun retroidRead(c: RetroidControl): PerfCommands = when (c) {
            RetroidControl.REFRESH_RATE -> READ_REFRESH
            RetroidControl.CONTROLLER_STYLE -> READ_STYLE
            RetroidControl.TRIGGER_MODE -> READ_TRIGGER
            RetroidControl.CHARGE_LIMIT -> READ_CHARGE_LIMIT
            RetroidControl.BYPASS_CHARGING -> READ_BYPASS
            RetroidControl.LED_LIGHTS -> READ_LED
        }

        /** The `Settings.System` key [retroidRead] reads, for the non-root ContentResolver path. */
        fun retroidKey(c: RetroidControl): String = retroidRead(c).text.removePrefix(GET_SYSTEM)

        /**
         * A read value → option. [reply] null (or "null") means the key is absent and maps to the firmware default
         * where one is documented; anything not exactly a known raw value → null.
         */
        fun parseRetroid(c: RetroidControl, reply: String?): RetroidValue? {
            val raw = reply?.trim()?.takeUnless { it == "null" }
            if (raw == null) {
                return when (c) {
                    RetroidControl.CONTROLLER_STYLE -> RetroidValue.STYLE_RETRO
                    RetroidControl.TRIGGER_MODE -> RetroidValue.TRIGGER_BOTH
                    RetroidControl.LED_LIGHTS -> RetroidValue.LED_OFF
                    else -> null
                }
            }
            return when (c) {
                RetroidControl.REFRESH_RATE -> {
                    // Stored as floats such as 120.00001 and 60.000004.
                    val hz = raw.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: return null
                    if (hz >= 90f) RetroidValue.HZ_120 else RetroidValue.HZ_60
                }
                RetroidControl.CONTROLLER_STYLE -> when (raw.toIntOrNull()) {
                    0 -> RetroidValue.STYLE_XBOX
                    1 -> RetroidValue.STYLE_RETRO
                    else -> null // 2 (Disconnect) is never offered.
                }
                RetroidControl.TRIGGER_MODE -> when (raw.toIntOrNull()) {
                    0 -> RetroidValue.TRIGGER_ANALOG
                    1 -> RetroidValue.TRIGGER_DIGITAL
                    2 -> RetroidValue.TRIGGER_BOTH
                    else -> null
                }
                RetroidControl.CHARGE_LIMIT -> onOff(raw, RetroidValue.CHARGE_LIMIT_OFF, RetroidValue.CHARGE_LIMIT_ON)
                RetroidControl.BYPASS_CHARGING -> onOff(raw, RetroidValue.BYPASS_OFF, RetroidValue.BYPASS_ON)
                RetroidControl.LED_LIGHTS -> {
                    // "left,right"; the tile always writes both sides the same.
                    val sides = raw.split(',').map { it.trim().toIntOrNull() ?: return null }
                    when {
                        sides.all { it == 0 } -> RetroidValue.LED_OFF
                        sides.all { it == 1 } -> RetroidValue.LED_ON
                        else -> null
                    }
                }
            }
        }

        private fun onOff(raw: String, off: RetroidValue, on: RetroidValue): RetroidValue? = when (raw.toIntOrNull()) {
            0 -> off
            1 -> on
            else -> null
        }

        /**
         * `am force-stop <pkg>`: the one root command with a parameter. null unless [pkg] is a plain package name
         * under 200 characters. Callers must also check it is installed, not a system app and not Metro.
         */
        fun forceStop(pkg: String): PerfCommands? {
            if (pkg.length >= MAX_PACKAGE_LENGTH || !PACKAGE_NAME.matches(pkg)) return null
            return PerfCommands("am force-stop $pkg")
        }
    }
}
