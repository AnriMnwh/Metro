package app.metro.core.apps

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserManager
import android.util.DisplayMetrics
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import app.metro.core.model.AppKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

data class InstalledIconPack(
    val packageName: String,
    val label: String,
)

class ResolvedAppIcon(
    val monochromeGlyph: ImageBitmap?,
    val hasNativeMonochrome: Boolean,
    val fullIcon: ImageBitmap,
    val brandColor: Color,
)

/**
 * Shared icon & glyph loader supporting:
 * 1. **External Android Icon Packs** (`org.adw.launcher.THEMES`, `com.novalauncher.THEME`, `com.anddoes.launcher.THEME`).
 * 2. **Android 13+ Native Monochrome Icons** (`AdaptiveIconDrawable.monochrome`).
 * 3. **Full-Color App Icons** for apps that do not provide a native monochrome layer.
 */
class MonochromeIconLoader(context: Context, private val maxCacheBytes: Int = 8 * 1024 * 1024) {
    private val app = context.applicationContext
    private val launcherApps = app.getSystemService(LauncherApps::class.java)
    private val userManager = app.getSystemService(UserManager::class.java)
    private val primaryUser = Process.myUserHandle()

    private data class IconPackSnapshot(
        val pkg: String = "",
        val resources: Resources? = null,
        val filter: Map<String, String> = emptyMap(),
        val needsReload: Boolean = false,
    )

    private val packMutex = Mutex()
    @Volatile private var packSnapshot = IconPackSnapshot()

    private val cache = object : LruCache<String, ResolvedAppIcon>(maxCacheBytes) {
        override fun sizeOf(key: String, value: ResolvedAppIcon): Int {
            val monoBytes = value.monochromeGlyph?.let { it.width * it.height * 4 } ?: 0
            val fullBytes = value.fullIcon.width * value.fullIcon.height * 4
            return (monoBytes + fullBytes).coerceAtLeast(1)
        }
    }

    fun listInstalledIconPacks(): List<InstalledIconPack> {
        val pm = app.packageManager
        val actions = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.anddoes.launcher.THEME")
        val seen = LinkedHashMap<String, InstalledIconPack>()
        for (action in actions) {
            val matches = runCatching { pm.queryIntentActivities(Intent(action), 0) }.getOrDefault(emptyList())
            for (ri in matches) {
                val pkg = ri.activityInfo.packageName
                if (pkg == app.packageName || pkg in seen) continue
                val lbl = ri.loadLabel(pm).toString().trim().ifEmpty { pkg }
                seen[pkg] = InstalledIconPack(pkg, lbl)
            }
        }
        return seen.values.sortedBy { it.label.lowercase() }
    }

    suspend fun setIconPack(packageName: String) {
        packMutex.withLock {
            val clean = packageName.trim()
            if (clean == packSnapshot.pkg) return
            if (clean.isEmpty()) {
                packSnapshot = IconPackSnapshot()
                clear()
                return
            }
            val loaded = withContext(Dispatchers.IO) { loadIconPackAppFilter(app.packageManager, clean) }
            packSnapshot = IconPackSnapshot(
                pkg = clean,
                resources = loaded?.first,
                filter = loaded?.second.orEmpty(),
            )
            clear()
        }
    }

    /** Synchronous in-memory cache lookup so 120 Hz lists render cached glyphs on frame 0 without blank flicker. */
    fun peek(key: AppKey, sizePx: Int): ResolvedAppIcon? {
        val target = sizePx.coerceIn(32, 384)
        val snap = packSnapshot
        val cacheKey = "${key.value}@$target#${snap.pkg}"
        return synchronized(cache) { cache.get(cacheKey) }
    }

