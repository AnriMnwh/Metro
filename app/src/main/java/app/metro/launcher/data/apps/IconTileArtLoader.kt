package app.metro.launcher.data.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.GameArt
import app.metro.launcher.core.TileArt
import app.metro.launcher.core.TileArtLoader
import app.metro.launcher.data.art.artShapeFor
import app.metro.launcher.data.art.decodeWithinBudget
import app.metro.launcher.ui.theme.Metro
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Every bitmap is tile-sized and drawn unscaled. Adaptive icons: the foreground layer is a square of
 * [Metro.Dimens.AdaptiveForegroundScale] x the height above the label band on square tiles (centred in that area), or
 * [Metro.Dimens.WideForegroundScale] x tile height on wide ones (centred, clear of the hero caption), faded out past
 * its safe zone. The background layer covers the tile when plain, else sits under the foreground at the same size.
 * [TileArt.backgroundColor] is the colour behind the label. Legacy icons: no background bitmap, average colour fill,
 * icon at LegacyIcon/TileUnit of tile height. Wide tiles also get the app's banner, if it declares one.
 *
 * Game art: when [gameArt] has a file on disk for the key at the tile's shape, that file becomes [TileArt.banner]
 * instead (never a network call: only [GameArt.cached] is used). Only games ever get such a file. The file's
 * modification time is part of the cache key, so a new choice or a reset shows on the tile's next load.
 *
 * Icon fallback: when [key] has no game art, the tile shows the icon of [iconKey]'s key when that is non-null, else
 * its own ([key]). ROMs pass their emulator's launcher key, so every ROM of one emulator draws the same icon from a
 * single cache entry.
 */
