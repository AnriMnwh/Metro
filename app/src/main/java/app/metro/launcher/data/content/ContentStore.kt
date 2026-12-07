package app.metro.launcher.data.content

import app.metro.launcher.core.ContentArea
import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.MAX_ITEMS_PER_SOURCE
import app.metro.launcher.core.OpenWith
import app.metro.launcher.core.SourceFeed
import app.metro.launcher.data.AtomicFiles
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** HTTP validators for one URL. */
data class Validators(val etag: String?, val lastModified: String?)

/** A source's last good fetch plus the validators of the URLs it came from (one, or one per emulator). */
data class CachedFeed(val feed: SourceFeed, val validators: Map<String, Validators> = emptyMap())

/**
 * One JSON file per source in `cacheDir/content/`, named `<AREA>_<id>.json`, so an area can be wiped by prefix even
 * for sources that no longer exist. Written to a temp file and moved into place; a damaged file reads as absent.
 * Call from an IO thread.
 */
class ContentStore(private val dir: File) {

    fun read(area: ContentArea, sourceId: String): CachedFeed? {
        val text = AtomicFiles.readTextCapped(fileFor(area, sourceId), MAX_FEED_BYTES) ?: return null
        return decode(text)?.takeIf { it.feed.sourceId == sourceId }
    }

    fun write(area: ContentArea, cached: CachedFeed) {
        try {
            AtomicFiles.writeAtomic(fileFor(area, cached.feed.sourceId), encode(cached))
        } catch (_: IOException) {
            // A cache that cannot be written is refetched next time.
        }
    }

    fun delete(area: ContentArea, sourceId: String) {
        fileFor(area, sourceId).delete()
    }

    /** Every file of [area]: feeds, temp files and partial diffs. */
    fun deleteArea(area: ContentArea) {
        val prefix = area.name + "_"
        dir.listFiles()?.forEach { if (it.name.startsWith(prefix)) it.delete() }
    }

    /** Scratch file for a download belonging to [sourceId]; removed by [deleteArea] if left behind. */
    fun scratch(area: ContentArea, sourceId: String): File {
        dir.mkdirs()
        return File(dir, "${area.name}_${safe(sourceId)}.download")
    }

    private fun fileFor(area: ContentArea, sourceId: String) = File(dir, "${area.name}_${safe(sourceId)}.json")

    companion object {
        private const val VERSION = 1
        private const val MAX_FEED_BYTES = 2 * 1024 * 1024

        /** File-name-safe and collision-free: readable prefix plus the id's hash. */
        internal fun safe(id: String): String =
            id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40) + "-" + Integer.toHexString(id.hashCode())

        fun encode(c: CachedFeed): String {
            val items = JSONArray()
            for (it in c.feed.items) {
                items.put(
                    JSONObject()
                        .put("id", it.id)
                        .put("title", it.title)
                        .put("subtitle", it.subtitle)
                        .putOpt("image", it.imageUrl)
                        .put("link", it.link)
                        .put("published", it.publishedMs)
                        .put("open", it.open.name)
                        .putOpt("pkg", it.packageName),
                )
            }
            val validators = JSONObject()
            for ((url, v) in c.validators) {
                validators.put(url, JSONObject().putOpt("etag", v.etag).putOpt("lastModified", v.lastModified))
            }
            return JSONObject()
                .put("v", VERSION)
                .put("sourceId", c.feed.sourceId)
                .put("fetchedMs", c.feed.fetchedMs)
                .put("items", items)
                .put("validators", validators)
                .toString()
        }

        fun decode(text: String): CachedFeed? = try {
            val o = JSONObject(text)
            if (o.optInt("v") != VERSION) {
                null
            } else {
                val sourceId = o.getString("sourceId")
                val arr = o.optJSONArray("items") ?: JSONArray()
                val items = ArrayList<ContentItem>(minOf(arr.length(), MAX_ITEMS_PER_SOURCE))
                for (i in 0 until minOf(arr.length(), MAX_ITEMS_PER_SOURCE)) {
                    val j = arr.optJSONObject(i) ?: continue
                    val open = runCatching { OpenWith.valueOf(j.getString("open")) }.getOrNull() ?: continue
                    items += ContentItem(
                        id = j.getString("id"),
                        sourceId = sourceId,
                        title = j.getString("title"),
                        subtitle = j.optString("subtitle"),
                        imageUrl = j.optString("image").takeIf { it.isNotEmpty() },
                        link = j.getString("link"),
                        publishedMs = j.optLong("published"),
                        open = open,
                        packageName = j.optString("pkg").takeIf { it.isNotEmpty() },
                    )
                }
                val vo = o.optJSONObject("validators")
                val validators = HashMap<String, Validators>()
                if (vo != null) {
                    val keys = vo.keys()
                    while (keys.hasNext()) {
                        val url = keys.next()
                        val v = vo.optJSONObject(url) ?: continue
                        validators[url] = Validators(
                            v.optString("etag").takeIf { it.isNotEmpty() },
                            v.optString("lastModified").takeIf { it.isNotEmpty() },
                        )
                    }
                }
                CachedFeed(SourceFeed(sourceId, o.optLong("fetchedMs"), items), validators)
            }
        } catch (_: Exception) {
            null
        }
    }
}
