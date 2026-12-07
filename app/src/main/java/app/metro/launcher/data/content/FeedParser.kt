package app.metro.launcher.data.content

import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.MAX_ITEMS_PER_SOURCE
import app.metro.launcher.core.OpenWith
import app.metro.launcher.core.SourceKind
import java.io.ByteArrayInputStream
import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * [parseFeed] over [body] with a fresh parser from [newParser], or null when the XML is malformed, carries a
 * DOCTYPE or a non-predefined entity reference, or an element's text exceeds [MAX_ELEMENT_TEXT]. The guard is
 * step()'s token-level rejection (DOCDECL and ENTITY_REF are refused before anything is expanded), so it holds
 * whatever parser [newParser] returns; production passes [newFeedParser]. Every feed the content code parses goes
 * through here.
 */
fun parseFeedBytes(
    body: ByteArray,
    source: ContentSource,
    newParser: () -> XmlPullParser,
    maxItems: Int = MAX_ITEMS_PER_SOURCE,
): List<ContentItem>? = try {
    val p = newParser()
    p.setInput(ByteArrayInputStream(body), null)
    parseFeed(p, source, maxItems)
} catch (_: Exception) {
    null
}

private val feedParsers: XmlPullParserFactory by lazy {
    XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
}

/** A namespace-aware pull parser with DOCTYPE processing off (the factory default; never enabled here). */
fun newFeedParser(): XmlPullParser = feedParsers.newPullParser()

/** Thrown when a feed is refused: DOCTYPE, custom entity, or over-long text. */
private class FeedRejected : RuntimeException(null, null, false, false)

internal const val MAX_ELEMENT_TEXT = 64 * 1024

private val PREDEFINED = setOf("amp", "lt", "gt", "quot", "apos")

/**
 * [XmlPullParser.next] over tokens, so a DOCTYPE (where entities, billion laughs included, would be declared) and
 * entity references are seen instead of silently processed: both abort the parse, except the five predefined
 * entities and character references, which come back as TEXT.
 */
private fun XmlPullParser.step(): Int {
    while (true) {
        when (val t = nextToken()) {
            XmlPullParser.DOCDECL -> throw FeedRejected()
            XmlPullParser.ENTITY_REF -> {
                val n = name
                if (n == null || !(n in PREDEFINED || n.startsWith("#")) || text == null) throw FeedRejected()
                return XmlPullParser.TEXT
            }
            XmlPullParser.COMMENT, XmlPullParser.PROCESSING_INSTRUCTION, XmlPullParser.IGNORABLE_WHITESPACE -> {}
            else -> return t
        }
    }
}

private fun StringBuilder.appendBounded(s: String?) {
    if (s == null) return
    if (length + s.length > MAX_ELEMENT_TEXT) throw FeedRejected()
    append(s)
}

/**
 * Parses RSS 2.0, Atom and YouTube channel feeds from [parser] (input already set; namespace processing on or off).
 * Items without a title or an http(s) link are dropped. Images come from `media:thumbnail`, itch.io's `imageurl`,
 * an image `media:content` or `enclosure`, else the first `<img>` in the description or content; only https images
 * are kept (http is upgraded). Dates are RFC 822 or ISO 8601; undated items get 0 and sort last. Newest first, at
 * most [maxItems]. The step() guard throws on a DOCTYPE, a custom entity or over-long text; [parseFeedBytes] turns
 * that into null and is the entry point to use.
 */
fun parseFeed(parser: XmlPullParser, source: ContentSource, maxItems: Int = MAX_ITEMS_PER_SOURCE): List<ContentItem> {
    val out = ArrayList<ContentItem>()
    var feedAuthor: String? = null
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        if (event == XmlPullParser.START_TAG) {
            when (local(parser)) {
                "item", "entry" -> parseEntry(parser, source, feedAuthor)?.let(out::add)
                "author" -> if (feedAuthor == null) feedAuthor = readAuthor(parser)
            }
        }
        event = parser.step()
    }
    return out.distinctBy { it.id }.sortedByDescending { it.publishedMs }.take(maxItems)
}

