package app.metro.launcher.data.art

import app.metro.launcher.core.ArtChoice
import app.metro.launcher.core.ArtResult
import app.metro.launcher.core.ArtShape
import app.metro.launcher.core.bestMatch
import app.metro.core.io.Http
import app.metro.core.io.HttpResult
import java.net.URLEncoder
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException
import org.json.JSONObject

/**
 * SteamGridDB API v2 at [baseUrl] (`https://www.steamgriddb.com/api/v2`, or a debug override). Calls are serial and at
 * least [MIN_GAP_MS] apart. A refused key (401/403) or a rate limit (429) stops every further call for the session, so
 * a bad key is reported once instead of being retried for every game; [resume] (a new key) lifts the stop.
 */
class SteamGridDbClient(private val http: Http, private val baseUrl: String) {
    private val lock = Mutex()
    private var lastCallNs = 0L

    @Volatile
    var stopped: StopReason? = null
        private set

    enum class StopReason { BAD_KEY, RATE_LIMITED }

    fun resume() {
        stopped = null
    }

    /** The exact-title match for [label] and its grids for [shape]. */
    suspend fun find(key: String, label: String, shape: ArtShape): ArtResult {
        val search = call(key, "$baseUrl/search/autocomplete/${segment(label)}")
        val json = when (search) {
            is Reply.Json -> search.body
            is Reply.Fail -> return search.result
        }
        val results = json.optJSONArray("data") ?: return ArtResult.NotFound
        val named = ArrayList<Pair<Long, String>>(results.length())
        for (i in 0 until results.length()) {
            val o = results.optJSONObject(i) ?: continue
            val id = o.optLong("id", -1L)
            if (id > 0) named += id to o.optString("name")
        }
        val gameId = bestMatch(label, named) ?: return ArtResult.NotFound
        return grids(key, gameId, shape)
    }

    /** Static grids of [gameId] at [shape]'s dimensions, best score first as the API orders them. */
    suspend fun grids(key: String, gameId: Long, shape: ArtShape): ArtResult {
        val url = "$baseUrl/grids/game/$gameId?dimensions=${query(shape.dimensions)}&types=static" +
            "&mimes=${query(MIMES)}&nsfw=false&humor=false&limit=$MAX_CHOICES"
        val json = when (val r = call(key, url)) {
            is Reply.Json -> r.body
            is Reply.Fail -> return r.result
        }
        val data = json.optJSONArray("data") ?: return ArtResult.NotFound
        val choices = ArrayList<ArtChoice>(minOf(data.length(), MAX_CHOICES))
        for (i in 0 until data.length()) {
            if (choices.size == MAX_CHOICES) break
            val o = data.optJSONObject(i) ?: continue
            val id = o.optLong("id", -1L)
            val full = o.optString("url")
            val thumb = o.optString("thumb").ifEmpty { full }
            if (id > 0 && full.isNotEmpty()) choices += ArtChoice(id, thumb, full)
        }
        return if (choices.isEmpty()) ArtResult.NotFound else ArtResult.Ok(choices)
    }

    /** An image from the CDN (no key sent), at most 4 MB; null on any failure. */
    suspend fun image(url: String): ByteArray? = lock.withLock {
        if (stopped != null) return null
        pace()
        (http.get(url, maxBytes = Http.IMAGE_CAP) as? HttpResult.Ok)?.body
    }

    private sealed interface Reply {
        class Json(val body: JSONObject) : Reply
        class Fail(val result: ArtResult) : Reply
    }

    private suspend fun call(key: String, url: String): Reply = lock.withLock {
        when (stopped) {
            StopReason.BAD_KEY -> return Reply.Fail(ArtResult.BadKey)
            StopReason.RATE_LIMITED -> return Reply.Fail(ArtResult.Offline)
            null -> Unit
        }
        pace()
        when (val r = http.get(url, maxBytes = Http.FEED_CAP, headers = mapOf("Authorization" to "Bearer $key"), followRedirects = false)) {
            is HttpResult.Ok -> {
                val json = try {
                    JSONObject(String(r.body, Charsets.UTF_8))
                } catch (_: JSONException) {
                    return Reply.Fail(ArtResult.Offline)
                }
                if (json.optBoolean("success", false)) Reply.Json(json) else Reply.Fail(ArtResult.NotFound)
            }
            is HttpResult.Status -> when (r.code) {
                401, 403 -> {
                    stopped = StopReason.BAD_KEY
                    Reply.Fail(ArtResult.BadKey)
                }
                429 -> {
                    stopped = StopReason.RATE_LIMITED
                    Reply.Fail(ArtResult.Offline)
                }
                404 -> Reply.Fail(ArtResult.NotFound)
                else -> Reply.Fail(ArtResult.Offline)
            }
            HttpResult.NotModified, HttpResult.TooLarge, HttpResult.Failed -> Reply.Fail(ArtResult.Offline)
        }
    }

    /** Waits until [MIN_GAP_MS] has passed since the previous call. Runs under [lock]. */
    private suspend fun pace() {
        val now = System.nanoTime()
        if (lastCallNs != 0L) {
            val waitMs = MIN_GAP_MS - (now - lastCallNs) / 1_000_000
            if (waitMs > 0) delay(waitMs)
        }
        lastCallNs = System.nanoTime()
    }

    private fun query(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun segment(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    companion object {
        const val DEFAULT_BASE_URL = "https://www.steamgriddb.com/api/v2"
        const val MIN_GAP_MS = 250L
        const val MAX_CHOICES = 12
        private const val MIMES = "image/png,image/jpeg,image/webp"
    }
}
