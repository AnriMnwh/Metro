package app.metro.launcher.data.img

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.metro.launcher.core.RemoteImages
import app.metro.core.io.Http
import app.metro.core.io.HttpResult
import app.metro.launcher.data.net.onMeteredNetwork
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Remote images: original bytes on disk in `cacheDir/img` ([DiskLru], 50 MB by last access), decoded per request at
 * exactly the requested size (sampled with `inSampleSize`, then centre-cropped) in RGB_565, and kept in a 6 MB memory
 * LRU that [release] empties. https only. Images not on disk are not downloaded on a metered network.
 */
class RemoteImageCache(
    private val context: Context,
    private val http: Http,
    clock: () -> Long = System::currentTimeMillis,
) : RemoteImages {
    private val dir = File(context.cacheDir, "img")
    private val disk = DiskLru(dir, DiskLru.DEFAULT_MAX_BYTES, clock)
    private val diskLock = Mutex()
    private val downloads = AtomicLong()
    private val memory = object : LruCache<String, ImageBitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.asAndroidBitmap().byteCount
    }

    override suspend fun load(url: String, widthPx: Int, heightPx: Int): ImageBitmap? {
        if (widthPx <= 0 || heightPx <= 0 || !isHttps(url)) return null
        val memKey = "${widthPx}x$heightPx $url"
        memory.get(memKey)?.let { return it }
        val key = withContext(Dispatchers.IO) { hash(url) }
        val file = diskLock.withLock { withContext(Dispatchers.IO) { disk.get(key) } } ?: download(url, key) ?: return null
        val bitmap = withContext(Dispatchers.Default) { decode(file, widthPx, heightPx) }
        if (bitmap == null) {
            // Not an image (or evicted mid-read): drop it so the next request starts clean.
            diskLock.withLock { withContext(Dispatchers.IO) { disk.remove(key) } }
            return null
        }
        return bitmap.asImageBitmap().also { memory.put(memKey, it) }
    }

    override fun release() = memory.evictAll()

    override suspend fun wipe() {
        release()
        diskLock.withLock { withContext(Dispatchers.IO) { disk.clear() } }
    }

    private suspend fun download(url: String, key: String): File? {
        if (withContext(Dispatchers.IO) { context.onMeteredNetwork() }) return null
        val part = File(dir, "$key.${downloads.incrementAndGet()}${DiskLru.TMP_SUFFIX}")
        return when (http.download(url, part, Http.IMAGE_CAP.toLong())) {
            is HttpResult.Ok -> diskLock.withLock {
                withContext(Dispatchers.IO) {
                    try {
                        disk.put(key, part)
                    } catch (_: IOException) {
                        part.delete() // wiped while downloading
                        null
                    }
                }
            }
            else -> null
        }
    }

    private fun isHttps(url: String): Boolean = try {
        val uri = URI(url)
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()
    } catch (_: Exception) {
        false
    }

    private fun hash(url: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val b = digest[i].toInt() and 0xFF
            out[2 * i] = HEX[b ushr 4]
            out[2 * i + 1] = HEX[b and 0xF]
        }
        return String(out)
    }

    private fun decode(file: File, w: Int, h: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        // Even sampled, the decoder walks every source pixel: refuse absurd sources outright (the caller deletes them).
        if (srcW <= 0 || srcH <= 0 || srcW.toLong() * srcH > MAX_SOURCE_PIXELS) return null
        var sample = 1
        while (srcW / (sample * 2) >= w && srcH / (sample * 2) >= h) sample *= 2
        // A decode bomb (e.g. 1,000,000×209) cannot be sampled down on its short side, so sample further until the
        // decode fits the budget: 4× the target area (at least 1 MP, so a 1000×200 banner still serves a 64×64
        // thumbnail) and never over 4 MP. A degenerate image then decodes small and harmless instead of at ~418 MB.
        val budget = maxOf(4L * w * h, MIN_DECODE_BUDGET).coerceAtMost(MAX_DECODE_PIXELS)
        while (((srcW + sample - 1) / sample).toLong() * ((srcH + sample - 1) / sample) > budget) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val src = BitmapFactory.decodeFile(file.path, opts) ?: return null
        if (src.width == w && src.height == h) return src
        // Centre crop: the largest source rect with the target's aspect.
        val crop = if (src.width.toLong() * h > src.height.toLong() * w) {
            val cw = (src.height.toLong() * w / h).toInt().coerceIn(1, src.width)
            val x = (src.width - cw) / 2
            Rect(x, 0, x + cw, src.height)
        } else {
            val ch = (src.width.toLong() * h / w).toInt().coerceIn(1, src.height)
            val y = (src.height - ch) / 2
            Rect(0, y, src.width, y + ch)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        Canvas(out).drawBitmap(src, crop, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        return out
    }

    private companion object {
        val HEX = "0123456789abcdef".toCharArray()
        const val MEMORY_BYTES = 6 * 1024 * 1024
        const val MAX_DECODE_PIXELS = 4_000_000L
        const val MIN_DECODE_BUDGET = 1_000_000L
        const val MAX_SOURCE_PIXELS = 64_000_000L
    }
}
