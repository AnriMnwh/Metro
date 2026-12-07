package app.metro.core.system

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.view.Display
import kotlin.math.max
import kotlin.math.min

enum class DevicePostureClass {
    COMPACT_OR_COVER,
    EXPANDED_INNER,
}

/**
 * Pure, zero-dependency OEM-agnostic posture classifier covering:
 * - Book-style foldables (Samsung Galaxy Z Fold, Pixel Fold / 9 / 10 Pro Fold, OnePlus Open, Honor Magic V, Xiaomi Mix Fold)
 * - Clamshell foldables (Samsung Galaxy Z Flip, Motorola Razr — tall portrait & compact cover stay `COMPACT_OR_COVER`)
 * - Standard slab phones (portrait AND rotated landscape stay `COMPACT_OR_COVER` so rotation never swaps to an empty Fold layout)
 * - Tablets & Samsung DeX / Android Desktop external displays (`EXPANDED_INNER`)
 */
object FoldablePostureClassifier {
    fun hasHingeSensor(context: Context): Boolean {
        val sm = context.getSystemService(SensorManager::class.java) ?: return false
        return runCatching { sm.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) != null }.getOrDefault(false)
    }

    fun classify(
        widthDp: Float,
        heightDp: Float,
        isExternalDisplay: Boolean = false,
    ): DevicePostureClass {
        val w = widthDp.coerceAtLeast(1f)
        val h = heightDp.coerceAtLeast(1f)
        val minDim = min(w, h)
        val maxDim = max(w, h)
        val aspect = maxDim / minDim

        // Samsung DeX or external desktop monitor
        if (isExternalDisplay && w >= 580f) {
            return DevicePostureClass.EXPANDED_INNER
        }
        // Unfolded book-style foldables (~670..880dp square/wide) and tablets (>= 600dp smallest width)
        // plus large landscape handheld/tablet canvases (minDim >= 500dp & width >= 580dp).
        // Standard slab phones in landscape (e.g. 880x412dp) have minDim < 480dp, so they stay COMPACT_OR_COVER.
        if (w >= 540f && minDim >= 500f) {
            return DevicePostureClass.EXPANDED_INNER
        }
        // Split-screen / multi-window on an unfolded tablet or fold where aspect is squarish and width is wide
        if (w >= 580f && aspect <= 1.35f && h >= 440f) {
            return DevicePostureClass.EXPANDED_INNER
        }
        return DevicePostureClass.COMPACT_OR_COVER
    }

    fun isExternalDisplay(displayId: Int?): Boolean =
        displayId != null && displayId != Display.DEFAULT_DISPLAY
}
