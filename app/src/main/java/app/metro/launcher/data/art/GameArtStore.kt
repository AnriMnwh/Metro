package app.metro.launcher.data.art

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.ArtChoice
import app.metro.launcher.core.ArtResult
import app.metro.launcher.core.ArtShape
import app.metro.launcher.core.EnsureResult
import app.metro.launcher.core.GameArt
import app.metro.launcher.core.sgdbKeyValid
import app.metro.launcher.data.AtomicFiles
import app.metro.launcher.data.net.Http
import app.metro.launcher.data.net.onMeteredNetwork
import app.metro.launcher.ui.theme.Metro
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The art shape for a [w] x [h] tile, by aspect so scaled tiles keep theirs: square below the wide-tile aspect,
 * hero (about 2:1) from 1.9, wide (about 16:9) between.
 */
fun artShapeFor(w: Int, h: Int): ArtShape = when {
    w < h * Metro.Dimens.WideTileAspect -> ArtShape.SQUARE
    w >= h * HERO_ASPECT -> ArtShape.HERO
    else -> ArtShape.WIDE
}

private const val HERO_ASPECT = 1.9f

/** Largest decoded size accepted, in pixels (after sampling). */
private const val DECODE_MAX_PIXELS = 4_000_000L

/** Largest source accepted, in pixels: the decoder walks every source pixel whatever the sample size. */
private const val MAX_SOURCE_PIXELS = 64_000_000L

/** How long automatic art fetches wait after a network failure or on a metered network before asking again. */
const val ART_RETRY_MS = 5L * 60 * 1000

/**
 * Decode-bomb guard: a [srcW] x [srcH] image is at most 64 MP, and sampled by [sample] it must come out at most 4x
 * the [w] x [h] target's area and at most 4 MP. Same rules as the remote image cache.
 */
internal fun decodeWithinBudget(srcW: Int, srcH: Int, sample: Int, w: Int, h: Int): Boolean {
    if (srcW.toLong() * srcH > MAX_SOURCE_PIXELS) return false
    val px = (srcW / sample).toLong() * (srcH / sample)
    return px <= 4L * w * h && px <= DECODE_MAX_PIXELS
}

/** An app's stored state: no match until a time, or reset to its icon. */
internal class Mark(val noMatchUntilMs: Long = 0L, val reset: Boolean = false)

/** [GameArtStore.ensure]'s answer before any network step for an app with [mark], or null to go ahead. */
internal fun ensureBlocked(mark: Mark?, clientStopped: Boolean, nowMs: Long): EnsureResult? = when {
    clientStopped -> EnsureResult.NEVER
    mark != null && (mark.reset || mark.noMatchUntilMs > nowMs) -> EnsureResult.NEVER
    else -> null
}

/** What a lookup that produced no art means: only a network failure is worth another automatic try. */
internal fun ensureOutcome(result: ArtResult, clientStopped: Boolean): EnsureResult =
    if (result == ArtResult.Offline && !clientStopped) EnsureResult.LATER else EnsureResult.NEVER

/**
 * SteamGridDB art on disk: `filesDir/art/<hash>_<shape>.webp`, re-encoded at the [ArtShape] size, plus `index.json`
 * holding each app's state ([Mark]). [cached] checks an in-memory list of the art files (listed once, kept current by
 * every write and delete here), so a lookup costs no disk access. Every network step runs one at a time under [work];
 * the client spaces calls and stops for the session on a refused key or a rate limit. The key lives in
 * `noBackupFilesDir/sgdb.key`. Debug builds read a base-URL override from `filesDir/debug-sgdb-base`.
 */
class GameArtStore(private val context: Context, private val http: Http) : GameArt {
    private val artDir = File(context.filesDir, "art")
    private val indexFile = File(artDir, "index.json")
    private val keyFile = File(context.noBackupFilesDir, "sgdb.key")
    private val work = Mutex()

    private val _hasKey = MutableStateFlow(keyFile.exists())
    override val hasKey: StateFlow<Boolean> = _hasKey

    private val _changed = MutableSharedFlow<AppKey>(extraBufferCapacity = 8)
    override val changed: SharedFlow<AppKey> = _changed

    /** Built on first network use (under [work], on IO), so the override file is never read at start-up. */
    private val client by lazy { SteamGridDbClient(http, baseUrl()) }

    /** Loaded on first use under [work]; app key → state. */
    private var index: MutableMap<String, Mark>? = null

    /** Names of the files in [artDir]; replaced (never mutated) under [namesLock], read without it. */
    @Volatile private var names: Set<String>? = null
    private val namesLock = Any()

    /** App key → file-name hash. */
    private val hashes = ConcurrentHashMap<String, String>()

    /** Until when automatic fetches are skipped after a network failure (in memory only). */
    @Volatile private var offlineUntilMs = 0L

