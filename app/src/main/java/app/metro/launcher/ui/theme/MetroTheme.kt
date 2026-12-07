package app.metro.launcher.ui.theme

import android.view.WindowManager
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Safe cutout insets in design dp (0 on cutout-free screens like the RP6). */
@Immutable
data class SafeInsets(
    val start: Dp = 0.dp,
    val end: Dp = 0.dp,
)

fun SafeInsets.marginStart(base: Dp = Metro.Dimens.LeftMargin): Dp =
    if (start > 0.dp) maxOf(base, start + 36.dp) else base

fun SafeInsets.marginEnd(base: Dp = Metro.Dimens.LeftMargin): Dp =
    if (end > 0.dp) maxOf(base, end + 36.dp) else base

val LocalSafeInsets = compositionLocalOf { SafeInsets() }

internal fun metroDesignDensity(widthPx: Int, heightPx: Int): Float =
    if (heightPx <= 0) 0f else (if (widthPx in 1 until heightPx) widthPx else heightPx) / 1080f

internal fun safeInsetsFromCutout(leftPx: Int, rightPx: Int, density: Float, rtl: Boolean): SafeInsets {
    if (density <= 0f) return SafeInsets()
    val startPx = if (rtl) rightPx else leftPx
    val endPx = if (rtl) leftPx else rightPx
    return SafeInsets(start = (startPx / density).dp, end = (endPx / density).dp)
}

/**
 * Scales density so one dp/sp is one 1080p design pixel on landscape/square screens (one physical pixel on the RP6,
 * whatever the firmware density), shrinks proportionally if forced into portrait on large screens, and provides the
 * accent and cutout-safe insets.
 */
@Composable
fun MetroTheme(accent: Color = Metro.Colors.DefaultAccent, content: @Composable () -> Unit) {
    val container = LocalWindowInfo.current.containerSize
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val bounds = remember(context, configuration) {
        context.getSystemService(WindowManager::class.java)?.currentWindowMetrics?.bounds
    }
    val windowWidthPx = if (container.width > 0) container.width else bounds?.width() ?: 0
    val windowHeightPx = if (container.height > 0) container.height else bounds?.height() ?: 0
    val scale = metroDesignDensity(windowWidthPx, windowHeightPx)
    val density = if (scale > 0f) Density(scale, fontScale = 1f) else LocalDensity.current

    val platformDensity = LocalDensity.current
    val layoutDir = LocalLayoutDirection.current
    val cutout = WindowInsets.displayCutout
    val safeInsets = safeInsetsFromCutout(
        leftPx = cutout.getLeft(platformDensity, layoutDir),
        rightPx = cutout.getRight(platformDensity, layoutDir),
        density = density.density,
        rtl = layoutDir == LayoutDirection.Rtl,
    )

    CompositionLocalProvider(
        LocalDensity provides density,
        LocalAccent provides accent,
        LocalSafeInsets provides safeInsets,
        content = content,
    )
}