class IconTileArtLoader(
    private val context: Context,
    private val gameArt: () -> GameArt = { GameArt.Off },
    private val iconKey: (AppKey) -> AppKey? = { null },
) : TileArtLoader {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val cache = object : LruCache<String, TileArt>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: TileArt): Int =
            bytes(value.background) + bytes(value.foreground) + bytes(value.banner)
    }

    /** Last game-art stamp cached per key and size (only touched while game art is on). */
    private val stamps = ConcurrentHashMap<String, Long>()

    override suspend fun load(key: AppKey, widthPx: Int, heightPx: Int): TileArt = withContext(Dispatchers.Default) {
        val w = widthPx.coerceAtLeast(1)
        val h = heightPx.coerceAtLeast(1)
        val games = gameArt()
        // In-memory lookup; only an app that has art pays a file stat, for its stamp.
        val art = games.cached(key, artShapeFor(w, h))
        if (art != null) {
            // Game art is per key: two ROMs of one emulator must never share a banner.
            val sized = "${key.value}@${w}x$h#"
            val stamp = art.lastModified()
            val ck = sized + stamp
            cache.get(ck)?.let { return@withContext it }
            renderGameArt(art, w, h)?.let { out ->
                // Drop this size's art from before a choice or reset (only game art changes the stamp).
                val old = stamps.put(sized, stamp)
                if (old != null && old != stamp) cache.remove(sized + old)
                cache.put(ck, out)
                return@withContext out
            }
        }
        // No game art: the tile draws the fallback icon (a ROM's emulator), so that key shares one entry.
        val icon = iconKey(key) ?: key
        val ck = "${icon.value}@${w}x$h#"
        cache.get(ck) ?: render(icon, w, h).also { cache.put(ck, it) }
    }

    /** Game art from [file], cover-cropped to the tile in RGB_565; null if it does not decode. */
    private fun renderGameArt(file: File, w: Int, h: Int): TileArt? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h) sample *= 2
        if (!decodeWithinBudget(bounds.outWidth, bounds.outHeight, sample, w, h)) {
            // Not art Metro wrote (it is always near the tile size): drop it rather than decode a bomb.
            file.delete()
            return null
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val src = BitmapFactory.decodeFile(file.path, opts) ?: return null
        val banner = if (src.width == w && src.height == h) {
            src
        } else {
            val s = max(w / src.width.toFloat(), h / src.height.toFloat())
            val cw = (w / s).roundToInt().coerceIn(1, src.width)
            val ch = (h / s).roundToInt().coerceIn(1, src.height)
            val left = (src.width - cw) / 2
            val top = (src.height - ch) / 2
            Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).also { out ->
                Canvas(out).drawBitmap(src, Rect(left, top, left + cw, top + ch), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                src.recycle()
            }
        }
        // The label sits bottom-left: its colour decides the label's (dark text on light art).
        val labelBand = (h * (Metro.Dimens.TileLabelBand / Metro.Dimens.TileUnit)).roundToInt().coerceIn(1, h)
        val band = Bitmap.createBitmap(banner, 0, h - labelBand, (w / 2).coerceAtLeast(1), labelBand)
        val labelColor = averageColor(band)
        if (band !== banner) band.recycle()
        // The banner replaces the icon, so the foreground is a 1x1 stand-in.
        return TileArt(null, labelColor, createBitmap(1, 1).asImageBitmap(), banner.asImageBitmap())
    }

    /**
     * Drops every cached size for [packageName]'s activities, including entries shared through [iconKey] (a ROM's
     * emulator icon is cached under that emulator's own launcher key, so it is covered by the same prefix).
     */
    fun evict(packageName: String) {
        val prefix = "$packageName/"
        cache.snapshot().keys.filter { it.startsWith(prefix) }.forEach { cache.remove(it) }
    }

    override fun clear() {
        cache.evictAll()
        stamps.clear()
    }

    private fun activityFor(key: AppKey): LauncherActivityInfo? {
        val cn = ComponentName.unflattenFromString(key.value) ?: return null
        return runCatching {
            launcherApps.getActivityList(cn.packageName, Process.myUserHandle()).firstOrNull { it.componentName == cn }
        }.getOrNull()
    }

    private fun render(key: AppKey, w: Int, h: Int): TileArt {
        val activity = activityFor(key)
        val icon = activity?.let { runCatching { it.getIcon(0) }.getOrNull() } ?: context.packageManager.defaultActivityIcon
        val wide = w >= h * Metro.Dimens.WideTileAspect
        val banner = if (wide) activity?.let { bannerFor(it, w, h) } else null
        // Square tiles frame the icon in the area above their label; wide tiles centre it (small enough to clear the
        // hero's caption band).
        val labelBand = (h * (Metro.Dimens.TileLabelBand / Metro.Dimens.TileUnit)).roundToInt()
        val cx = w / 2
        val cy = if (wide) h / 2 else (h - labelBand) / 2
        if (icon is AdaptiveIconDrawable) {
            val side = (if (wide) h * Metro.Dimens.WideForegroundScale else (h - labelBand) * Metro.Dimens.AdaptiveForegroundScale)
                .roundToInt().coerceAtLeast(1)
            val bgLayer = icon.background
            val probe = bgLayer?.let(::probeLayer)
            val bg = when (probe) {
                is LayerProbe.Solid, null -> null
                LayerProbe.Gradient -> layerBackgroundGradient(bgLayer, w, h)
                LayerProbe.Artwork -> layerBackgroundArtwork(bgLayer, w, h, side, cx, cy)
            }
            val fg = if (wide) {
                feathered(drawInto(icon.foreground ?: icon, side, side, 0, 0, side, side), side / 2, side / 2, side)
            } else {
                feathered(drawInto(icon.foreground ?: icon, w, h, cx - side / 2, cy - side / 2, side, side), cx, cy, side)
            }
            val labelColor = when (probe) {
                is LayerProbe.Solid -> probe.color
                else -> bg?.let {
                    val band = Bitmap.createBitmap(it, 0, (it.height - (it.height * (Metro.Dimens.TileLabelBand / Metro.Dimens.TileUnit)).roundToInt()).coerceIn(0, it.height - 1), (it.width / 2).coerceAtLeast(1), ((it.height * (Metro.Dimens.TileLabelBand / Metro.Dimens.TileUnit)).roundToInt()).coerceIn(1, it.height))
                    val c = averageColor(band)
                    if (band !== it) band.recycle()
                    c
                }
            }
            return TileArt(bg?.asImageBitmap(), labelColor ?: Color.Black, fg.asImageBitmap(), banner)
        }
        val size = (h * (Metro.Dimens.LegacyIcon / Metro.Dimens.TileUnit)).roundToInt().coerceAtLeast(1)
        val fg = if (wide) {
            drawInto(icon, size, size, 0, 0, size, size)
        } else {
            drawInto(icon, w, h, cx - size / 2, cy - size / 2, size, size)
        }
        return TileArt(null, averageColor(fg), fg.asImageBitmap(), banner)
    }

    /** The activity's banner (or its app's), centre-cropped to the tile; null when the app declares none. */
    private fun bannerFor(activity: LauncherActivityInfo, w: Int, h: Int): ImageBitmap? = runCatching {
        val drawable = activity.activityInfo.loadBanner(context.packageManager) ?: return@runCatching null
        val iw = drawable.intrinsicWidth.takeIf { it > 0 } ?: w
        val ih = drawable.intrinsicHeight.takeIf { it > 0 } ?: h
        // Cover: scale the intrinsic aspect up until both sides reach the tile, then centre.
        val s = max(w / iw.toFloat(), h / ih.toFloat())
        val dw = (iw * s).roundToInt()
        val dh = (ih * s).roundToInt()
        drawInto(drawable, w, h, (w - dw) / 2, (h - dh) / 2, dw, dh).asImageBitmap()
    }.getOrNull()

    private sealed interface LayerProbe {
        data class Solid(val color: Color) : LayerProbe
        data object Gradient : LayerProbe
        data object Artwork : LayerProbe
    }

    /** Soft gradient layer rendered at 1/4 resolution in RGB_565; scaled smoothly by ContentScale.Crop. */
    private fun layerBackgroundGradient(layer: Drawable, w: Int, h: Int): Bitmap {
        val gw = (w / 4).coerceAtLeast(32)
        val gh = (h / 4).coerceAtLeast(32)
        val cover = max(gw, gh)
        return drawInto(layer, gw, gh, (gw - cover) / 2, (gh - cover) / 2, cover, cover, Bitmap.Config.RGB_565)
    }

    /** Artwork layer drawn at [side] around the same centre, with edge colour filling the rest in RGB_565. */
    private fun layerBackgroundArtwork(layer: Drawable, w: Int, h: Int, side: Int, cx: Int, cy: Int): Bitmap {
        val square = drawInto(layer, side, side, 0, 0, side, side)
        val edge = square[0, side / 2]
        val out = createBitmap(w, h, Bitmap.Config.RGB_565)
        Canvas(out).apply {
            drawColor(if ((edge ushr 24) >= 0x80) edge else averageColor(square).toArgb())
            drawBitmap(square, (cx - side / 2).toFloat(), (cy - side / 2).toFloat(), null)
        }
        square.recycle()
        return out
    }

    private fun probeLayer(layer: Drawable): LayerProbe {
        val probe = drawInto(layer, PROBE, PROBE, 0, 0, PROBE, PROBE)
        val px = IntArray(PROBE * PROBE)
        probe.getPixels(px, 0, PROBE, 0, 0, PROBE, PROBE)
        probe.recycle()
        var rSum = 0; var gSum = 0; var bSum = 0
        for (p in px) {
            rSum += (p shr 16) and 0xFF
            gSum += (p shr 8) and 0xFF
            bSum += p and 0xFF
        }
        val r = rSum / px.size
        val g = gSum / px.size
        val b = bSum / px.size
        var maxDev = 0
        for (p in px) {
            val dr = abs(((p shr 16) and 0xFF) - r)
            val dg = abs(((p shr 8) and 0xFF) - g)
            val db = abs((p and 0xFF) - b)
            val d = max(dr, max(dg, db))
            if (d > maxDev) maxDev = d
        }
        return when {
            maxDev <= SOLID_DEVIATION -> LayerProbe.Solid(Color(r, g, b))
            maxDev <= PLAIN_DEVIATION -> LayerProbe.Gradient
            else -> LayerProbe.Artwork
        }
    }

    /**
     * Fades the foreground layer out beyond its safe zone. Launchers clip that margin with the icon mask; drawn
     * unmasked on a larger tile, its shadows and sheens would end in a hard square edge.
     */
    private fun feathered(fg: Bitmap, cx: Int, cy: Int, side: Int): Bitmap {
        val radius = side / 2f
        val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx.toFloat(), cy.toFloat(), radius,
                intArrayOf(AndroidColor.BLACK, AndroidColor.BLACK, AndroidColor.TRANSPARENT),
                floatArrayOf(0f, SAFE_ZONE, 1f),
                Shader.TileMode.CLAMP,
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        Canvas(fg).drawRect(0f, 0f, fg.width.toFloat(), fg.height.toFloat(), mask)
        return fg
    }

    private fun drawInto(
        drawable: Drawable,
        w: Int,
        h: Int,
        left: Int,
        top: Int,
        dw: Int,
        dh: Int,
        config: Bitmap.Config = Bitmap.Config.ARGB_8888,
    ): Bitmap {
        val out = createBitmap(w, h, config)
        val old = Rect(drawable.bounds)
        drawable.setBounds(left, top, left + dw, top + dh)
        drawable.draw(Canvas(out))
        drawable.bounds = old
        return out
    }

    private fun bytes(image: ImageBitmap?): Int =
        image?.let { img -> runCatching { img.asAndroidBitmap().allocationByteCount }.getOrElse { img.width * img.height * 4 } } ?: 0

    /** Mean of the non-transparent pixels of a 16x16 downscale. */
    private fun averageColor(src: Bitmap): Color {
        val small = Bitmap.createScaledBitmap(src, 16, 16, true)
        val px = IntArray(256)
        small.getPixels(px, 0, 16, 0, 0, 16, 16)
        if (small !== src) small.recycle()
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        for (p in px) {
            if ((p ushr 24) < 0x80) continue
            r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF; n++
        }
        if (n == 0) return Color.Black
        return Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    private companion object {
        const val CACHE_BYTES = 12 * 1024 * 1024
        const val PROBE = 24
        const val SOLID_DEVIATION = 6
        const val PLAIN_DEVIATION = 40

        /** The adaptive-icon safe zone (66 of 108 dp) as a fraction of the layer's half-side. */
        const val SAFE_ZONE = 66f / 108f
    }
}
