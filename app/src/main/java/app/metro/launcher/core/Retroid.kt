package app.metro.launcher.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class RetroidControl(val title: String) {
    REFRESH_RATE("Refresh rate"), CONTROLLER_STYLE("Controller style"), TRIGGER_MODE("Triggers"),
    CHARGE_LIMIT("Limit charge to 80%"), BYPASS_CHARGING("Bypass charging"), LED_LIGHTS("Lights"),
}

enum class RetroidValue(val control: RetroidControl, val label: String) {
    HZ_60(RetroidControl.REFRESH_RATE, "60 Hz"), HZ_120(RetroidControl.REFRESH_RATE, "120 Hz"),
    STYLE_XBOX(RetroidControl.CONTROLLER_STYLE, "Standard"), STYLE_RETRO(RetroidControl.CONTROLLER_STYLE, "Retro"), // "Disconnect" is never offered
    TRIGGER_ANALOG(RetroidControl.TRIGGER_MODE, "Analog"), TRIGGER_DIGITAL(RetroidControl.TRIGGER_MODE, "Digital"),
    TRIGGER_BOTH(RetroidControl.TRIGGER_MODE, "Both"),
    CHARGE_LIMIT_OFF(RetroidControl.CHARGE_LIMIT, "Off"), CHARGE_LIMIT_ON(RetroidControl.CHARGE_LIMIT, "On"),
    BYPASS_OFF(RetroidControl.BYPASS_CHARGING, "Off"), BYPASS_ON(RetroidControl.BYPASS_CHARGING, "On"),
    LED_OFF(RetroidControl.LED_LIGHTS, "Off"), LED_ON(RetroidControl.LED_LIGHTS, "On"),
}

/** A two-option Off/On control renders as a FlyoutToggle; any other renders as a FlyoutChoice. */
data class RetroidSetting(val control: RetroidControl, val options: List<RetroidValue>, val current: RetroidValue?)

interface RetroidControls {
    /** Supported controls in enum order; empty before the first refresh or without PServer. current = null when unreadable. */
    val settings: StateFlow<List<RetroidSetting>>
    suspend fun refresh()
    /** Root write plus read-back; false = not applied (caller falls back to perf.openVendorUi()). */
    suspend fun set(value: RetroidValue): Boolean

    companion object {
        val Off: RetroidControls = object : RetroidControls {
            override val settings: StateFlow<List<RetroidSetting>> = MutableStateFlow(emptyList())
            override suspend fun refresh() = Unit
            override suspend fun set(value: RetroidValue): Boolean = false
        }
    }
}

fun isRetroidPocket6(manufacturer: String?, model: String?): Boolean =
    manufacturer?.trim().equals("Moorechip", ignoreCase = true) &&
        model?.trim().equals("Retroid Pocket 6", ignoreCase = true)