private const val MRSS = "http://search.yahoo.com/mrss/"

private fun local(p: XmlPullParser): String = p.name.substringAfterLast(':')

private fun isMedia(p: XmlPullParser): Boolean = p.namespace == MRSS || p.name.startsWith("media:")

private fun attr(p: XmlPullParser, name: String): String? {
    for (i in 0 until p.attributeCount) {
        if (p.getAttributeName(i).substringAfterLast(':') == name) return p.getAttributeValue(i)
    }
    return null
}

private fun isImageType(type: String?, medium: String?): Boolean =
    medium == "image" || (type != null && type.startsWith("image/"))

/** Text of the current element including nested elements' text; leaves the parser on its END_TAG. */
private fun readText(p: XmlPullParser): String {
    val depth = p.depth
    val sb = StringBuilder()
    while (true) {
        when (p.step()) {
            XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.appendBounded(p.text)
            XmlPullParser.END_TAG -> if (p.depth == depth) return sb.toString()
            XmlPullParser.END_DOCUMENT -> return sb.toString()
        }
    }
}

/** First image of an HTML body, whether escaped as text or inline XHTML elements. */
private fun readHtmlImage(p: XmlPullParser): String? {
    val depth = p.depth
    val sb = StringBuilder()
    var img: String? = null
    while (true) {
        when (p.step()) {
            XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (img == null) sb.appendBounded(p.text)
            XmlPullParser.START_TAG -> if (img == null && local(p) == "img") img = attr(p, "src")
            XmlPullParser.END_TAG -> if (p.depth == depth) break
            XmlPullParser.END_DOCUMENT -> break
        }
    }
    return img ?: findHtmlImgSrc(sb)?.let(::decodeEntities)
}

/** Linear-time scan for `<img ... src="..." >` in HTML text; avoids regex backtracking on malformed inputs. */
internal fun findHtmlImgSrc(html: CharSequence): String? {
    val n = html.length
    var i = 0
    while (i < n) {
        val start = html.indexOf("<img", i, ignoreCase = true)
        if (start < 0) return null
        val afterTag = start + 4
        if (afterTag >= n || !html[afterTag].isWhitespace()) {
            i = afterTag
            continue
        }
        val close = html.indexOf('>', afterTag)
        if (close < 0) return null
        var j = afterTag
        while (j < close) {
            while (j < close && html[j].isWhitespace()) j++
            if (j + 3 < close &&
                html[j].lowercaseChar() == 's' &&
                html[j + 1].lowercaseChar() == 'r' &&
                html[j + 2].lowercaseChar() == 'c'
            ) {
                var k = j + 3
                while (k < close && html[k].isWhitespace()) k++
                if (k < close && html[k] == '=') {
                    k++
                    while (k < close && html[k].isWhitespace()) k++
                    if (k < close && (html[k] == '"' || html[k] == '\'')) {
                        val quote = html[k]
                        val valStart = k + 1
                        val valEnd = html.indexOf(quote, valStart)
                        if (valEnd in valStart until close) {
                            val src = html.subSequence(valStart, valEnd).toString()
                            if (src.isNotEmpty()) return src
                        }
                    }
                }
            }
            while (j < close && !html[j].isWhitespace()) {
                if (html[j] == '"' || html[j] == '\'') {
                    val q = html[j]
                    j++
                    while (j < close && html[j] != q) j++
                }
                j++
            }
        }
        i = close + 1
    }
    return null
}

private val VALID_VIDEO_ID = Regex("^[A-Za-z0-9_-]{1,32}$")

private fun readAuthor(p: XmlPullParser): String? {
    val depth = p.depth
    var name: String? = null
    val sb = StringBuilder()
    while (true) {
        when (p.step()) {
            XmlPullParser.START_TAG -> if (local(p) == "name") name = readText(p)
            XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.appendBounded(p.text)
            XmlPullParser.END_TAG -> if (p.depth == depth) break
            XmlPullParser.END_DOCUMENT -> break
        }
    }
    return cleanText(name ?: sb.toString()).ifEmpty { null }
}

