package app.metro.core.system

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/** User-chosen Metro experience mode inside the unified Metro app (`app.metro.launcher`). */
enum class MetroExperienceMode(val label: String, val subtitle: String) {
    /** Phone Start normally, automatically switching into Handheld Dashboard whenever a controller connects. */
    HYBRID_AUTO(
        "Hybrid (Phone + Controller)",
        "Phone Start daily; switches to Handheld Dashboard with a controller",
    ),
    /** Always runs the Phone Start experience. */
    PHONE_ONLY(
        "Phone Start",
        "Live-tile home screen, All Apps & Hubs",
    ),
    /** Always runs the landscape controller-first Handheld Dashboard. */
    HANDHELD_ONLY(
        "Handheld Dashboard",
        "Controller-first landscape dashboard, ROMs & Pins",
    ),
}

enum class DetectedDeviceForm(val label: String) {
    DEDICATED_HANDHELD("Gaming Handheld"),
    PHONE_WITH_CONTROLLER("Phone + Controller"),
    FOLDABLE_PHONE("Foldable Phone"),
    PHONE("Smartphone"),
}

data class ConnectedControllerInfo(
    val deviceId: Int,
    val name: String,
    val isExternal: Boolean,
    val batteryPercent: Int?,
    val batteryCharging: Boolean,
)

data class DeviceHardwareSnapshot(
    val detectedForm: DetectedDeviceForm,
    val recommendedMode: MetroExperienceMode,
    val hardwareLabel: String,
    val activeController: ConnectedControllerInfo?,
    val hasExternalController: Boolean,
    val hasBuiltInGamepad: Boolean,
    val isFoldable: Boolean,
)

/**
 * Zero-permission hardware & live controller detector shared across the unified Metro app.
 * Uses Android's [InputManager] to distinguish built-in handheld controls from external USB-C / Bluetooth
 * gamepads and reads live controller battery state on API 31+.
 */
