package app.metro.launcher.data.content

import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.OpenWith
import java.io.IOException
import java.io.Reader
import java.io.StringReader
import java.net.URI

/** One package out of an index-v2 diff. [name] is resolved (diff first, then the caller's lookup). */
data class FdroidApp(
    val packageName: String,
    val name: String,
    val summary: String?,
    /** Repo-relative path ("/pkg/en-US/icon.png"), or null when the diff carries none. */
    val iconPath: String?,
    val graphicPath: String?,
    val dateMs: Long,
    val versionName: String?,
    val isNew: Boolean,
)

/** A diff named in `entry.json`: changes from [sinceMs] up to [timestampMs]. */
data class DiffRef(val path: String, val sha256: String, val size: Long, val sinceMs: Long, val timestampMs: Long)

/**
 * The diff with the newest old timestamp (the smallest) whose size fits [maxBytes], or null. Read with [JsonPull] so a
 * hostile, deeply nested `entry.json` is refused at [JsonPull.MAX_DEPTH] instead of overflowing the stack.
 */
fun pickDiff(entryJson: String, maxBytes: Long): DiffRef? = try {
    val json = JsonPull(StringReader(entryJson))
    var ts: Long? = null
    var best: DiffRef? = null
    json.beginObject()
    while (json.hasNext()) {
        when (json.nextName()) {
            "timestamp" -> ts = json.nextLong()
            "diffs" -> if (json.peek() != JsonPull.Token.BEGIN_OBJECT) json.skipValue() else {
                json.beginObject()
                while (json.hasNext()) {
                    val since = json.nextName().toLongOrNull()
                    if (since == null || json.peek() != JsonPull.Token.BEGIN_OBJECT) {
                        json.skipValue()
                        continue
                    }
                    var name: String? = null
                    var sha: String? = null
                    var size = -1L
                    json.beginObject()
                    while (json.hasNext()) {
                        when (json.nextName()) {
                            "name" -> name = json.nextStringOrNull()
                            "sha256" -> sha = json.nextStringOrNull()
                            "size" -> size = if (json.peek() == JsonPull.Token.NUMBER) json.nextLong() else -1L.also { json.skipValue() }
                            else -> json.skipValue()
                        }
                    }
                    json.endObject()
                    if (size !in 0..maxBytes || name.isNullOrEmpty() || !isSafeRepoRelPath(name) || sha?.length != 64) continue
                    if (best == null || since > best.sinceMs) best = DiffRef(name, sha.lowercase(), size, since, 0L)
                }
                json.endObject()
            }
            else -> json.skipValue()
        }
    }
    json.endObject()
    val timestamp = ts
    if (timestamp == null) null else best?.copy(timestampMs = timestamp)
} catch (_: IOException) {
    null
}

/**
 * Streams an index-v2 diff (an RFC 7396 merge patch) and returns at most [limit] packages, newest first.
 * - New: `metadata.added` ≥ [sinceMs]; dated by `added`.
 * - Updated: otherwise, when `metadata.lastUpdated` is present; dated by it. An older `added` alone (a re-dated
 *   entry) is neither.
 * - A `null` package (removed) is skipped. A package whose name is neither in the diff nor known to [nameOf] is
 *   skipped (a patch for an updated app carries only the changed fields).
 * Holds one package at a time plus the kept list, so memory does not grow with the diff.
 */
fun parseFdroidDiff(
    reader: Reader,
    sinceMs: Long,
    limit: Int,
    locales: List<String>,
    nameOf: (String) -> String?,
): List<FdroidApp> {
    val json = JsonPull(reader)
    val kept = ArrayList<FdroidApp>()
    json.beginObject()
    while (json.hasNext()) {
        if (json.nextName() != "packages" || json.peek() != JsonPull.Token.BEGIN_OBJECT) {
            json.skipValue()
            continue
        }
        json.beginObject()
        while (json.hasNext()) {
            val pkg = json.nextName()
            if (json.peek() != JsonPull.Token.BEGIN_OBJECT) {
                json.skipValue() // null: removed
                continue
            }
            val app = readPackage(json, pkg, sinceMs, locales, nameOf) ?: continue
            kept += app
            if (kept.size >= limit * 2) trim(kept, limit)
        }
        json.endObject()
    }
    json.endObject()
    trim(kept, limit)
    return kept
}

private fun trim(list: ArrayList<FdroidApp>, limit: Int) {
    list.sortByDescending { it.dateMs }
    while (list.size > limit) list.removeAt(list.size - 1)
}