private fun parseEntry(p: XmlPullParser, source: ContentSource, feedAuthor: String?): ContentItem? {
    val depth = p.depth
    var title: String? = null
    var plainTitle: String? = null
    var link: String? = null
    var id: String? = null
    var videoId: String? = null
    var published: Long = 0
    var updated: Long = 0
    var author: String? = null
    var price: String? = null
    // Lower rank wins: 0 thumbnail/imageurl, 1 image media:content or enclosure, 2 first <img> of the HTML body.
    var image: String? = null
    var imageRank = Int.MAX_VALUE
    fun offer(url: String?, rank: Int) {
        val u = httpsImage(url) ?: return
        if (rank < imageRank) {
            image = u
            imageRank = rank
        }
    }
    while (true) {
        val ev = p.step()
        if (ev == XmlPullParser.END_DOCUMENT) break
        if (ev == XmlPullParser.END_TAG && p.depth == depth) break
        if (ev != XmlPullParser.START_TAG) continue
        val media = isMedia(p)
        when (local(p)) {
            "title" -> if (!media && title == null) title = readText(p)
            "plainTitle" -> plainTitle = readText(p)
            "link" -> {
                val href = attr(p, "href")
                if (href == null) {
                    if (link == null) link = readText(p).trim()
                } else {
                    val rel = attr(p, "rel")
                    when {
                        rel == "enclosure" -> if (isImageType(attr(p, "type"), null)) offer(href, 1)
                        (rel == null || rel == "alternate") && link == null -> link = href.trim()
                    }
                }
            }
            "guid", "id" -> if (id == null) id = readText(p).trim()
            "videoId" -> videoId = readText(p).trim()
            "pubDate", "published", "date", "issued", "createDate" ->
                if (published == 0L) published = parseDate(readText(p))
            "updated", "modified" -> if (updated == 0L) updated = parseDate(readText(p))
            "thumbnail" -> if (media) offer(attr(p, "url"), 0)
            "imageurl" -> offer(readText(p).trim(), 0)
            "enclosure" -> if (isImageType(attr(p, "type"), null)) offer(attr(p, "url"), 1)
            "content" ->
                if (media) {
                    if (isImageType(attr(p, "type"), attr(p, "medium"))) offer(attr(p, "url"), 1)
                } else if (imageRank > 2) {
                    offer(readHtmlImage(p), 2)
                }
            "description", "summary", "encoded" -> if (!media && imageRank > 2) offer(readHtmlImage(p), 2)
            "author" -> if (author == null) author = readAuthor(p)
            "creator" -> if (author == null) author = cleanText(readText(p)).ifEmpty { null }
            "price" -> price = readText(p).trim()
        }
    }
    val cleanTitle = cleanText(plainTitle ?: title ?: return null)
    if (cleanTitle.isEmpty()) return null
    val itemLink = (link?.takeIf { it.isNotEmpty() } ?: id?.takeIf { it.startsWith("http") })
        ?.let(::webLink) ?: return null
    if (source.kind == SourceKind.YOUTUBE && image == null && videoId != null && VALID_VIDEO_ID.matches(videoId)) {
        offer("https://i.ytimg.com/vi/$videoId/hqdefault.jpg", 0)
    }
    val subtitle = when (source.kind) {
        SourceKind.YOUTUBE -> author ?: feedAuthor ?: source.title
        SourceKind.ITCH -> price?.let(::itchPrice) ?: source.title
        else -> source.title
    }
    return ContentItem(
        id = (id?.takeIf { it.isNotEmpty() } ?: itemLink).take(MAX_ID),
        sourceId = source.id,
        title = cleanTitle,
        subtitle = subtitle,
        imageUrl = image,
        link = itemLink,
        publishedMs = if (published != 0L) published else updated,
        open = openWith(source.kind),
    )
}

private const val MAX_ID = 512

internal fun openWith(kind: SourceKind): OpenWith = when (kind) {
    SourceKind.YOUTUBE -> OpenWith.VIDEO_APP
    SourceKind.FDROID, SourceKind.IZZY -> OpenWith.FDROID_APP
    SourceKind.EMU_UPDATES -> OpenWith.OBTAINIUM
    SourceKind.RSS, SourceKind.ITCH -> OpenWith.CUSTOM_TAB
}