    override fun cached(key: AppKey, shape: ArtShape): File? {
        val name = fileName(key, shape)
        return if (name in names()) File(artDir, name) else null
    }

    override suspend fun ensure(entry: AppEntry, shape: ArtShape): EnsureResult {
        if (!_hasKey.value) return EnsureResult.NEVER
        if (System.currentTimeMillis() < offlineUntilMs) return EnsureResult.LATER
        return withContext(Dispatchers.IO) {
            if (cached(entry.key, shape) != null) return@withContext EnsureResult.SAVED
            // Automatic only: an explicit pick (choices / choose) still downloads on a metered network.
            if (context.onMeteredNetwork()) return@withContext EnsureResult.LATER
            work.withLock {
                if (cached(entry.key, shape) != null) return@withContext EnsureResult.SAVED
                val now = System.currentTimeMillis()
                ensureBlocked(index()[entry.key.value], client.stopped != null, now)?.let { return@withContext it }
                if (now < offlineUntilMs) return@withContext EnsureResult.LATER
                val key = readKey() ?: return@withContext EnsureResult.NEVER
                when (val r = client.find(key, entry.label, shape)) {
                    is ArtResult.Ok -> fetch(entry.key, shape, r.choices.first())
                    else -> {
                        if (r == ArtResult.NotFound) mark(entry.key.value, Mark(noMatchUntilMs = now + NO_MATCH_MS))
                        ensureOutcome(r, client.stopped != null).also { if (it == EnsureResult.LATER) backOff() }
                    }
                }
            }
        }
    }

    /**
     * Downloads [choice] once and stores it for [shape] and, for wide or hero, for the other of the two (same grids)
     * unless that one already has art. Runs under [work].
     */
    private suspend fun fetch(key: AppKey, shape: ArtShape, choice: ArtChoice): EnsureResult {
        val bytes = client.image(choice.url)
        if (bytes == null) {
            if (client.stopped != null) return EnsureResult.NEVER
            backOff()
            return EnsureResult.LATER
        }
        for (s in pairedShapes(shape)) if (s == shape || cached(key, s) == null) encode(bytes, key, s)
        if (cached(key, shape) == null) {
            // The best match does not decode (or is over budget): treat it as no match rather than retry it.
            mark(key.value, Mark(noMatchUntilMs = System.currentTimeMillis() + NO_MATCH_MS))
            return EnsureResult.NEVER
        }
        _changed.tryEmit(key)
        return EnsureResult.SAVED
    }

    private fun backOff() {
        offlineUntilMs = System.currentTimeMillis() + ART_RETRY_MS
    }

    override suspend fun choices(entry: AppEntry, shape: ArtShape): ArtResult = withContext(Dispatchers.IO) {
        work.withLock {
            val key = readKey() ?: return@withLock ArtResult.NoKey
            client.find(key, entry.label, shape)
        }
    }

    override suspend fun choose(key: AppKey, shape: ArtShape, choice: ArtChoice): Boolean = withContext(Dispatchers.IO) {
        work.withLock {
            val bytes = client.image(choice.url) ?: return@withLock false
            var ok = true
            for (s in pairedShapes(shape)) ok = ok && encode(bytes, key, s)
            if (!ok) return@withLock false
            // A choice lifts a reset or a "no match" mark.
            if (index().remove(key.value) != null) writeIndex()
            _changed.tryEmit(key)
            true
        }
    }

    override suspend fun reset(key: AppKey) {
        withContext(Dispatchers.IO) {
            work.withLock {
                deleteFiles(key)
                mark(key.value, Mark(reset = true))
                _changed.tryEmit(key)
            }
        }
    }

    override suspend fun forget(key: AppKey) {
        withContext(Dispatchers.IO) {
            work.withLock {
                if (deleteFiles(key)) _changed.tryEmit(key)
            }
        }
    }

    override suspend fun setKey(key: String?) {
        if (key != null && !sgdbKeyValid(key)) return
        withContext(Dispatchers.IO) {
            work.withLock {
                if (key == null) {
                    keyFile.delete()
                } else {
                    AtomicFiles.writeAtomic(keyFile, KeyVault.encrypt(key))
                }
                _hasKey.value = keyFile.exists()
                // A new key gets a fresh start, including games given up on with the old one.
                client.resume()
                offlineUntilMs = 0L
                if (index().values.removeAll { !it.reset }) writeIndex()
            }
        }
    }

    override suspend fun wipe() {
        withContext(Dispatchers.IO) {
            work.withLock {
                artDir.listFiles()?.forEach { it.delete() }
                index = mutableMapOf()
                synchronized(namesLock) { names = emptySet() }
            }
        }
    }

    /** Deletes [key]'s art files; whether any existed. */
    private fun deleteFiles(key: AppKey): Boolean {
        val gone = ArtShape.entries.map { fileName(key, it) }.filter { File(artDir, it).delete() }
        if (gone.isNotEmpty()) synchronized(namesLock) { names = names() - gone.toSet() }
        return gone.isNotEmpty()
    }