class DeviceProfileDetector(
    context: Context,
    @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
) {
    private val app = context.applicationContext
    private val inputManager: InputManager? = app.getSystemService(InputManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isFoldableDevice: Boolean = detectFoldable(app)
    private val isKnownHandheldModel: Boolean = matchesKnownHandheld(Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.DEVICE)

    private val _snapshot = MutableStateFlow(scanNow())
    val snapshot: StateFlow<DeviceHardwareSnapshot> = _snapshot.asStateFlow()

    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refresh()
        override fun onInputDeviceRemoved(deviceId: Int) = refresh()
        override fun onInputDeviceChanged(deviceId: Int) = refresh()
    }

    init {
        runCatching { inputManager?.registerInputDeviceListener(listener, mainHandler) }
    }

    fun refresh() {
        _snapshot.value = scanNow()
    }

    fun scanNow(): DeviceHardwareSnapshot {
        val controllers = ArrayList<ConnectedControllerInfo>(4)
        val ids = runCatching { inputManager?.inputDeviceIds }.getOrNull() ?: InputDevice.getDeviceIds()
        for (id in ids) {
            val dev = runCatching { InputDevice.getDevice(id) }.getOrNull() ?: continue
            if (!isRealGamepad(dev)) continue
            val isExt = dev.isExternal
            val (pct, chg) = readControllerBattery(dev)
            controllers += ConnectedControllerInfo(
                deviceId = id,
                name = dev.name.orEmpty().trim().ifEmpty { "Controller" },
                isExternal = isExt,
                batteryPercent = pct,
                batteryCharging = chg,
            )
        }
        val builtIn = controllers.firstOrNull { !it.isExternal }
        val external = controllers.firstOrNull { it.isExternal }
        val primary = external ?: builtIn
        val hasBuiltIn = builtIn != null || isKnownHandheldModel
        val hasExternal = external != null

        val form = when {
            hasBuiltIn -> DetectedDeviceForm.DEDICATED_HANDHELD
            hasExternal -> DetectedDeviceForm.PHONE_WITH_CONTROLLER
            isFoldableDevice -> DetectedDeviceForm.FOLDABLE_PHONE
            else -> DetectedDeviceForm.PHONE
        }
        val recommended = when (form) {
            DetectedDeviceForm.DEDICATED_HANDHELD -> MetroExperienceMode.HANDHELD_ONLY
            DetectedDeviceForm.PHONE_WITH_CONTROLLER -> MetroExperienceMode.HYBRID_AUTO
            DetectedDeviceForm.FOLDABLE_PHONE, DetectedDeviceForm.PHONE -> MetroExperienceMode.PHONE_ONLY
        }
        val modelDisplay = listOf(Build.MANUFACTURER, Build.MODEL)
            .map { it.orEmpty().trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .joinToString(" ")
            .ifEmpty { form.label }
        val label = when {
            primary != null && form == DetectedDeviceForm.PHONE_WITH_CONTROLLER -> "$modelDisplay + ${primary.name}"
            else -> "$modelDisplay (${form.label})"
        }
        return DeviceHardwareSnapshot(
            detectedForm = form,
            recommendedMode = recommended,
            hardwareLabel = label,
            activeController = primary,
            hasExternalController = hasExternal,
            hasBuiltInGamepad = hasBuiltIn,
            isFoldable = isFoldableDevice,
        )
    }

    companion object {
        private val HANDHELD_PHRASES = listOf(
            "retroid", "pocket 4", "pocket 5", "pocket 6", "pocket mini", "pocket flip",
            "ayaneo", "anbernic", "rg556", "rg557", "rg406", "rg cube",
            "g cloud", "gr0006", "razer edge", "rog ally", "legion go", "abxylute", "powkiddy", "trimui", "mangmi",
        )
        private val HANDHELD_WORD_REGEX = Regex("""\b(rp4|rp5|rp6|ayn|odin\d*|gpd)\b""")

        fun matchesKnownHandheld(manufacturer: String?, brand: String?, model: String?, device: String?): Boolean {
            val combined = listOfNotNull(manufacturer, brand, model, device).joinToString(" ").lowercase()
            return HANDHELD_PHRASES.any { it in combined } || HANDHELD_WORD_REGEX.containsMatchIn(combined)
        }

        private fun detectFoldable(context: Context): Boolean {
            val pm = context.packageManager
            return pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        }

        private fun isRealGamepad(dev: InputDevice): Boolean {
            if (dev.isVirtual) return false
            val sources = dev.sources
            val hasGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            val hasJoystick = (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (!hasGamepad && !hasJoystick) return false
            // Exclude fingerprint sensors, mice, or keyboard-only bridges that accidentally advertise gamepad/joystick bits
            val name = dev.name.orEmpty().lowercase()
            if ("fingerprint" in name || "uinput" in name || "touchscreen" in name) return false
            val hasPadKeys = dev.hasKeys(
                android.view.KeyEvent.KEYCODE_BUTTON_A,
                android.view.KeyEvent.KEYCODE_BUTTON_B,
                android.view.KeyEvent.KEYCODE_BUTTON_X,
                android.view.KeyEvent.KEYCODE_BUTTON_Y,
                android.view.KeyEvent.KEYCODE_BUTTON_START,
                android.view.KeyEvent.KEYCODE_BUTTON_1,
            ).any { it }
            return (hasGamepad || hasJoystick) && hasPadKeys
        }

        private fun readControllerBattery(dev: InputDevice): Pair<Int?, Boolean> {
            if (Build.VERSION.SDK_INT < 31) return null to false
            return runCatching {
                val st = dev.batteryState
                if (!st.isPresent) return null to false
                val cap = st.capacity
                val pct = if (cap in 0f..1f) (cap * 100f).roundToInt() else null
                val charging = st.status == BatteryManager.BATTERY_STATUS_CHARGING
                pct to charging
            }.getOrDefault(null to false)
        }
    }
}