private fun itchPrice(raw: String): String? {
    if (raw.isEmpty()) return null
    val digits = raw.filter { it.isDigit() || it == '.' }
    return if (digits.toDoubleOrNull() == 0.0) "Free" else raw
}

/** An absolute http(s) link, or null (never javascript:, intent: or a relative path). */
internal fun webLink(raw: String): String? {
    val s = decodeEntities(raw.trim())
    val uri = try {
        URI(s)
    } catch (_: Exception) {
        return null
    }
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "https" && scheme != "http") return null
    if (uri.host.isNullOrEmpty()) return null
    return s
}

/** https image URL: protocol-relative and http are upgraded; anything else is dropped. */
internal fun httpsImage(raw: String?): String? {
    val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val fixed = when {
        s.startsWith("//") -> "https:$s"
        s.startsWith("http://", ignoreCase = true) -> "https://" + s.substring(7)
        else -> s
    }
    val uri = try {
        URI(fixed)
    } catch (_: Exception) {
        return null
    }
    return if (uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()) fixed else null
}

private val TAG = Regex("<[^>]*>")
private val SPACE = Regex("\\s+")

/** Tags stripped, HTML entities decoded (once: XML already decoded one level), whitespace collapsed. */
internal fun cleanText(s: String): String = decodeEntities(s.replace(TAG, " ")).replace(SPACE, " ").trim()

private val NAMED = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "hellip" to "…", "mdash" to "—", "ndash" to "–", "lsquo" to "‘", "rsquo" to "’",
    "ldquo" to "“", "rdquo" to "”", "laquo" to "«", "raquo" to "»", "copy" to "©", "reg" to "®",
    "trade" to "™", "eacute" to "é", "bull" to "•", "middot" to "·",
)

internal fun decodeEntities(s: String): String {
    if (s.indexOf('&') < 0) return s
    val sb = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        val end = if (c == '&') s.indexOf(';', i + 1).takeIf { it in (i + 2)..(i + 10) } else null
        if (end == null) {
            sb.append(c)
            i++
            continue
        }
        val name = s.substring(i + 1, end)
        val decoded = if (name.startsWith("#")) {
            val code = if (name.length > 1 && (name[1] == 'x' || name[1] == 'X')) {
                name.substring(2).toIntOrNull(16)
            } else {
                name.substring(1).toIntOrNull()
            }
            code?.takeIf { Character.isValidCodePoint(it) && it != 0 }?.let { String(Character.toChars(it)) }
        } else {
            NAMED[name]
        }
        if (decoded == null) {
            sb.append(c)
            i++
        } else {
            sb.append(decoded)
            i = end + 1
        }
    }
    return sb.toString()
}

private val ZONES = mapOf(
    "UT" to "+0000", "UTC" to "+0000", "Z" to "+0000", "EST" to "-0500", "EDT" to "-0400",
    "CST" to "-0600", "CDT" to "-0500", "MST" to "-0700", "MDT" to "-0600", "PST" to "-0800", "PDT" to "-0700",
)

/** RFC 822/1123 or ISO 8601 (with offset, Z, or a bare date at UTC) to epoch ms; 0 when unparseable. */
internal fun parseDate(raw: String): Long {
    val s = raw.trim()
    if (s.isEmpty()) return 0
    return try {
        if (s[0].isDigit() && s.length >= 10 && s[4] == '-') {
            if (s.length == 10) {
                LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            } else {
                try {
                    OffsetDateTime.parse(s).toInstant().toEpochMilli()
                } catch (_: Exception) {
                    LocalDateTime.parse(s).toInstant(ZoneOffset.UTC).toEpochMilli()
                }
            }
        } else {
            val zone = s.substringAfterLast(' ')
            val fixed = ZONES[zone]?.let { s.dropLast(zone.length) + it } ?: s
            ZonedDateTime.parse(fixed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }
    } catch (_: Exception) {
        0
    }
}