    suspend fun load(key: AppKey, sizePx: Int): ResolvedAppIcon? = withContext(Dispatchers.Default) {
        val target = sizePx.coerceIn(32, 384)
        var snap = packSnapshot
        if (snap.needsReload && snap.pkg.isNotEmpty()) {
            packMutex.withLock {
                val cur = packSnapshot
                if (cur.needsReload && cur.pkg.isNotEmpty()) {
                    val loaded = withContext(Dispatchers.IO) { loadIconPackAppFilter(app.packageManager, cur.pkg) }
                    packSnapshot = if (loaded != null) {
                        IconPackSnapshot(pkg = cur.pkg, resources = loaded.first, filter = loaded.second)
                    } else {
                        IconPackSnapshot()
                    }
                }
                snap = packSnapshot
            }
        }
        val cacheKey = "${key.value}@$target#${snap.pkg}"
        synchronized(cache) { cache.get(cacheKey) }?.let { return@withContext it }

        val (cn, serial) = parseAppKeyComponentAndSerial(key) ?: return@withContext null
        val handle = if (serial == 0L) primaryUser else (userManager?.getUserForSerialNumber(serial) ?: primaryUser)

        // 1. If an external Icon Pack is active, check it FIRST (global priority)!
        val packDrawable = loadFromIconPack(snap, cn)
        if (packDrawable != null) {
            val packRendered = runCatching { decodeIconPackDrawable(packDrawable, target) }.getOrNull()
            if (packRendered != null) {
                if (packSnapshot === snap) synchronized(cache) { cache.put(cacheKey, packRendered) }
                return@withContext packRendered
            }
        }

        // 2. Fallback: Android 13+ AdaptiveIconDrawable.monochrome -> Full Icon
        val info = runCatching {
            launcherApps.getActivityList(cn.packageName, handle).firstOrNull { it.componentName == cn }
        }.getOrNull() ?: return@withContext null

        val drawable = runCatching { info.getIcon(DisplayMetrics.DENSITY_XXXHIGH) }.getOrNull()
            ?: return@withContext null

        val resolved = runCatching { decodeDrawable(drawable, target) }.getOrNull() ?: return@withContext null
        if (packSnapshot === snap) synchronized(cache) { cache.put(cacheKey, resolved) }
        resolved
    }

