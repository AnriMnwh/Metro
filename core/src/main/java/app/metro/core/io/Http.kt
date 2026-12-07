package app.metro.core.io

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.ConnectivityManager
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** True when the active network is metered (or unknown), so automatic background refreshes can wait for Wi-Fi. */
fun Context.onMeteredNetwork(): Boolean =
    getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

/** Shared downscaling image importer for Start / Dashboard wallpapers and profile pictures. */
object ImageImporter {
    suspend fun importJpeg(
        context: Context,
        uri: Uri,
        dest: File,
        maxWidth: Int = 2560,
        maxHeight: Int = 2560,
        quality: Int = 90,
    ): Boolean = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val scale = min(1f, min(maxWidth.toFloat() / w, maxHeight.toFloat() / h))
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
            try {
                tmp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it)) }
            } finally {
                bitmap.recycle()
            }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }
}

sealed interface HttpResult<out T> {
    class Ok<T>(val body: T, val etag: String?, val lastModified: String?) : HttpResult<T>
    data object NotModified : HttpResult<Nothing>
    data class Status(val code: Int) : HttpResult<Nothing>
    data object TooLarge : HttpResult<Nothing>
    data object Failed : HttpResult<Nothing>
}

/**
 * Shared hardened HTTPS client for `:app` (feeds, SteamGridDB) and `:phone` (Open-Meteo weather live tile).
 * Enforces public-IP checks (blocks private/loopback/link-local unless [allowLoopbackHttp] in tests), bounded
 * redirects without credential forwarding, strict byte caps, and immediate socket disconnect on cancellation.
 */
