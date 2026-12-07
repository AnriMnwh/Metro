package app.metro.launcher.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.metro.launcher.core.BackdropStore
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.ui.theme.Metro
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

/** What the backdrop band shows; see [backdropSource] for the precedence. */
internal sealed interface BackdropSource {
    data object Black : BackdropSource

    /** [version] is [LauncherPrefs.backgroundVersion], so a re-import of the same path reloads. */
    data class Photo(val version: Int) : BackdropSource
    data class Procedural(val index: Int, val accentArgb: Int) : BackdropSource
}

/** OLED mode, then the user's photo, then the chosen procedural backdrop, then black. */
internal fun backdropSource(prefs: LauncherPrefs, backdropCount: Int): BackdropSource = when {
    prefs.oled -> BackdropSource.Black
    prefs.hasBackground -> BackdropSource.Photo(prefs.backgroundVersion)
    prefs.backdrop in 0 until backdropCount -> BackdropSource.Procedural(prefs.backdrop, prefs.accentArgb)
    else -> BackdropSource.Black
}

/** Pure center-crop math filling an arbitrary viewport aspect ratio (16:9, 21:9, square foldable, portrait) with zero letterbox bars. */
internal fun fullScreenCenterCrop(imgW: Int, imgH: Int, dstW: Float, dstH: Float): Pair<IntOffset, IntSize> {
    val iw = imgW.coerceAtLeast(1)
    val ih = imgH.coerceAtLeast(1)
    val w = dstW.coerceAtLeast(1f)
    val h = dstH.coerceAtLeast(1f)
    val scale = max(w / iw, h / ih)
    val srcW = (w / scale).roundToInt().coerceIn(1, iw)
    val srcH = (h / scale).roundToInt().coerceIn(1, ih)
    return IntOffset((iw - srcW) / 2, (ih - srcH) / 2) to IntSize(srcW, srcH)
}

/**
 * The full-screen edge-to-edge backdrop behind the handheld dashboard: pure black in OLED mode or when nothing is
 * chosen; otherwise fills the entire screen (`0..size.width × 0..size.height`) with center-crop scaling on every
 * aspect ratio (16:9 handhelds, 21:9 phones, square foldables like Z Fold), dimmed by [LauncherPrefs.backgroundDim],
 * with a subtle left-side pivot gradient and top/bottom chrome vignettes for legibility.
 */
@Composable
fun BackgroundLayer(prefs: LauncherPrefs, file: File) {
    val backdrops = LocalAppGraph.current.backdrops
    val source = backdropSource(prefs, backdrops.count)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Keyed on the source: the previous image stays shown until the new one decodes.
    val image by produceState<ImageBitmap?>(null, source) {
        if (source == BackdropSource.Black) {
            value = null
            return@produceState
        }
        lifecycle.whileAtLeast(Lifecycle.State.STARTED) {
            value = load(source, file, backdrops)
            try {
                awaitCancellation()
            } finally {
                value = null
            }
        }
    }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(image) {
        if (image == null) {
            fade.snapTo(0f)
        } else {
            fade.snapTo(0f)
            fade.animateTo(1f, tween(Metro.Motion.BackdropFadeMs, easing = Metro.Motion.Standard))
        }
    }
    val dim = prefs.backgroundDim.coerceIn(0f, 1f)

    Box(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val gradientW = Metro.Dimens.PivotGradientWidth.toPx()
                val topVignetteH = Metro.Dimens.BackdropTop.toPx()
                val bottomVignetteH = 120.dp.toPx()
                val pivotGradient = Brush.horizontalGradient(
                    listOf(Metro.Colors.PivotGradientStart, Color.Transparent), 0f, gradientW,
                )
                val topVignette = Brush.verticalGradient(
                    listOf(Color(0x55000000), Color.Transparent), 0f, topVignetteH,
                )
                val bottomVignette = Brush.verticalGradient(
                    listOf(Color.Transparent, Color(0x55000000)),
                    (size.height - bottomVignetteH).coerceAtLeast(0f),
                    size.height,
                )
                onDrawBehind {
                    drawRect(Metro.Colors.Background)
                    val img = image ?: return@onDrawBehind
                    val alpha = fade.value
                    if (alpha <= 0f) return@onDrawBehind
                    val w = size.width
                    val h = size.height
                    val (srcOffset, srcSize) = fullScreenCenterCrop(img.width, img.height, w, h)
                    drawImage(
                        image = img,
                        srcOffset = srcOffset,
                        srcSize = srcSize,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(ceil(w).toInt().coerceAtLeast(1), ceil(h).toInt().coerceAtLeast(1)),
                        alpha = alpha,
                    )
                    if (dim > 0f) drawRect(Color.Black, Offset.Zero, Size(w, h), alpha = dim * alpha)
                    drawRect(
                        brush = pivotGradient,
                        topLeft = Offset.Zero,
                        size = Size(gradientW, h),
                        alpha = alpha,
                    )
                    drawRect(
                        brush = topVignette,
                        topLeft = Offset.Zero,
                        size = Size(w, topVignetteH),
                        alpha = alpha,
                    )
                    drawRect(
                        brush = bottomVignette,
                        topLeft = Offset(0f, (h - bottomVignetteH).coerceAtLeast(0f)),
                        size = Size(w, bottomVignetteH.coerceAtMost(h)),
                        alpha = alpha,
                    )
                }
            },
    )
}

private suspend fun load(source: BackdropSource, photo: File, backdrops: BackdropStore): ImageBitmap? {
    val file = when (source) {
        BackdropSource.Black -> return null
        is BackdropSource.Photo -> photo
        is BackdropSource.Procedural -> runCatching { backdrops.file(source.index, source.accentArgb) }.getOrNull() ?: return null
    }
    return withContext(Dispatchers.IO) {
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        runCatching { BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap() }.getOrNull()
    }
}

@Preview(widthDp = 960, heightDp = 540, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun BackgroundLayerPreview() = PreviewHost {
    BackgroundLayer(LauncherPrefs(oled = false), File("background.jpg"))
}
