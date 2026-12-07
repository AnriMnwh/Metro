package app.metro.launcher.core

import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ContentArea { STORE, WHATS_ON }

enum class SourceKind(val area: ContentArea) {
    FDROID(ContentArea.STORE), IZZY(ContentArea.STORE), ITCH(ContentArea.STORE), EMU_UPDATES(ContentArea.STORE),
    RSS(ContentArea.WHATS_ON), YOUTUBE(ContentArea.WHATS_ON),
}

data class ContentSource(
    val id: String,
    val kind: SourceKind,
    val title: String,
    val url: String,
    val on: Boolean = true,
    val builtIn: Boolean = false,
)

enum class OpenWith { CUSTOM_TAB, VIDEO_APP, FDROID_APP, OBTAINIUM }

data class ContentItem(
    val id: String,
    val sourceId: String,
    val title: String,
    val subtitle: String,
    val imageUrl: String?,
    val link: String,
    val publishedMs: Long,
    val open: OpenWith,
    val packageName: String? = null,
)

data class SourceFeed(val sourceId: String, val fetchedMs: Long, val items: List<ContentItem>, val failed: Boolean = false)

const val CONTENT_STALE_MS = 3_600_000L

/** Stale when never fetched, fetched "in the future" (clock rolled back) or at least an hour ago. */
fun isStale(fetchedMs: Long, nowMs: Long): Boolean =
    fetchedMs <= 0 || nowMs < fetchedMs || nowMs - fetchedMs >= CONTENT_STALE_MS

const val MAX_SOURCES = 40
const val MAX_ITEMS_PER_SOURCE = 30
const val MAX_SOURCE_URL = 2048
const val MAX_SOURCE_TITLE = 80

/** https only, host present, url ≤ 2048, title non-blank and ≤ 80. */
fun validateSource(s: ContentSource): Boolean {
    if (s.title.isBlank() || s.title.length > MAX_SOURCE_TITLE) return false
    if (s.url.length > MAX_SOURCE_URL) return false
    val uri = try { URI(s.url) } catch (_: Exception) { return false }
    return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()
}

data class EmuRelease(val tag: String, val publishedMs: Long, val link: String)

private fun normaliseVersion(v: String): String = v.trim().removePrefix("v").removePrefix("V").trim().lowercase()

/** True iff the release is newer than the app's last update AND its tag differs from the installed version. */
fun emuUpdate(installedVersion: String?, lastUpdateMs: Long, r: EmuRelease): Boolean =
    r.publishedMs > lastUpdateMs &&
        (installedVersion == null || normaliseVersion(r.tag) != normaliseVersion(installedVersion))

interface ContentRepository {
    /** Starter pack on first run; filesDir/sources.json. */
    val sources: StateFlow<List<ContentSource>>
    /** [sources] once the first read has finished, so a form never shows (or saves over) a not-yet-loaded list. */
    suspend fun loadedSources(): List<ContentSource>
    /** Validated, capped; deletes the cache of removed ids. */
    suspend fun setSources(list: List<ContentSource>)
    /** Resolves a URL or YouTube @handle into a validated [ContentSource]. */
    suspend fun resolveSource(kind: SourceKind, title: String, input: String): Result<ContentSource> =
        Result.failure(UnsupportedOperationException())
    /** Empty until [open]; only sources with `on == true`. */
    fun feeds(area: ContentArea): StateFlow<List<SourceFeed>>
    /** Load the disk cache, then fetch on+stale sources; suspends until done; cancellation aborts sockets. */
    suspend fun open(area: ContentArea)
    /** The Refresh tile: ignores staleness. */
    suspend fun refresh(area: ContentArea)
    /** Drop in-memory feeds. */
    fun release()
    /** Delete cached feeds for that area. */
    suspend fun wipe(area: ContentArea)

    /** The permanent feature-off state: no sources, no feeds, nothing happens. */
    object Off : ContentRepository {
        override val sources: StateFlow<List<ContentSource>> = MutableStateFlow(emptyList())
        override suspend fun loadedSources(): List<ContentSource> = emptyList()
        private val none: StateFlow<List<SourceFeed>> = MutableStateFlow(emptyList())
        override suspend fun setSources(list: List<ContentSource>) {}
        override fun feeds(area: ContentArea): StateFlow<List<SourceFeed>> = none
        override suspend fun open(area: ContentArea) {}
        override suspend fun refresh(area: ContentArea) {}
        override fun release() {}
        override suspend fun wipe(area: ContentArea) {}
    }
}

/** cacheDir/img, 50 MB LRU by last access; memory ≤ 6 MB. */
interface RemoteImages {
    /** https only; decoded at the requested size. */
    suspend fun load(url: String, widthPx: Int, heightPx: Int): androidx.compose.ui.graphics.ImageBitmap?
    fun release()
    suspend fun wipe()

    object Off : RemoteImages {
        override suspend fun load(url: String, widthPx: Int, heightPx: Int): androidx.compose.ui.graphics.ImageBitmap? = null
        override fun release() {}
        override suspend fun wipe() {}
    }
}

interface LinkOpener {
    fun open(item: ContentItem): Boolean
    fun openUrl(url: String): Boolean

    object Off : LinkOpener {
        override fun open(item: ContentItem): Boolean = false
        override fun openUrl(url: String): Boolean = false
    }
}
