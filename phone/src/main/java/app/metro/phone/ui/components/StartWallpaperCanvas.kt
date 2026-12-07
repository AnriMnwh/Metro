package app.metro.phone.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import app.metro.phone.ui.theme.PhoneMotion
import app.metro.phone.ui.theme.WallpaperStyle
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
data class CutoutWallpaperState(
    val bitmap: ImageBitmap? = null,
    val style: WallpaperStyle = WallpaperStyle.WP81_CUTOUT_PARALLAX,
    val dimAlpha: Float = 0.22f,
    val zoom: Float = 1f,
    val panX: Float = 0.5f,
    val panY: Float = 0.5f,
    val rootWidthPx: Int = 1080,
    val rootHeightPx: Int = 2400,
    val scrollOffsetPx: () -> Float = { 0f },
    val pagerFraction: () -> Float = { 0f },
)

val LocalCutoutWallpaper = staticCompositionLocalOf { CutoutWallpaperState() }

data class WallpaperPlacement(
    val scaledW: Float,
    val scaledH: Float,
    val originLeftInScaled: Float,
    val originTopInScaled: Float,
)

/**
 * Pure, pixel-accurate root-space wallpaper placement math shared across:
 * 1. WP 8.1 Cutout Parallax & Fluent Acrylic Cutout tiles
 * 2. W10M Full Translucent full-screen background
 * 3. Interactive Wallpaper Adjuster (pan & pinch-zoom editor)
 *
 * Drawing in root-space coordinates clipped to each tile guarantees that when tiles slide off the left, top,
 * or bottom edges (e.g., swiping toward All Apps), the wallpaper NEVER freezes or reverses direction!
 */
fun computeWallpaperPlacement(
    bmpW: Int,
    bmpH: Int,
    viewportW: Float,
    viewportH: Float,
    zoom: Float,
    panX: Float,
    panY: Float,
    scrollOffsetPx: Float = 0f,
    pagerFraction: Float = 0f,
    enableParallax: Boolean = true,
): WallpaperPlacement {
    val vw = viewportW.coerceAtLeast(1f)
    val vh = viewportH.coerceAtLeast(1f)
    val bw = bmpW.coerceAtLeast(1).toFloat()
    val bh = bmpH.coerceAtLeast(1).toFloat()
    val z = zoom.coerceIn(1f, 3f)
    val overscan = if (enableParallax) 1.18f else 1.0f
    val coverScale = max(vw / bw, vh / bh)
    val scale = coverScale * overscan * z
    val scaledW = bw * scale
    val scaledH = bh * scale

    val maxPanX = (scaledW - vw).coerceAtLeast(0f)
    val maxPanY = (scaledH - vh).coerceAtLeast(0f)

    // Smooth depth parallax: as the user swipes left toward All Apps (pagerFraction 0 -> 1),
    // the wallpaper glides gently left at 18% speed in the SAME direction as the tiles.
    val pagerDeltaX = if (enableParallax) pagerFraction.coerceIn(0f, 1f) * vw * 0.18f else 0f
    val scrollDeltaY = if (enableParallax) scrollOffsetPx.coerceAtLeast(0f) * PhoneMotion.CutoutVerticalParallax else 0f

    val originLeft = (maxPanX * panX.coerceIn(0f, 1f) + pagerDeltaX).coerceIn(0f, maxPanX)
    val originTop = (maxPanY * panY.coerceIn(0f, 1f) + scrollDeltaY).coerceIn(0f, maxPanY)
    return WallpaperPlacement(
        scaledW = scaledW,
        scaledH = scaledH,
        originLeftInScaled = originLeft,
        originTopInScaled = originTop,
    )
}

@Composable
fun rememberStartWallpaperBitmap(
    file: File,
    hasCustomWallpaper: Boolean,
    wallpaperVersion: Int,
    accent: Color,
    style: WallpaperStyle,
): ImageBitmap? {
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    // Avoid re-decoding custom non-acrylic wallpapers when only the accent color changes
    val accentKey = if (!hasCustomWallpaper || style == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT) accent.toArgb() else 0

    LaunchedEffect(file.path, hasCustomWallpaper, wallpaperVersion, accentKey, style) {
        if (style == WallpaperStyle.SOLID_CANVAS || style == WallpaperStyle.SYSTEM_LIVE_WALLPAPER) {
            bitmap = null
            return@LaunchedEffect
        }
        bitmap = withContext(Dispatchers.IO) {
            val needsAlpha = style == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT
            val base = if (hasCustomWallpaper && file.isFile) {
                decodeBoundedWallpaper(file, maxSide = 1600, rgb565 = !needsAlpha)
            } else {
                generateMetroCanvasWallpaper(accentKey, rgb565 = !needsAlpha)
            } ?: return@withContext null

            val finalBmp = if (style == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT) {
                val frosted = bakeFrostedAcrylicBitmap(base, accentKey)
                if (frosted !== base) base.recycle()
                frosted
            } else {
                base
            }
            finalBmp.asImageBitmap()
        }
    }
    return bitmap
}