class Http(
    private val allowLoopbackHttp: Boolean = false,
    private val userAgent: String = "Metro",
) {
    private val permits = Semaphore(MAX_PARALLEL)
    private val io = Dispatchers.IO.asExecutor()

    suspend fun get(
        url: String,
        maxBytes: Int,
        etag: String? = null,
        lastModified: String? = null,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
    ): HttpResult<ByteArray> = exchange(url, maxBytes.toLong(), etag, lastModified, headers, followRedirects) { input, length ->
        readCapped(input, maxBytes, length)
    }

    suspend fun getPrefix(
        url: String,
        maxBytes: Int,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
    ): HttpResult<ByteArray> = exchange(url, maxBytes.toLong(), null, null, headers, followRedirects, truncate = true) { input, length ->
        readPrefix(input, maxBytes, length)
    }

    suspend fun download(
        url: String,
        dest: File,
        maxBytes: Long,
        etag: String? = null,
        lastModified: String? = null,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
    ): HttpResult<File> = exchange(url, maxBytes, etag, lastModified, headers, followRedirects, discard = { dest.delete() }) { input, _ ->
        if (copyCapped(input, dest, maxBytes)) dest else null
    }

    private suspend fun <T : Any> exchange(
        url: String,
        maxBytes: Long,
        etag: String?,
        lastModified: String?,
        headers: Map<String, String>,
        followRedirects: Boolean,
        truncate: Boolean = false,
        discard: () -> Unit = {},
        body: (InputStream, Long) -> T?,
    ): HttpResult<T> {
        val target = allowed(url) ?: return HttpResult.Failed
        return permits.withPermit {
            val activeConn = AtomicReference<HttpURLConnection?>(null)
            suspendCancellableCoroutine<HttpResult<T>> { cont ->
                cont.invokeOnCancellation { io.execute { activeConn.get()?.disconnect() } }
                io.execute {
                    val result: HttpResult<T> = try {
                        perform(target, activeConn, maxBytes, etag, lastModified, headers, followRedirects, truncate, body)
                    } catch (_: Exception) {
                        HttpResult.Failed
                    } catch (e: Throwable) {
                        discard()
                        cont.resumeWithException(e)
                        return@execute
                    } finally {
                        activeConn.getAndSet(null)?.disconnect()
                    }
                    if (result !is HttpResult.Ok) discard()
                    cont.resume(result) { _, _, _ -> discard() }
                }
            }
        }
    }

    private fun <T : Any> perform(
        initialTarget: URL,
        activeConn: AtomicReference<HttpURLConnection?>,
        maxBytes: Long,
        etag: String?,
        lastModified: String?,
        headers: Map<String, String>,
        followRedirects: Boolean,
        truncate: Boolean,
        body: (InputStream, Long) -> T?,
    ): HttpResult<T> {
        var currentUrl = initialTarget
        var currentHeaders = headers
        for (hop in 0..MAX_REDIRECTS) {
            if (!allowedHostAddress(currentUrl)) return HttpResult.Failed
            val conn = currentUrl.openConnection() as HttpURLConnection
            activeConn.getAndSet(conn)?.disconnect()
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", userAgent)
            headerValue(etag)?.let { conn.setRequestProperty("If-None-Match", it) }
            headerValue(lastModified)?.let { conn.setRequestProperty("If-Modified-Since", it) }
            for ((k, v) in currentHeaders) headerValue(v)?.let { conn.setRequestProperty(k, it) }
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                if (!followRedirects || hop == MAX_REDIRECTS) return HttpResult.Status(code)
                val location = conn.getHeaderField("Location") ?: return HttpResult.Status(code)
                val nextStr = try {
                    currentUrl.toURI().resolve(location).toString()
                } catch (_: Exception) {
                    return HttpResult.Failed
                }
                val nextUrl = allowed(nextStr) ?: return HttpResult.Failed
                currentUrl = nextUrl
                currentHeaders = currentHeaders.filterKeys {
                    !it.equals("Authorization", ignoreCase = true) && !it.equals("Cookie", ignoreCase = true)
                }
                continue
            }
            return when (code) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> HttpResult.NotModified
                HttpURLConnection.HTTP_OK -> {
                    val length = conn.contentLengthLong
                    if (!truncate && length > maxBytes) return HttpResult.TooLarge
                    val value = conn.inputStream.use { body(it, length) } ?: return HttpResult.TooLarge
                    HttpResult.Ok(value, conn.getHeaderField("ETag"), conn.getHeaderField("Last-Modified"))
                }
                else -> HttpResult.Status(code)
            }
        }
        return HttpResult.Failed
    }

    private fun allowedHostAddress(url: URL): Boolean {
        val host = url.host ?: return false
        if (allowLoopbackHttp && isLoopbackHost(host)) return true
        val addrs = try {
            InetAddress.getAllByName(host)
        } catch (_: Exception) {
            return false
        }
        if (addrs.isEmpty()) return false
        return addrs.all(::isPublicAddress)
    }

    private fun allowed(url: String): URL? {
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return null
        }
        val host = uri.host ?: return null
        val ok = when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> allowLoopbackHttp && isLoopbackHost(host)
            else -> false
        }
        if (!ok) return null
        return try {
            uri.toURL()
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val MAX_PARALLEL = 3
        const val MAX_REDIRECTS = 4
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 10_000
        const val FEED_CAP = 1 shl 20
        const val IMAGE_CAP = 4 shl 20
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        fun isLoopbackHost(host: String): Boolean =
            host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) || host == "[::1]" || host == "::1"

        fun isPublicAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) return false
            val b = addr.address
            if (addr is Inet4Address && b.size == 4) {
                val first = b[0].toInt() and 0xFF
                val second = b[1].toInt() and 0xFF
                if (first == 0) return false
                if (first == 100 && (second and 0xC0) == 64) return false
            } else if (b.size == 16) {
                if ((b[0].toInt() and 0xFE) == 0xFC) return false
            }
            return true
        }

        fun headerValue(value: String?): String? =
            value?.takeIf { v -> v.isNotEmpty() && v.all { it == '\t' || it in ' '..'~' } }

        fun readCapped(input: InputStream, maxBytes: Int, declared: Long): ByteArray? =
            readLimited(input, maxBytes, declared, truncate = false)

        fun readPrefix(input: InputStream, maxBytes: Int, declared: Long = -1L): ByteArray =
            readLimited(input, maxBytes, declared, truncate = true)!!

        private fun readLimited(input: InputStream, maxBytes: Int, declared: Long, truncate: Boolean): ByteArray? {
            val out = ByteArrayOutputStream(if (declared in 0..maxBytes.toLong()) declared.toInt() else 8192)
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val limit = if (truncate) maxBytes.toLong() - total else maxBytes + 1L - total
                if (truncate && limit <= 0L) break
                val n = input.read(buf, 0, minOf(buf.size.toLong(), limit).toInt().coerceAtLeast(1))
                if (n < 0) break
                total += n
                if (!truncate && total > maxBytes) return null
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        private fun copyCapped(input: InputStream, dest: File, maxBytes: Long): Boolean {
            dest.parentFile?.mkdirs()
            val buf = ByteArray(8192)
            var total = 0L
            dest.outputStream().use { out ->
                while (true) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), maxBytes + 1L - total).toInt().coerceAtLeast(1))
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return false
                    out.write(buf, 0, n)
                }
            }
            return true
        }
    }
}
