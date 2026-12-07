package app.metro.launcher.data.content

import android.content.Context
import android.content.pm.PackageManager
import app.metro.launcher.core.ContentArea
import app.metro.launcher.core.ContentRepository
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.MAX_ITEMS_PER_SOURCE
import app.metro.launcher.core.MAX_SOURCES
import app.metro.launcher.core.SourceFeed
import app.metro.launcher.core.SourceKind
import app.metro.launcher.core.isStale
import app.metro.launcher.core.validateSource
import app.metro.launcher.data.AtomicFiles
import app.metro.core.io.Http
import app.metro.core.io.HttpResult
import app.metro.launcher.data.net.onMeteredNetwork
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

/**
 * Sources live in `filesDir/sources.json` (the starter pack until the first save); feeds are cached per source by
 * [ContentStore] in `cacheDir/content/`. Nothing runs until a pane calls [open]: construction only reads the sources
 * file on an IO thread. Fetches go through [http] (≤ 3 at once); cancelling [open] cancels them and their sockets.
 */
class AndroidContentRepository(
    private val context: Context,
    private val http: Http,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newParser: () -> XmlPullParser = ::newFeedParser,
    private val metered: () -> Boolean = context::onMeteredNetwork,
) : ContentRepository {
    private val sourcesFile = File(context.filesDir, "sources.json")
    private val store = ContentStore(File(context.cacheDir, "content"))
    private val emu = EmuSources(context, http, newParser)

    private val _sources = MutableStateFlow<List<ContentSource>>(emptyList())
    override val sources: StateFlow<List<ContentSource>> = _sources

    private val areaFeeds = ContentArea.entries.associateWith { MutableStateFlow<List<SourceFeed>>(emptyList()) }
    private val areaLocks = ContentArea.entries.associateWith { Mutex() }
    private val sourcesLock = Mutex()

    /** In-memory feeds by source id; guarded by `synchronized(memory)`. */
    private val memory = HashMap<String, CachedFeed>()

    /** Fetch attempts by source id, for the failure backoff; guarded by `synchronized(memory)`. */
    private val attempts = HashMap<String, FetchAttempt>()

    private val loaded = scope.launch(Dispatchers.IO) { _sources.value = readSources() }

    override suspend fun loadedSources(): List<ContentSource> {
        loaded.join()
        return _sources.value
    }

    override fun feeds(area: ContentArea): StateFlow<List<SourceFeed>> = areaFeeds.getValue(area)

    override suspend fun resolveSource(kind: SourceKind, title: String, input: String): Result<ContentSource> =
        SourceResolver.resolve(http, kind, title, input) { "u-" + UUID.randomUUID() }

    override suspend fun setSources(list: List<ContentSource>) {
        loaded.join()
        sourcesLock.withLock {
            val next = list.filter(::validateSource).distinctBy { it.id }.take(MAX_SOURCES)
            val old = _sources.value
            val keep = next.associateBy { it.id }
            val gone = old.filter { o -> keep[o.id].let { it == null || it.kind != o.kind || it.url != o.url } }
            withContext(Dispatchers.IO) {
                writeSources(next)
                for (s in gone) store.delete(s.kind.area, s.id)
            }
            synchronized(memory) {
                for (s in gone) {
                    memory.remove(s.id)
                    attempts.remove(s.id)
                }
            }
            _sources.value = next
            for (area in ContentArea.entries) publish(area)
        }
    }

    override suspend fun open(area: ContentArea) = load(area, force = false)

    override suspend fun refresh(area: ContentArea) = load(area, force = true)

    override fun release() {
        // The backoff outlives the feeds: dropping it here would let a failing source be refetched on the next open.
        synchronized(memory) { memory.clear() }
        for (flow in areaFeeds.values) flow.value = emptyList()
    }

    override suspend fun wipe(area: ContentArea) {
        loaded.join()
        areaLocks.getValue(area).withLock {
            synchronized(memory) { memory.keys.removeAll(idsIn(area)) }
            withContext(Dispatchers.IO) { store.deleteArea(area) }
            publish(area)
        }
    }

    private fun idsIn(area: ContentArea): Set<String> =
        _sources.value.filter { it.kind.area == area }.mapTo(HashSet()) { it.id }

    private suspend fun load(area: ContentArea, force: Boolean) {
        loaded.join()
        areaLocks.getValue(area).withLock {
            val list = _sources.value.filter { it.on && it.kind.area == area }
            val missing = synchronized(memory) { list.filter { it.id !in memory } }
            if (missing.isNotEmpty()) {
                val read = withContext(Dispatchers.IO) { missing.mapNotNull { s -> store.read(area, s.id) } }
                synchronized(memory) { for (c in read) memory.putIfAbsent(c.feed.sourceId, c) }
            }
            publish(area)
            // Automatic loads never spend a metered connection; the Refresh tile (force) does.
            if (!force && withContext(Dispatchers.IO) { metered() }) return@withLock
            val now = clock()
            val due = synchronized(memory) {
                list.filter { dueForFetch(force, memory[it.id]?.feed?.fetchedMs ?: 0L, attempts[it.id], now) }
            }
            coroutineScope {
                for (s in due) {
                    launch {
                        val previous = synchronized(memory) { memory[s.id] }
                        // Requests, parsing, JSON, asset and package reads all stay off the caller's (main) thread.
                        val fresh = withContext(Dispatchers.Default) { fetch(s, previous) }
                        synchronized(memory) {
                            attempts[s.id] = FetchAttempt(now, if (fresh != null) 0 else (attempts[s.id]?.failures ?: 0) + 1)
                        }
                        val next = if (fresh != null) {
                            withContext(Dispatchers.IO) { store.write(area, fresh) }
                            fresh
                        } else {
                            // Failed: keep what we had, still stale, so a later open retries once the backoff allows.
                            val old = previous?.feed
                            CachedFeed(
                                SourceFeed(s.id, old?.fetchedMs ?: 0L, old?.items.orEmpty(), failed = true),
                                previous?.validators.orEmpty(),
                            )
                        }
                        synchronized(memory) { memory[s.id] = next }
                        publish(area)
                    }
                }
            }
        }
    }

    private fun publish(area: ContentArea) {
        val list = _sources.value.filter { it.on && it.kind.area == area }
        areaFeeds.getValue(area).value = synchronized(memory) { list.mapNotNull { memory[it.id]?.feed } }
    }

    /** A fresh cache entry, or null when the fetch failed. */
    private suspend fun fetch(s: ContentSource, previous: CachedFeed?): CachedFeed? = when (s.kind) {
        SourceKind.RSS, SourceKind.YOUTUBE, SourceKind.ITCH -> fetchFeed(s, previous)
        SourceKind.FDROID, SourceKind.IZZY -> fetchRepo(s, previous)
        SourceKind.EMU_UPDATES -> emu.fetch(s, previous, clock())
    }

    private suspend fun fetchFeed(s: ContentSource, previous: CachedFeed?): CachedFeed? {
        val v = previous?.validators?.get(s.url)?.takeIf { previous.feed.fetchedMs > 0 }
        return when (val r = http.get(s.url, Http.FEED_CAP, v?.etag, v?.lastModified)) {
            is HttpResult.Ok -> {
                val items = parseFeedBytes(r.body, s, newParser) ?: return null
                CachedFeed(SourceFeed(s.id, clock(), items), mapOf(s.url to Validators(r.etag, r.lastModified)))
            }
            HttpResult.NotModified -> previous?.let { it.copy(feed = it.feed.copy(fetchedMs = clock(), failed = false)) }
            else -> null
        }
    }

    /**
     * F-Droid-style repo: conditional GET of `entry.json` (unchanged costs nothing), then the smallest diff within the
     * kind's cap, checked against its size and sha256 before it is stream-parsed from disk. New packages merge into
     * the cached ones.
     */
    private suspend fun fetchRepo(s: ContentSource, previous: CachedFeed?): CachedFeed? {
        val base = s.url.trimEnd('/')
        val entryUrl = "$base/entry.json"
        val v = previous?.validators?.get(entryUrl)?.takeIf { previous.feed.fetchedMs > 0 }
        val entry = when (val r = http.get(entryUrl, ENTRY_CAP, v?.etag, v?.lastModified)) {
            is HttpResult.Ok -> r
            HttpResult.NotModified -> return previous?.let { it.copy(feed = it.feed.copy(fetchedMs = clock(), failed = false)) }
            else -> return null
        }
        val validators = mapOf(entryUrl to Validators(entry.etag, entry.lastModified))
        val cap = if (s.kind == SourceKind.IZZY) IZZY_DIFF_CAP else FDROID_DIFF_CAP
        val diff = pickDiff(entry.body.decodeToString(), cap)
            // Nothing small enough to read: keep the cache and wait for the index to move on.
            ?: return CachedFeed(SourceFeed(s.id, clock(), previous?.feed?.items.orEmpty()), validators)
        val tmp = withContext(Dispatchers.IO) { store.scratch(s.kind.area, s.id) }
        try {
            if (!isSafeRepoRelPath(diff.path)) return null
            val got = http.download(base + "/" + diff.path.trimStart('/'), tmp, diff.size)
            if (got !is HttpResult.Ok) return null
            val apps = withContext(Dispatchers.IO) {
                if (tmp.length() != diff.size || sha256(tmp) != diff.sha256) return@withContext null
                val cached = previous?.feed?.items.orEmpty().associateBy({ it.packageName }, { it.title })
                val locales = locales()
                try {
                    tmp.bufferedReader().use { reader ->
                        parseFdroidDiff(reader, diff.sinceMs, MAX_ITEMS_PER_SOURCE, locales) { pkg ->
                            cached[pkg] ?: installedLabel(pkg)
                        }
                    }
                } catch (_: IOException) {
                    null
                }
            } ?: return null
            val fresh = apps.map { fdroidItem(it, s) }
            val freshIds = fresh.mapTo(HashSet()) { it.id }
            val merged = (fresh + previous?.feed?.items.orEmpty().filter { it.id !in freshIds })
                .sortedByDescending { it.publishedMs }
                .take(MAX_ITEMS_PER_SOURCE)
            return CachedFeed(SourceFeed(s.id, clock(), merged), validators)
        } finally {
            withContext(Dispatchers.IO) { tmp.delete() }
        }
    }

    private fun installedLabel(pkg: String): String? = try {
        val pm = context.packageManager
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString().takeIf { it.isNotBlank() && it != pkg }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun locales(): List<String> {
        val list = context.resources.configuration.locales
        return (0 until list.size()).map { list[it].toLanguageTag() } + Locale.US.toLanguageTag()
    }

    private fun readSources(): List<ContentSource> {
        val saved = sourcesFile.isFile
        val text = try {
            if (saved) sourcesFile.readText() else context.assets.open(STARTER_ASSET).use { it.readBytes().decodeToString() }
        } catch (_: IOException) {
            return emptyList()
        }
        return decodeSources(text, builtIn = !saved)
    }

    private fun writeSources(list: List<ContentSource>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(
                JSONObject().put("id", s.id).put("kind", s.kind.name).put("title", s.title).put("url", s.url)
                    .put("on", s.on).put("builtIn", s.builtIn),
            )
        }
        AtomicFiles.writeAtomic(sourcesFile, arr.toString())
    }

    private companion object {
        const val STARTER_ASSET = "content/starter.json"
        const val ENTRY_CAP = 256 * 1024
        const val IZZY_DIFF_CAP = 1L shl 20
        const val FDROID_DIFF_CAP = 4L shl 20

        fun decodeSources(text: String, builtIn: Boolean): List<ContentSource> = try {
            val arr = JSONArray(text)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val kind = runCatching { SourceKind.valueOf(o.getString("kind")) }.getOrNull() ?: return@mapNotNull null
                ContentSource(
                    id = o.optString("id").ifEmpty { return@mapNotNull null },
                    kind = kind,
                    title = o.optString("title"),
                    url = o.optString("url"),
                    on = o.optBoolean("on", true),
                    builtIn = builtIn || o.optBoolean("builtIn", false),
                )
            }.filter(::validateSource).distinctBy { it.id }.take(MAX_SOURCES)
        } catch (_: Exception) {
            emptyList()
        }

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16384)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** The last fetch of a source and how many fetches in a row have failed. */
internal data class FetchAttempt(val atMs: Long, val failures: Int)

internal const val BACKOFF_BASE_MS = 5 * 60_000L
internal const val BACKOFF_MAX_MS = 60 * 60_000L

/**
 * Whether a source is fetched now: always on Refresh ([force]); otherwise when stale and, after failures, no sooner
 * than 5 min after the last attempt, doubling per consecutive failure up to 1 h.
 */
internal fun dueForFetch(force: Boolean, fetchedMs: Long, attempt: FetchAttempt?, nowMs: Long): Boolean {
    if (force) return true
    if (!isStale(fetchedMs, nowMs)) return false
    if (attempt == null || attempt.failures == 0) return true
    val wait = (BACKOFF_BASE_MS shl (attempt.failures - 1).coerceAtMost(10)).coerceAtMost(BACKOFF_MAX_MS)
    return nowMs - attempt.atMs >= wait
}