/** Bounds bitmap decode via `inJustDecodeBounds` + `inSampleSize` and `RGB_565` for opaque wallpapers (~50-65% less RAM). */
internal fun decodeBoundedWallpaper(file: File, maxSide: Int, rgb565: Boolean = true): Bitmap? = runCatching {
    val probe = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, probe)
    if (probe.outWidth <= 0 || probe.outHeight <= 0) return@runCatching null
    var sample = 1
    while (max(probe.outWidth, probe.outHeight) / (sample * 2) >= maxSide) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = if (rgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
    }
    BitmapFactory.decodeFile(file.path, opts)
}.getOrNull()

/**
 * Full-screen wallpaper layer for [WallpaperStyle.W10M_FULL_TRANSLUCENT], using the exact same
 * user-adjusted zoom, pan, and parallax placement as the interactive Wallpaper Adjuster!
 */
@Composable
fun FullStartWallpaperLayer(
    wp: CutoutWallpaperState,
    modifier: Modifier = Modifier,
) {
    val bmp = wp.bitmap ?: return
    ComposeCanvas(modifier) {
        val placement = computeWallpaperPlacement(
            bmpW = bmp.width,
            bmpH = bmp.height,
            viewportW = size.width,
            viewportH = size.height,
            zoom = wp.zoom,
            panX = wp.panX,
            panY = wp.panY,
            scrollOffsetPx = 0f,
            pagerFraction = wp.pagerFraction(),
            enableParallax = true,
        )
        clipRect {
            drawImage(
                image = bmp,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(bmp.width, bmp.height),
                dstOffset = IntOffset(
                    x = (-placement.originLeftInScaled).roundToInt(),
                    y = (-placement.originTopInScaled).roundToInt(),
                ),
                dstSize = IntSize(
                    width = placement.scaledW.roundToInt().coerceAtLeast(1),
                    height = placement.scaledH.roundToInt().coerceAtLeast(1),
                ),
            )
            if (wp.dimAlpha > 0.01f) {
                drawRect(Color.Black.copy(alpha = wp.dimAlpha))
            }
        }
    }
}

/**
 * Draws the root-space slice of the Start wallpaper inside a cutout tile (`WP81_CUTOUT_PARALLAX` or
 * `FLUENT_ACRYLIC_CUTOUT`), locked cleanly to the screen plane even as tiles slide past the left/top/bottom edges!
 */
fun Modifier.wpCutoutTileBackground(
    enabled: Boolean,
    fallbackColor: Color,
): Modifier = composed {
    val wpState = rememberUpdatedState(LocalCutoutWallpaper.current)
    val enabledState = rememberUpdatedState(enabled)
    val fallbackState = rememberUpdatedState(fallbackColor)
    var rootPos by remember { mutableStateOf(Offset.Zero) }

    this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                val next = coords.positionInRoot()
                if (next != rootPos) rootPos = next
            }
        }
        .drawBehind {
            val wp = wpState.value
            val isEnabled = enabledState.value
            val fallback = fallbackState.value
            val bmp = wp.bitmap
            val isCutoutMode = wp.style == WallpaperStyle.WP81_CUTOUT_PARALLAX ||
                wp.style == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT
            if (!isEnabled || !isCutoutMode || bmp == null) {
                drawRect(fallback)
                return@drawBehind
            }

            val placement = computeWallpaperPlacement(
                bmpW = bmp.width,
                bmpH = bmp.height,
                viewportW = wp.rootWidthPx.toFloat(),
                viewportH = wp.rootHeightPx.toFloat(),
                zoom = wp.zoom,
                panX = wp.panX,
                panY = wp.panY,
                scrollOffsetPx = wp.scrollOffsetPx(),
                pagerFraction = wp.pagerFraction(),
                enableParallax = true,
            )

            // Draw the single continuous root-space wallpaper clipped cleanly to this tile's bounds.
            // Because rootPos is NEVER clamped to 0, tiles sliding off the left edge toward All Apps
            // keep their cutout window 100% locked to the background plane with zero reversal!
            clipRect {
                drawImage(
                    image = bmp,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bmp.width, bmp.height),
                    dstOffset = IntOffset(
                        x = (-placement.originLeftInScaled - rootPos.x).roundToInt(),
                        y = (-placement.originTopInScaled - rootPos.y).roundToInt(),
                    ),
                    dstSize = IntSize(
                        width = placement.scaledW.roundToInt().coerceAtLeast(1),
                        height = placement.scaledH.roundToInt().coerceAtLeast(1),
                    ),
                )

                if (wp.style == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT) {
                    drawRect(Color.White.copy(alpha = 0.08f))
                    if (wp.dimAlpha > 0.01f) drawRect(Color.Black.copy(alpha = wp.dimAlpha * 0.72f))
                    drawLine(Color.White.copy(alpha = 0.24f), Offset(0f, 0.5f), Offset(size.width, 0.5f), strokeWidth = 1.2f)
                    drawLine(Color.White.copy(alpha = 0.16f), Offset(0.5f, 0f), Offset(0.5f, size.height), strokeWidth = 1.2f)
                } else if (wp.dimAlpha > 0.01f) {
                    drawRect(Color.Black.copy(alpha = wp.dimAlpha))
                }
            }
        }
}

