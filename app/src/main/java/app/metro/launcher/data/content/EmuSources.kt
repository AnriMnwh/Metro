package app.metro.launcher.data.content

import android.content.Context
import android.content.pm.PackageManager
import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.EmuRelease
import app.metro.launcher.core.OpenWith
import app.metro.launcher.core.SourceFeed
import app.metro.core.io.Http
import app.metro.core.io.HttpResult
import java.net.URLDecoder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

enum class EmuKind { GITHUB, EDEN, NONE }

/**
 * A row of `assets/content/emulators.json` (from the Obtainium Emulation Pack README). [repo] is `owner/name` for
 * GitHub rows; [url] is the release document for Eden and the (unchecked) download page for NONE rows. [obtainium]
 * is the source URL Obtainium tracks, for `obtainium://add/`.
 */
data class EmuEntry(
    val pkg: String,
    val name: String,
    val kind: EmuKind,
    val repo: String?,
    val url: String?,
    val obtainium: String?,
) {
    /** Where the newest release is read from; null for NONE (HTML-only sources are not checked). */
    val releaseUrl: String?
        get() = when (kind) {
            EmuKind.GITHUB -> repo?.let { "https://github.com/$it/releases.atom" }
            EmuKind.EDEN -> url
            EmuKind.NONE -> null
        }
}

fun parseEmuTable(json: String): List<EmuEntry> = try {
    val arr = JSONArray(json)
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val pkg = o.optString("pkg").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        EmuEntry(
            pkg = pkg,
            name = o.optString("name").ifEmpty { pkg },
            kind = when (o.optString("kind")) {
                "github" -> EmuKind.GITHUB
                "eden" -> EmuKind.EDEN
                else -> EmuKind.NONE
            },
            repo = o.optString("repo").takeIf { it.isNotEmpty() },
            url = o.optString("url").takeIf { it.isNotEmpty() },
            obtainium = o.optString("obtainium").takeIf { it.isNotEmpty() },
        )
    }
} catch (_: Exception) {
    emptyList()
}

const val EMU_TABLE_ASSET = "content/emulators.json"

fun loadEmuTable(context: Context): List<EmuEntry> =
    try {
        context.assets.open(EMU_TABLE_ASSET).use { parseEmuTable(it.readBytes().decodeToString()) }
    } catch (_: Exception) {
        emptyList()
    }

/**
 * Newest entry of a GitHub `releases.atom` (already parsed); the tag is the last segment of `/releases/tag/<tag>`.
 * The feed mixes channels (a stable app's repo also carries `nightly-release`), so the newest release on the
 * [installedVersion]'s channel wins; with none on that channel (or no version), the newest overall.
 */
fun releaseFromAtom(items: List<ContentItem>, installedVersion: String? = null): EmuRelease? {
    val releases = items.map { EmuRelease(atomTag(it) ?: it.title, it.publishedMs, it.link) }
    val rolling = installedVersion?.let(::isRollingChannel)
    return releases.filter { rolling == null || isRollingChannel(it.tag) == rolling }.maxByOrNull { it.publishedMs }
        ?: releases.maxByOrNull { it.publishedMs }
}

private val ROLLING = Regex("nightly|continuous|canary|preview|alpha|beta|dev|(^|[^a-z])rc", RegexOption.IGNORE_CASE)

/** Nightly/continuous/pre-release-like tag or version, as opposed to a plain numbered release. */
internal fun isRollingChannel(tagOrVersion: String): Boolean = ROLLING.containsMatchIn(tagOrVersion)

private fun atomTag(item: ContentItem): String? {
    val marker = "/releases/tag/"
    val at = item.link.indexOf(marker)
    if (at < 0) return null
    return runCatching { URLDecoder.decode(item.link.substring(at + marker.length).substringBefore('?'), "UTF-8") }
        .getOrNull()
        ?.takeIf { it.isNotEmpty() }
}

/** Eden's `latest/release.json`: `{tag_name, published_at, html_url}`. */
fun parseEdenRelease(json: String): EmuRelease? = try {
    val o = JSONObject(json)
    val tag = o.getString("tag_name")
    val link = webLink(o.getString("html_url")) ?: throw IllegalArgumentException()
    EmuRelease(tag, parseDate(o.optString("published_at").ifEmpty { o.optString("created_at") }), link)
} catch (_: Exception) {
    null
}

/** The Store's emulator row. Unfiltered: the Store compares it with the installed version through `emuUpdate`. */
fun emuItem(entry: EmuEntry, release: EmuRelease, source: ContentSource): ContentItem = ContentItem(
    id = entry.pkg,
    sourceId = source.id,
    title = entry.name,
    subtitle = release.tag,
    imageUrl = null,
    link = release.link,
    publishedMs = release.publishedMs,
    open = OpenWith.OBTAINIUM,
    packageName = entry.pkg,
)

/**
 * Emulator updates: one item per installed emulator of the table with a checkable source, its newest release only.
 * Each release URL is fetched conditionally; a 304 or a failure keeps that emulator's cached item.
 */
class EmuSources(
    private val context: Context,
    private val http: Http,
    private val newParser: () -> XmlPullParser,
) {
    /** Null only when every request failed and nothing was cached. */
    suspend fun fetch(source: ContentSource, previous: CachedFeed?, nowMs: Long): CachedFeed? {
        val installed = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            loadEmuTable(context).filter { it.releaseUrl != null }.mapNotNull { e ->
                try {
                    e to pm.getPackageInfo(e.pkg, 0).versionName
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
            }.distinctBy { it.first.pkg }
        }
        val cachedItems = previous?.feed?.items.orEmpty().associateBy { it.packageName }
        val results = coroutineScope {
            installed.map { (e, version) -> async { fetchOne(e, version, source, cachedItems[e.pkg], previous) } }.awaitAll()
        }
        val anyOk = results.any { it.ok }
        if (!anyOk && installed.isNotEmpty() && results.none { it.item != null }) return null
        val items = results.mapNotNull { it.item }.sortedByDescending { it.publishedMs }
        val validators = HashMap<String, Validators>()
        for (r in results) if (r.item != null && r.validators != null) validators[r.url] = r.validators
        return CachedFeed(SourceFeed(source.id, nowMs, items, failed = !anyOk && installed.isNotEmpty()), validators)
    }

    private class One(val url: String, val item: ContentItem?, val validators: Validators?, val ok: Boolean)

    private suspend fun fetchOne(
        e: EmuEntry,
        installedVersion: String?,
        source: ContentSource,
        cached: ContentItem?,
        previous: CachedFeed?,
    ): One {
        val url = e.releaseUrl!!
        // Validators only with an item to fall back on; otherwise a 304 would leave the emulator with nothing.
        val v = if (cached != null) previous?.validators?.get(url) else null
        return when (val r = http.get(url, Http.FEED_CAP, v?.etag, v?.lastModified)) {
            is HttpResult.Ok -> {
                val release = withContext(Dispatchers.Default) {
                    when (e.kind) {
                        EmuKind.EDEN -> parseEdenRelease(r.body.decodeToString())
                        else -> parseFeedBytes(r.body, source, newParser)?.let { releaseFromAtom(it, installedVersion) }
                    }
                }
                if (release == null) {
                    One(url, cached, v, false)
                } else {
                    One(url, emuItem(e, release, source), Validators(r.etag, r.lastModified), true)
                }
            }
            HttpResult.NotModified -> One(url, cached, v, true)
            else -> One(url, cached, v, false)
        }
    }
}