    private fun names(): Set<String> = names ?: synchronized(namesLock) {
        names ?: (artDir.list()?.toHashSet() ?: emptySet()).also { names = it }
    }

    private fun fileName(key: AppKey, shape: ArtShape): String = hash(key.value) + SUFFIX[shape.ordinal]

    private fun readKey(): String? {
        val raw = runCatching { keyFile.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val plain = if (KeyVault.isEncrypted(raw)) {
            KeyVault.decrypt(raw)
        } else {
            // Transparently migrate legacy plaintext key on disk to Keystore AES-GCM.
            raw.takeIf { sgdbKeyValid(it) }?.also { valid ->
                val encrypted = KeyVault.encrypt(valid)
                if (encrypted != valid) runCatching { AtomicFiles.writeAtomic(keyFile, encrypted) }
            }
        }
        return plain?.trim()?.takeIf { sgdbKeyValid(it) }
    }

    private fun baseUrl(): String {
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val override = if (debuggable) {
            runCatching { File(context.filesDir, DEBUG_BASE_FILE).readText().trim().trimEnd('/') }.getOrNull()
        } else {
            null
        }
        return override?.takeIf { it.isNotEmpty() } ?: SteamGridDbClient.DEFAULT_BASE_URL
    }

    /** Decodes [bytes] near [shape]'s size, centre-crops it to that size and writes it as WebP. */
    private fun encode(bytes: ByteArray, key: AppKey, shape: ArtShape): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= shape.w && bounds.outHeight / (sample * 2) >= shape.h) sample *= 2
        if (!decodeWithinBudget(bounds.outWidth, bounds.outHeight, sample, shape.w, shape.h)) return false
        val src = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            },
        ) ?: return false
        val out = Bitmap.createBitmap(shape.w, shape.h, Bitmap.Config.RGB_565)
        // Cover: scale until both sides reach the target, then centre.
        val s = max(shape.w / src.width.toFloat(), shape.h / src.height.toFloat())
        val cw = (shape.w / s).roundToInt().coerceIn(1, src.width)
        val ch = (shape.h / s).roundToInt().coerceIn(1, src.height)
        val left = (src.width - cw) / 2
        val top = (src.height - ch) / 2
        Canvas(out).drawBitmap(
            src, Rect(left, top, left + cw, top + ch), Rect(0, 0, shape.w, shape.h),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        src.recycle()
        val name = fileName(key, shape)
        val written = AtomicFiles.writeAtomic(File(artDir, name)) { tmp ->
            runCatching { tmp.outputStream().use { out.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, it) } }
                .getOrDefault(false)
        }
        out.recycle()
        if (!written) return false
        synchronized(namesLock) { names = names() + name }
        return true
    }

    private fun index(): MutableMap<String, Mark> = index ?: readIndex().also { index = it }

    private fun readIndex(): MutableMap<String, Mark> {
        val map = mutableMapOf<String, Mark>()
        val json = runCatching { JSONObject(indexFile.readText()) }.getOrNull() ?: return map
        for (k in json.keys()) {
            val o = json.optJSONObject(k) ?: continue
            map[k] = Mark(o.optLong("noMatchUntil", 0L), o.optBoolean("reset", false))
        }
        return map
    }

    private fun mark(key: String, m: Mark) {
        index()[key] = m
        writeIndex()
    }

    private fun writeIndex() {
        val json = JSONObject()
        for ((k, m) in index()) {
            json.put(k, JSONObject().apply {
                if (m.noMatchUntilMs > 0) put("noMatchUntil", m.noMatchUntilMs)
                if (m.reset) put("reset", true)
            })
        }
        runCatching { AtomicFiles.writeAtomic(indexFile, json.toString()) }
    }

    private fun hash(s: String): String = hashes.getOrPut(s) {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        CharArray(HASH_CHARS) { i -> HEX[(d[i / 2].toInt() shr (if (i % 2 == 0) 4 else 0)) and 0xF] }.concatToString()
    }

    private companion object {
        const val NO_MATCH_MS = 7L * 24 * 60 * 60 * 1000
        const val QUALITY = 88
        const val HASH_CHARS = 24
        const val HEX = "0123456789abcdef"
        const val DEBUG_BASE_FILE = "debug-sgdb-base"
        val SUFFIX = ArtShape.entries.map { "_${it.name.lowercase()}.webp" }

        /** Wide and hero tiles use the same grids: one image covers both. */
        fun pairedShapes(shape: ArtShape): List<ArtShape> =
            if (shape == ArtShape.SQUARE) listOf(ArtShape.SQUARE) else listOf(ArtShape.WIDE, ArtShape.HERO)
    }
}