/**
 * Pre-bakes a smooth frosted-acrylic bitmap off the UI thread with uniform aspect-preserving scaling.
 */
internal fun bakeFrostedAcrylicBitmap(src: Bitmap, accentArgb: Int): Bitmap {
    val smallW = 140
    val smallH = (src.height.toFloat() / src.width.coerceAtLeast(1) * smallW).roundToInt().coerceIn(90, 320)
    val small = src.scale(smallW, smallH, filter = true)
    val blurred = boxBlurBitmap(small, radius = 6, passes = 2)
    if (blurred !== small) small.recycle()

    val k = min(1f, min(1440f / src.width.coerceAtLeast(1), 1920f / src.height.coerceAtLeast(1)))
    val targetW = (src.width * k).roundToInt().coerceAtLeast(1)
    val targetH = (src.height * k).roundToInt().coerceAtLeast(1)
    val scaled = blurred.scale(targetW, targetH, filter = true)
    if (scaled !== blurred) blurred.recycle()
    val out = if (scaled.isMutable) scaled else {
        val copy = scaled.copy(Bitmap.Config.ARGB_8888, true)
        scaled.recycle()
        copy
    }

    val c = Canvas(out)
    c.drawColor(ColorUtils.setAlphaComponent(accentArgb, 42))
    return out
}

private fun boxBlurBitmap(src: Bitmap, radius: Int, passes: Int): Bitmap {
    val w = src.width
    val h = src.height
    val pix = IntArray(w * h)
    val tmp = IntArray(w * h)
    src.getPixels(pix, 0, w, 0, 0, w, h)
    val div = radius * 2 + 1

    repeat(passes) {
        for (y in 0 until h) {
            val row = y * w
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -radius..radius) {
                val p = pix[row + k.coerceIn(0, w - 1)]
                rSum += (p shr 16) and 0xFF
                gSum += (p shr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val outP = pix[row + (x - radius).coerceIn(0, w - 1)]
                val inP = pix[row + (x + radius + 1).coerceIn(0, w - 1)]
                rSum += ((inP shr 16) and 0xFF) - ((outP shr 16) and 0xFF)
                gSum += ((inP shr 8) and 0xFF) - ((outP shr 8) and 0xFF)
                bSum += (inP and 0xFF) - (outP and 0xFF)
            }
        }
        for (x in 0 until w) {
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -radius..radius) {
                val p = tmp[k.coerceIn(0, h - 1) * w + x]
                rSum += (p shr 16) and 0xFF
                gSum += (p shr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (y in 0 until h) {
                pix[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val outP = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
                val inP = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                rSum += ((inP shr 16) and 0xFF) - ((outP shr 16) and 0xFF)
                gSum += ((inP shr 8) and 0xFF) - ((outP shr 8) and 0xFF)
                bSum += (inP and 0xFF) - (outP and 0xFF)
            }
        }
    }
    return createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pix, 0, w, 0, 0, w, h) }
}

