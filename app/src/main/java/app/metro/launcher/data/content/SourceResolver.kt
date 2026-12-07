package app.metro.launcher.data.content

import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.MAX_SOURCE_TITLE
import app.metro.launcher.core.SourceKind
import app.metro.launcher.core.validateSource
import app.metro.core.io.Http
import app.metro.core.io.HttpResult
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Resolves user-entered feed URLs and YouTube `@handle` / channel links into validated [ContentSource]s.
 */
internal object SourceResolver {
    private const val YT_FEED_PREFIX = "https://www.youtube.com/feeds/videos.xml?channel_id="
    private const val YT_PAGE_CAP = 256 * 1024
    private val CHANNEL_ID = Regex("""^UC[A-Za-z0-9_-]{20,}$""")
    private val YT_HANDLE = Regex("""^@[A-Za-z0-9._-]{3,30}$""")
    private val CHANNEL_URL = Regex("""^https://(?:www\.|m\.)?youtube\.com/channel/(UC[A-Za-z0-9_-]{20,})(?:[/?#].*)?$""")
    private val YT_RSS_IN_HTML = Regex("""feeds/videos\.xml\?channel_id=(UC[A-Za-z0-9_-]{20,})""")
    private val YT_EXT_ID_IN_HTML = Regex(""""externalId"\s*:\s*"(UC[A-Za-z0-9_-]{20,})"""")
    private val YT_CHAN_ID_IN_HTML = Regex(""""channelId"\s*:\s*"(UC[A-Za-z0-9_-]{20,})"""")
    private val HTML_TITLE = Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)

    fun normalizeDirectSource(kind: SourceKind, rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        if (kind == SourceKind.YOUTUBE) {
            if (trimmed.startsWith(YT_FEED_PREFIX)) {
                val id = trimmed.removePrefix(YT_FEED_PREFIX).substringBefore('&')
                return if (CHANNEL_ID.matches(id)) "$YT_FEED_PREFIX$id" else null
            }
            if (CHANNEL_ID.matches(trimmed)) return "$YT_FEED_PREFIX$trimmed"
            val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
            CHANNEL_URL.matchEntire(candidate)?.let { return "$YT_FEED_PREFIX${it.groupValues[1]}" }
            return null
        }
        return parseHttpsUri(trimmed)?.second
    }

    fun youtubePageUrl(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        if (YT_HANDLE.matches(trimmed)) return "https://www.youtube.com/$trimmed"
        if (trimmed.startsWith("@")) return null
        val (uri, _) = parseHttpsUri(trimmed) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "youtube.com" && host != "www.youtube.com" && host != "m.youtube.com") return null
        val path = uri.rawPath?.takeIf { it.length > 1 } ?: return null
        return "https://www.youtube.com$path"
    }

    fun extractYoutubeChannel(html: String): Pair<String, String?>? {
        val id = YT_RSS_IN_HTML.find(html)?.groupValues?.get(1)
            ?: YT_EXT_ID_IN_HTML.find(html)?.groupValues?.get(1)
            ?: YT_CHAN_ID_IN_HTML.find(html)?.groupValues?.get(1)
            ?: return null
        val rawTitle = HTML_TITLE.find(html)?.groupValues?.get(1)
            ?.let(::decodeEntities)
            ?.removeSuffix(" - YouTube")
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("YouTube", ignoreCase = true) }
        return id to rawTitle
    }

    suspend fun resolve(
        http: Http,
        kind: SourceKind,
        title: String,
        input: String,
        newId: () -> String,
    ): Result<ContentSource> {
        var resolvedUrl = normalizeDirectSource(kind, input)
        var extractedTitle: String? = null
        if (resolvedUrl == null && kind == SourceKind.YOUTUBE) {
            val pageUrl = youtubePageUrl(input)
                ?: return Result.failure(IllegalArgumentException("Enter a YouTube @handle, channel URL, or UC… ID."))
            val result = withContext(Dispatchers.IO) { http.getPrefix(pageUrl, YT_PAGE_CAP) }
            val body = when (result) {
                is HttpResult.Ok -> result.body.decodeToString()
                is HttpResult.Status -> return Result.failure(IllegalStateException("YouTube returned HTTP ${result.code} for that address."))
                else -> return Result.failure(IllegalStateException("Couldn't reach YouTube to look up that channel."))
            }
            val (channelId, pageTitle) = extractYoutubeChannel(body)
                ?: return Result.failure(IllegalArgumentException("Couldn't find a YouTube channel at that address."))
            resolvedUrl = "$YT_FEED_PREFIX$channelId"
            extractedTitle = pageTitle
        }
        val finalUrl = resolvedUrl
            ?: return Result.failure(IllegalArgumentException("Enter a valid https:// address."))
        val finalTitle = title.trim().ifEmpty {
            (extractedTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: runCatching { URI(finalUrl).host?.removePrefix("www.") }.getOrNull()
                ?: kind.name).take(MAX_SOURCE_TITLE)
        }
        val source = ContentSource(
            id = newId(),
            kind = kind,
            title = finalTitle,
            url = finalUrl,
            on = true,
            builtIn = false,
        )
        return if (validateSource(source)) Result.success(source)
        else Result.failure(IllegalArgumentException("Invalid title or https:// address."))
    }

    private fun parseHttpsUri(trimmed: String): Pair<URI, String>? {
        val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
        val uri = try { URI(candidate) } catch (_: Exception) { return null }
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty()) return null
        return uri to candidate
    }
}