private fun readPackage(
    json: JsonPull,
    pkg: String,
    sinceMs: Long,
    locales: List<String>,
    nameOf: (String) -> String?,
): FdroidApp? {
    var added: Long? = null
    var lastUpdated: Long? = null
    var names: Map<String, String> = emptyMap()
    var summary: String? = null
    var icon: String? = null
    var graphic: String? = null
    var versionName: String? = null
    var versionCode = Long.MIN_VALUE
    json.beginObject()
    while (json.hasNext()) {
        when (json.nextName()) {
            "metadata" -> {
                if (json.peek() != JsonPull.Token.BEGIN_OBJECT) {
                    json.skipValue()
                    continue
                }
                json.beginObject()
                while (json.hasNext()) {
                    val key = json.nextName()
                    if (json.peek() == JsonPull.Token.NULL) {
                        json.skipValue()
                        continue
                    }
                    when (key) {
                        "added" -> added = json.nextLong()
                        "lastUpdated" -> lastUpdated = json.nextLong()
                        "name" -> names = readLocalized(json) { it.nextString() }
                        "summary" -> summary = pickLocale(readLocalized(json) { it.nextString() }, locales)
                        "icon" -> icon = pickLocale(readLocalized(json, ::readFileName), locales)
                        "featureGraphic" -> graphic = pickLocale(readLocalized(json, ::readFileName), locales)
                        else -> json.skipValue()
                    }
                }
                json.endObject()
            }
            "versions" -> {
                if (json.peek() != JsonPull.Token.BEGIN_OBJECT) {
                    json.skipValue()
                    continue
                }
                json.beginObject()
                while (json.hasNext()) {
                    json.nextName()
                    if (json.peek() != JsonPull.Token.BEGIN_OBJECT) {
                        json.skipValue()
                        continue
                    }
                    json.beginObject()
                    while (json.hasNext()) {
                        if (json.nextName() != "manifest" || json.peek() != JsonPull.Token.BEGIN_OBJECT) {
                            json.skipValue()
                            continue
                        }
                        var vName: String? = null
                        var vCode: Long? = null
                        json.beginObject()
                        while (json.hasNext()) {
                            when (json.nextName()) {
                                "versionName" -> vName = json.nextStringOrNull()
                                "versionCode" -> vCode = if (json.peek() == JsonPull.Token.NUMBER) json.nextLong() else {
                                    json.skipValue(); null
                                }
                                else -> json.skipValue()
                            }
                        }
                        json.endObject()
                        if (vName != null && (vCode ?: Long.MIN_VALUE) >= versionCode) {
                            versionName = vName
                            versionCode = vCode ?: Long.MIN_VALUE
                        }
                    }
                    json.endObject()
                }
                json.endObject()
            }
            else -> json.skipValue()
        }
    }
    json.endObject()
    val isNew = added != null && added >= sinceMs
    val date = (if (isNew) added else lastUpdated) ?: return null
    // A patch carries only the locales that changed, so a name in a foreign locale loses to the known name.
    val title = pickLocale(names, locales, strict = true)?.let(::cleanText)?.takeIf { it.isNotEmpty() }
        ?: nameOf(pkg)
        ?: pickLocale(names, locales)?.let(::cleanText)?.takeIf { it.isNotEmpty() }
        ?: return null
    return FdroidApp(pkg, title, summary, icon, graphic, date, versionName, isNew)
}

/** `{locale: value}` read with [value] for each non-null entry. */
private inline fun <T> readLocalized(json: JsonPull, value: (JsonPull) -> T?): Map<String, T> {
    if (json.peek() != JsonPull.Token.BEGIN_OBJECT) {
        json.skipValue()
        return emptyMap()
    }
    val out = LinkedHashMap<String, T>()
    json.beginObject()
    while (json.hasNext()) {
        val locale = json.nextName()
        if (json.peek() == JsonPull.Token.NULL) {
            json.skipValue()
            continue
        }
        value(json)?.let { out[locale] = it }
    }
    json.endObject()
    return out
}

/** `{name, sha256, size}` → name (null when the patch only touched the hash or size). */
private fun readFileName(json: JsonPull): String? {
    if (json.peek() != JsonPull.Token.BEGIN_OBJECT) {
        json.skipValue()
        return null
    }
    var name: String? = null
    json.beginObject()
    while (json.hasNext()) {
        if (json.nextName() == "name") name = json.nextStringOrNull() else json.skipValue()
    }
    json.endObject()
    return name
}