internal fun generateMetroCanvasWallpaper(accentArgb: Int, width: Int = 720, height: Int = 1280, rgb565: Boolean = true): Bitmap {
    val bmp = createBitmap(width, height, if (rgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(accentArgb, hsl)
    val deepBase = ColorUtils.HSLToColor(floatArrayOf(hsl[0], (hsl[1] * 0.85f).coerceIn(0.2f, 1f), 0.14f))
    val midTone = ColorUtils.HSLToColor(floatArrayOf((hsl[0] + 18f) % 360f, (hsl[1] * 0.95f).coerceIn(0.3f, 1f), 0.36f))
    val brightWing = ColorUtils.HSLToColor(floatArrayOf((hsl[0] + 340f) % 360f, 0.92f, 0.54f))
    val warmHighlight = ColorUtils.HSLToColor(floatArrayOf((hsl[0] + 38f) % 360f, 0.88f, 0.62f))

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(deepBase, midTone, deepBase),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

    fun ribbon(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, c0: Int, c1: Int, alpha: Int) {
        val path = Path().apply {
            moveTo(x0 * width, y0 * height)
            lineTo(x1 * width, y1 * height)
            lineTo(x2 * width, y2 * height)
            lineTo(x3 * width, y3 * height)
            close()
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                x0 * width, y0 * height, x2 * width, y2 * height,
                ColorUtils.setAlphaComponent(c0, alpha),
                ColorUtils.setAlphaComponent(c1, (alpha * 0.25f).toInt()),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(path, p)
    }

    ribbon(-0.15f, 0.18f, 1.15f, -0.05f, 1.15f, 0.36f, -0.15f, 0.58f, brightWing, midTone, 205)
    ribbon(-0.10f, 0.44f, 1.15f, 0.22f, 1.15f, 0.68f, -0.10f, 0.88f, warmHighlight, brightWing, 165)
    ribbon(0.15f, -0.10f, 0.82f, -0.10f, 0.32f, 1.10f, -0.22f, 1.10f, accentArgb, deepBase, 150)
    ribbon(0.35f, 0.52f, 1.20f, 0.38f, 1.20f, 0.96f, 0.10f, 1.12f, brightWing, deepBase, 175)

    return bmp
}

/**
 * Extracts up to 6 distinct, high-contrast accent ARGB colors from a user wallpaper file.
 * Runs quickly off-thread by sampling a tiny 48x48 downscaled copy and bucketing hues with saturation & lightness
 * clamped into crisp accent ranges.
 */
fun extractWallpaperAccentPalette(file: File, maxColors: Int = 6): List<Int> {
    if (!file.isFile) return emptyList()
    val bmp = decodeBoundedWallpaper(file, maxSide = 96, rgb565 = false) ?: return emptyList()
    return try {
        extractWallpaperAccentPalette(bmp, maxColors)
    } finally {
        bmp.recycle()
    }
}

fun extractWallpaperAccentPalette(bmp: Bitmap, maxColors: Int = 6): List<Int> {
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return emptyList()
    val buckets = IntArray(24)
    val hueSums = FloatArray(24)
    val satSums = FloatArray(24)
    val litSums = FloatArray(24)
    val hsl = FloatArray(3)
    val stepX = (w / 24).coerceAtLeast(1)
    val stepY = (h / 24).coerceAtLeast(1)
    var y = stepY / 2
    while (y < h) {
        var x = stepX / 2
        while (x < w) {
            val px = bmp.getPixel(x, y)
            ColorUtils.colorToHSL(px, hsl)
            if (hsl[1] >= 0.16f && hsl[2] in 0.10f..0.90f) {
                val b = ((hsl[0] / 15f).toInt()).coerceIn(0, 23)
                buckets[b]++
                hueSums[b] += hsl[0]
                satSums[b] += hsl[1]
                litSums[b] += hsl[2]
            }
            x += stepX
        }
        y += stepY
    }
    val ranked = (0 until 24).filter { buckets[it] > 0 }.sortedByDescending { buckets[it] }
    val selectedHues = ArrayList<Float>(maxColors)
    val out = ArrayList<Int>(maxColors)
    for (b in ranked) {
        if (out.size >= maxColors) break
        val count = buckets[b].toFloat()
        val avgHue = hueSums[b] / count
        val tooClose = selectedHues.any { prev ->
            val diff = kotlin.math.abs(prev - avgHue)
            min(diff, 360f - diff) < 26f
        }
        if (tooClose) continue
        selectedHues += avgHue
        val metroSat = (satSums[b] / count * 1.15f).coerceIn(0.45f, 0.92f)
        val metroLit = (litSums[b] / count).coerceIn(0.32f, 0.54f)
        out += ColorUtils.HSLToColor(floatArrayOf(avgHue, metroSat, metroLit))
    }
    return out
}