    @SuppressLint("DiscouragedApi")
    private fun loadFromIconPack(snap: IconPackSnapshot, cn: ComponentName): Drawable? {
        val pkg = snap.pkg
        val res = snap.resources
        if (pkg.isEmpty() || res == null) return null
        val drawableName = snap.filter[cn.flattenToString()]
            ?: snap.filter[cn.packageName]
            ?: return null
        val id = res.getIdentifier(drawableName, "drawable", pkg).takeIf { it != 0 }
            ?: res.getIdentifier(drawableName, "mipmap", pkg).takeIf { it != 0 }
            ?: return null
        return runCatching { res.getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null) }.getOrNull()
    }

    fun evictPackage(packageName: String) {
        val currentPack = packSnapshot.pkg
        if (currentPack.isNotEmpty() && packageName == currentPack) {
            packSnapshot = IconPackSnapshot(pkg = currentPack, needsReload = true)
            clear()
            return
        }
        val prefix = "$packageName/"
        synchronized(cache) {
            val keys = cache.snapshot().keys.filter { it.startsWith(prefix) }
            for (k in keys) cache.remove(k)
        }
    }

    fun trimToHalf() {
        synchronized(cache) { cache.trimToSize((maxCacheBytes / 2).coerceAtLeast(1024 * 1024)) }
    }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
    }

    companion object {
        @SuppressLint("DiscouragedApi")
        private fun loadIconPackAppFilter(pm: PackageManager, pkg: String): Pair<Resources, Map<String, String>>? = runCatching {
            val res = pm.getResourcesForApplication(pkg)
            val map = HashMap<String, String>(512)
            val xmlId = res.getIdentifier("appfilter", "xml", pkg)
            if (xmlId != 0) {
                res.getXml(xmlId).use { parser -> parseAppFilterXml(parser, map) }
            } else {
                res.assets.open("appfilter.xml").use { stream ->
                    val parser = XmlPullParserFactory.newInstance().newPullParser()
                    parser.setInput(stream, "UTF-8")
                    parseAppFilterXml(parser, map)
                }
            }
            res to map
        }.getOrNull()

        private fun parseAppFilterXml(parser: XmlPullParser, out: MutableMap<String, String>) {
            val compRegex = Regex("""ComponentInfo\{([^}]+)\}""")
            var event = parser.eventType
            var items = 0
            while (event != XmlPullParser.END_DOCUMENT && items < 12_000) {
                if (event == XmlPullParser.DOCDECL || event == XmlPullParser.ENTITY_REF) {
                    throw SecurityException("Disallowed XML DTD/entity in icon pack appfilter.xml")
                }
                if (event == XmlPullParser.START_TAG && parser.name == "item") {
                    items++
                    val compAttr = parser.getAttributeValue(null, "component").orEmpty()
                    val drawableAttr = parser.getAttributeValue(null, "drawable").orEmpty()
                    if (compAttr.isNotEmpty() && drawableAttr.isNotEmpty()) {
                        val compStr = compRegex.find(compAttr)?.groupValues?.getOrNull(1)
                        if (!compStr.isNullOrEmpty()) {
                            out[compStr] = drawableAttr
                            val slash = compStr.indexOf('/')
                            if (slash > 0) out.putIfAbsent(compStr.substring(0, slash), drawableAttr)
                        }
                    }
                }
                event = parser.nextToken()
            }
        }

        private fun decodeIconPackDrawable(drawable: Drawable, sizePx: Int): ResolvedAppIcon {
            if (drawable is AdaptiveIconDrawable) return decodeDrawable(drawable, sizePx)
            val full = renderPlainDrawable(drawable, sizePx)
            val brand = sampleAverageColor(full, fallback = Color(0xFF1BA1E2))
            return ResolvedAppIcon(
                monochromeGlyph = null,
                hasNativeMonochrome = false,
                fullIcon = full.asImageBitmap(),
                brandColor = brand,
            )
        }

        fun decodeDrawable(drawable: Drawable, sizePx: Int): ResolvedAppIcon {
            if (drawable is AdaptiveIconDrawable) {
                val monoLayer = drawable.monochrome
                val rawNativeMono = monoLayer?.let { renderWhiteLayer(it, sizePx, insetFraction = -0.18f) }
                val nativeMono = if (rawNativeMono != null && isValidGlyphBitmap(rawNativeMono)) {
                    rawNativeMono
                } else {
                    rawNativeMono?.recycle()
                    null
                }
                val full = renderAdaptiveSquare(drawable, sizePx)
                val brand = sampleAverageColor(full, fallback = Color(0xFF1BA1E2))
                return ResolvedAppIcon(
                    monochromeGlyph = nativeMono?.asImageBitmap(),
                    hasNativeMonochrome = nativeMono != null,
                    fullIcon = full.asImageBitmap(),
                    brandColor = brand,
                )
            } else {
                val full = renderPlainDrawable(drawable, sizePx)
                val brand = sampleAverageColor(full, fallback = Color(0xFF1BA1E2))
                return ResolvedAppIcon(
                    monochromeGlyph = null,
                    hasNativeMonochrome = false,
                    fullIcon = full.asImageBitmap(),
                    brandColor = brand,
                )
            }
        }

        private fun isValidGlyphBitmap(bmp: Bitmap): Boolean {
            val w = bmp.width
            val h = bmp.height
            if (w <= 0 || h <= 0) return false
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            var visible = 0
            for (p in pixels) {
                if ((p ushr 24) >= 48) visible++
            }
            val ratio = visible.toFloat() / pixels.size
            return ratio in 0.015f..0.88f
        }

        private fun renderWhiteLayer(layer: Drawable, sizePx: Int, insetFraction: Float): Bitmap {
            val bmp = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val pad = (sizePx * insetFraction).toInt()
            val copy = layer.constantState?.newDrawable()?.mutate() ?: layer.mutate()
            copy.setBounds(pad, pad, sizePx - pad, sizePx - pad)
            copy.colorFilter = PorterDuffColorFilter(AndroidColor.WHITE, PorterDuff.Mode.SRC_IN)
            copy.draw(canvas)
            return bmp
        }

        private fun renderAdaptiveSquare(adaptive: AdaptiveIconDrawable, sizePx: Int): Bitmap {
            val bmp = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val pad = -(sizePx * 0.16f).toInt()
            adaptive.background?.mutate()?.let { bg ->
                bg.setBounds(pad, pad, sizePx - pad, sizePx - pad)
                bg.draw(canvas)
            }
            adaptive.foreground?.mutate()?.let { fg ->
                fg.setBounds(pad, pad, sizePx - pad, sizePx - pad)
                fg.draw(canvas)
            }
            return bmp
        }

        private fun renderPlainDrawable(drawable: Drawable, sizePx: Int): Bitmap {
            val bmp = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val copy = drawable.constantState?.newDrawable()?.mutate() ?: drawable.mutate()
            copy.setBounds(0, 0, sizePx, sizePx)
            copy.draw(canvas)
            return bmp
        }

        private fun sampleAverageColor(bmp: Bitmap, fallback: Color): Color {
            val w = bmp.width
            val h = bmp.height
            if (w <= 0 || h <= 0) return fallback
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L
            val stepX = (w / 12).coerceAtLeast(1)
            val stepY = (h / 12).coerceAtLeast(1)
            var y = stepY / 2
            while (y < h) {
                var x = stepX / 2
                while (x < w) {
                    val c = bmp.getPixel(x, y)
                    val a = c ushr 24
                    if (a >= 160) {
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        val maxC = maxOf(r, g, b)
                        val minC = minOf(r, g, b)
                        if (maxC - minC > 18 || (maxC in 35..225)) {
                            rSum += r
                            gSum += g
                            bSum += b
                            count++
                        }
                    }
                    x += stepX
                }
                y += stepY
            }
            if (count == 0L) return fallback
            return Color(
                red = (rSum / count).toInt(),
                green = (gSum / count).toInt(),
                blue = (bSum / count).toInt(),
                alpha = 255,
            )
        }
    }
}