/** The value for the first of [locales] (exact, then same language); else, unless [strict], en-US or any. */
private fun <T> pickLocale(values: Map<String, T>, locales: List<String>, strict: Boolean = false): T? {
    if (values.isEmpty()) return null
    for (l in locales) values[l]?.let { return it }
    for (l in locales) {
        val lang = l.substringBefore('-')
        values.entries.firstOrNull { it.key.substringBefore('-') == lang }?.let { return it.value }
    }
    if (strict) return null
    return values["en-US"] ?: values.values.first()
}

/** True when [path] is a clean relative repo path (no `..`, `?`, `#`, `\`, scheme, or control characters). */
internal fun isSafeRepoRelPath(path: String): Boolean {
    if (path.isEmpty() || "://" in path || '?' in path || '#' in path || '\\' in path) return false
    if (path.any { it.code < 0x20 }) return false
    return path.trim('/').split('/').none { it == ".." || it == "." }
}

/** Store item for [app] from [source] (repo base URL in `source.url`). */
fun fdroidItem(app: FdroidApp, source: ContentSource): ContentItem {
    val base = source.url.trimEnd('/')
    val image = (app.graphicPath ?: app.iconPath)?.takeIf(::isSafeRepoRelPath)?.let { httpsImage(base + "/" + it.trimStart('/')) }
    return ContentItem(
        id = app.packageName,
        sourceId = source.id,
        title = app.name,
        subtitle = if (app.isNew) "New · ${source.title}" else app.versionName?.let { "Updated $it" } ?: "Updated",
        imageUrl = image,
        link = packagePage(base, app.packageName),
        publishedMs = app.dateMs,
        open = OpenWith.FDROID_APP,
        packageName = app.packageName,
    )
}

/** The repo's web page for [pkg] where one is known, else the repo itself. */
internal fun packagePage(repoBase: String, pkg: String): String {
    val host = try {
        URI(repoBase).host.orEmpty()
    } catch (_: Exception) {
        ""
    }
    return when (host) {
        "f-droid.org" -> "https://f-droid.org/packages/$pkg/"
        "apt.izzysoft.de" -> "https://apt.izzysoft.de/fdroid/index/apk/$pkg"
        else -> repoBase
    }
}

/**
 * A minimal pull reader for JSON (android.util.JsonReader is a stub in JVM tests and has no other implementation
 * here). Reads from a buffered window, never builds a tree, nesting capped at [MAX_DEPTH]. Malformed input throws
 * [IOException].
 */
internal class JsonPull(private val reader: Reader) {
    enum class Token { BEGIN_OBJECT, END_OBJECT, BEGIN_ARRAY, END_ARRAY, NAME, STRING, NUMBER, BOOLEAN, NULL, END }

    private val buf = CharArray(8192)
    private var pos = 0
    private var lim = 0
    private val scopes = IntArray(MAX_DEPTH)
    private var depth = 1
    private var peeked: Token? = null

    init {
        scopes[0] = DOC_EMPTY
    }

    fun peek(): Token {
        peeked?.let { return it }
        val t = when (scopes[depth - 1]) {
            ARRAY_EMPTY -> {
                scopes[depth - 1] = ARRAY_NONEMPTY
                if (nonWs() == ']'.code) Token.END_ARRAY else value(nonWs())
            }
            ARRAY_NONEMPTY -> when (nonWs()) {
                ']'.code -> Token.END_ARRAY
                ','.code -> {
                    pos++
                    value(nonWs())
                }
                else -> throw IOException("expected , or ]")
            }
            OBJECT_EMPTY, OBJECT_NONEMPTY -> {
                val first = scopes[depth - 1] == OBJECT_EMPTY
                scopes[depth - 1] = OBJECT_DANGLING
                var c = nonWs()
                if (c == '}'.code) {
                    Token.END_OBJECT
                } else {
                    if (!first) {
                        if (c != ','.code) throw IOException("expected , or }")
                        pos++
                        c = nonWs()
                    }
                    if (c != '"'.code) throw IOException("expected a name")
                    Token.NAME
                }
            }
            OBJECT_DANGLING -> {
                scopes[depth - 1] = OBJECT_NONEMPTY
                if (nonWs() != ':'.code) throw IOException("expected :")
                pos++
                value(nonWs())
            }
            DOC_EMPTY -> {
                scopes[depth - 1] = DOC_DONE
                value(nonWs())
            }
            else -> Token.END
        }
        peeked = t
        return t
    }

    fun hasNext(): Boolean = peek().let { it != Token.END_OBJECT && it != Token.END_ARRAY && it != Token.END }

    fun beginObject() = open(Token.BEGIN_OBJECT, OBJECT_EMPTY)
    fun beginArray() = open(Token.BEGIN_ARRAY, ARRAY_EMPTY)
    fun endObject() = close(Token.END_OBJECT)
    fun endArray() = close(Token.END_ARRAY)

    fun nextName(): String {
        expect(Token.NAME)
        return quoted(true)!!
    }

    fun nextString(): String = when (peek()) {
        Token.STRING -> quoted(true)!!
        Token.NUMBER, Token.BOOLEAN -> literal()
        else -> throw IOException("expected a string")
    }.also { peeked = null }

    fun nextStringOrNull(): String? = if (peek() == Token.STRING) nextString() else {
        skipValue()
        null
    }

    fun nextLong(): Long {
        val s = when (peek()) {
            Token.NUMBER -> literal()
            Token.STRING -> quoted(true)!!
            else -> throw IOException("expected a number")
        }
        peeked = null
        return s.toLongOrNull() ?: s.toDoubleOrNull()?.toLong() ?: throw IOException("bad number")
    }

    fun skipValue() {
        var nesting = 0
        do {
            when (peek()) {
                Token.BEGIN_OBJECT -> { beginObject(); nesting++ }
                Token.BEGIN_ARRAY -> { beginArray(); nesting++ }
                Token.END_OBJECT -> { endObject(); nesting-- }
                Token.END_ARRAY -> { endArray(); nesting-- }
                Token.NAME, Token.STRING -> { quoted(false); peeked = null }
                Token.NUMBER, Token.BOOLEAN, Token.NULL -> { literal(); peeked = null }
                Token.END -> throw IOException("unexpected end")
            }
        } while (nesting > 0)
    }

    private fun expect(t: Token) {
        if (peek() != t) throw IOException("expected $t, got ${peek()}")
        peeked = null
    }

    private fun open(t: Token, scope: Int) {
        expect(t)
        pos++
        if (depth == MAX_DEPTH) throw IOException("nested too deep")
        scopes[depth++] = scope
    }

    private fun close(t: Token) {
        expect(t)
        pos++
        depth--
    }

    private fun value(c: Int): Token = when (c) {
        '{'.code -> Token.BEGIN_OBJECT
        '['.code -> Token.BEGIN_ARRAY
        '"'.code -> Token.STRING
        't'.code, 'f'.code -> Token.BOOLEAN
        'n'.code -> Token.NULL
        '-'.code, in '0'.code..'9'.code -> Token.NUMBER
        else -> throw IOException("unexpected character")
    }

    /** Next non-whitespace char without consuming it; -1 at the end. */
    private fun nonWs(): Int {
        while (true) {
            if (pos >= lim && !fill()) return -1
            val c = buf[pos]
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++ else return c.code
        }
    }

    private fun fill(): Boolean {
        lim = reader.read(buf, 0, buf.size)
        pos = 0
        if (lim <= 0) {
            lim = 0
            return false
        }
        return true
    }

    private fun next(): Char {
        if (pos >= lim && !fill()) throw IOException("unexpected end")
        return buf[pos++]
    }

    /** Reads the quoted string at [pos]; returns it only when [keep]. */
    private fun quoted(keep: Boolean): String? {
        next() // opening quote
        val sb = if (keep) StringBuilder() else null
        while (true) {
            val c = next()
            when (c) {
                '"' -> return sb?.toString()
                '\\' -> {
                    val e = next()
                    val ch = when (e) {
                        '"', '\\', '/' -> e
                        'b' -> '\b'
                        'f' -> '\u000C'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'u' -> {
                            var v = 0
                            repeat(4) { v = v * 16 + (Character.digit(next(), 16).takeIf { it >= 0 } ?: throw IOException("bad escape")) }
                            v.toChar()
                        }
                        else -> throw IOException("bad escape")
                    }
                    sb?.append(ch)
                }
                else -> sb?.append(c)
            }
        }
    }

    private fun literal(): String {
        val sb = StringBuilder()
        while (true) {
            if (pos >= lim && !fill()) break
            val c = buf[pos]
            if (c == ',' || c == ':' || c == ']' || c == '}' || c == ' ' || c == '\n' || c == '\r' || c == '\t') break
            sb.append(c)
            pos++
            if (sb.length > MAX_LITERAL) throw IOException("literal too long")
        }
        return sb.toString()
    }

    private companion object {
        const val MAX_DEPTH = 64
        const val MAX_LITERAL = 64
        const val DOC_EMPTY = 0
        const val DOC_DONE = 1
        const val ARRAY_EMPTY = 2
        const val ARRAY_NONEMPTY = 3
        const val OBJECT_EMPTY = 4
        const val OBJECT_NONEMPTY = 5
        const val OBJECT_DANGLING = 6
    }
}
