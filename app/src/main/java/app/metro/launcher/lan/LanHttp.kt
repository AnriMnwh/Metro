package app.metro.launcher.lan

import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.MAX_SOURCES
import app.metro.launcher.core.SourceKind
import app.metro.launcher.core.sgdbKeyValid
import app.metro.launcher.core.validateSource
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * The pure HTTP/1.1 subset behind the LAN setup page: request parsing with hard limits, routing with the token, Host
 * and peer checks, form decoding and submission validation. No I/O beyond the given stream and nothing is logged.
 */
object LanHttp {
    const val MAX_HEADER_BYTES = 8 * 1024
    const val MAX_BODY_BYTES = 64 * 1024

    /** Pairs accepted from one form; a 64 KB body cannot carry a useful list longer than this. */
    private const val MAX_FORM_FIELDS = 512

    class Request(val method: String, val target: String, val headers: Map<String, String>, val body: ByteArray)

    sealed interface Parsed {
        class Ok(val request: Request) : Parsed
        /** Headers over 8 KB or a declared body over 64 KB: nothing more is read. */
        data object TooLarge : Parsed
        /** Malformed, truncated, chunked, or a header repeated. */
        data object Bad : Parsed
    }

    /**
     * Reads one request. The request line and headers together may not exceed [MAX_HEADER_BYTES]; a body needs a
     * Content-Length of at most [MAX_BODY_BYTES] and is read exactly. Header names are lower-cased; any repeated
     * header makes the request [Parsed.Bad], so a second Host cannot slip past the check.
     */
    fun parseRequest(input: InputStream): Parsed {
        val head = ByteArray(MAX_HEADER_BYTES)
        var n = 0
        while (true) {
            if (n >= 4 && head[n - 4] == CR && head[n - 3] == LF && head[n - 2] == CR && head[n - 1] == LF) break
            if (n == MAX_HEADER_BYTES) return Parsed.TooLarge
            val b = input.read()
            if (b < 0) return Parsed.Bad
            head[n++] = b.toByte()
        }
        val lines = String(head, 0, n - 4, Charsets.ISO_8859_1).split("\r\n")
        val requestLine = lines[0].split(' ')
        if (requestLine.size != 3 || !requestLine[2].startsWith("HTTP/1.")) return Parsed.Bad
        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val colon = lines[i].indexOf(':')
            if (colon <= 0) return Parsed.Bad
            val name = lines[i].substring(0, colon).trim().lowercase()
            if (headers.put(name, lines[i].substring(colon + 1).trim()) != null) return Parsed.Bad
        }
        if ("transfer-encoding" in headers) return Parsed.Bad
        val length = headers["content-length"]?.let { it.toIntOrNull() ?: return Parsed.Bad } ?: 0
        if (length < 0) return Parsed.Bad
        if (length > MAX_BODY_BYTES) return Parsed.TooLarge
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val r = input.read(body, read, length - read)
            if (r < 0) return Parsed.Bad
            read += r
        }
        return Parsed.Ok(Request(requestLine[0], requestLine[1], headers, body))
    }

    /** What the server does with a request that passed [parseRequest]. */
    sealed interface Route {
        /** Send this and close; the request is not served. */
        class Reject(val response: Response) : Route
        data object ShowPage : Route
        class Save(val form: List<Pair<String, String>>) : Route
    }

    class Response(val status: Int, val reason: String, val contentType: String?, val body: ByteArray)

    val NotFound = Response(404, "Not Found", null, ByteArray(0))
    val PayloadTooLarge = Response(413, "Payload Too Large", null, ByteArray(0))
    val BadRequest = Response(400, "Bad Request", null, ByteArray(0))

    /**
     * Only `GET /<token>/` and `POST /<token>/save` (form-urlencoded) are served, and only when the peer is a
     * site-local IPv4 address and `Host` is exactly [host] (`<ip>:<port>`, the DNS-rebinding defence). Everything
     * else is a bare 404, so nothing tells a stranger the token was nearly right. The token is compared in
     * constant time.
     */
    fun route(req: Request, token: String, host: String, peer: InetAddress): Route {
        if (!isPrivatePeer(peer)) return Route.Reject(NotFound)
        if (req.headers["host"] != host) return Route.Reject(NotFound)
        val target = req.target
        if (target.length < 2 || target[0] != '/') return Route.Reject(NotFound)
        val slash = target.indexOf('/', 1)
        if (slash < 0) return Route.Reject(NotFound)
        if (!constantTimeEquals(target.substring(1, slash), token)) return Route.Reject(NotFound)
        return when (req.method to target.substring(slash)) {
            "GET" to "/" -> Route.ShowPage
            "POST" to "/save" -> {
                val type = req.headers["content-type"]?.substringBefore(';')?.trim()?.lowercase()
                if (type != FORM_TYPE) Route.Reject(NotFound) else Route.Save(parseForm(req.body) ?: return Route.Reject(BadRequest))
            }
            else -> Route.Reject(NotFound)
        }
    }

    /** RFC 1918 IPv4 only: 10/8, 172.16/12, 192.168/16. Loopback, link-local, public and IPv6 peers are refused. */
    fun isPrivatePeer(peer: InetAddress): Boolean = peer is Inet4Address && peer.isSiteLocalAddress

    fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    /** `application/x-www-form-urlencoded` as ordered pairs; null if malformed or over [MAX_FORM_FIELDS] fields. */
    fun parseForm(body: ByteArray): List<Pair<String, String>>? {
        if (body.isEmpty()) return emptyList()
        val parts = String(body, Charsets.US_ASCII).split('&')
        if (parts.size > MAX_FORM_FIELDS) return null
        return try {
            parts.filter { it.isNotEmpty() }.map { part ->
                val eq = part.indexOf('=')
                val name = if (eq < 0) part else part.substring(0, eq)
                val value = if (eq < 0) "" else part.substring(eq + 1)
                URLDecoder.decode(name, "UTF-8") to URLDecoder.decode(value, "UTF-8")
            }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    sealed interface KeyChange {
        data object Keep : KeyChange
        data object Clear : KeyChange
        class Replace(val key: String) : KeyChange
    }

    /**
     * A validated submission. [errors] non-empty means nothing may be stored. [sources] is null when the form had no
     * feed list (content off) or the list is unchanged.
     */
    class Submission(val key: KeyChange, val sources: List<ContentSource>?, val errors: List<String>)

    /**
     * Validates the form written by [LanPage]: `key` (blank keeps the stored key) and `forget`; per feed row `<i>`
     * the fields `id<i>`, `title<i>`, `url<i>`, `kind<i>`, `on<i>`, `remove<i>`; the add row has a blank id. Rows
     * whose id is not one of [existing] are dropped. A key that fails [sgdbKeyValid] or a feed that fails
     * [validateSource] is an error, never stored.
     */
    fun submission(form: List<Pair<String, String>>, existing: List<ContentSource>?, newId: () -> String): Submission {
        val fields = HashMap<String, String>()
        for ((k, v) in form) fields.putIfAbsent(k, v)
        val errors = ArrayList<String>()

        val typed = fields["key"].orEmpty().trim()
        val key = when {
            typed.isNotEmpty() && sgdbKeyValid(typed) -> KeyChange.Replace(typed)
            typed.isNotEmpty() -> {
                errors += "That SteamGridDB key doesn't look right: it should be 16 to 64 letters and digits."
                KeyChange.Keep
            }
            fields["forget"] == "1" -> KeyChange.Clear
            else -> KeyChange.Keep
        }

        if (existing == null) return Submission(key, null, errors)
        val byId = existing.associateBy { it.id }
        val out = ArrayList<ContentSource>()
        val seen = HashSet<String>()
        val removed = HashSet<String>()
        var row = 0
        while (fields.containsKey("id$row") && row <= MAX_SOURCES) {
            val id = fields.getValue("id$row")
            val title = fields["title$row"].orEmpty().trim()
            val url = fields["url$row"].orEmpty().trim()
            val kind = SourceKind.entries.firstOrNull { it.name == fields["kind$row"] }
            val on = fields["on$row"] == "1"
            val remove = fields["remove$row"] == "1"
            row++
            if (remove) {
                removed += id
                continue
            }
            val old = if (id.isEmpty()) null else byId[id] ?: continue
            if (old != null && !seen.add(old.id)) continue
            if (old == null && title.isEmpty() && url.isEmpty()) continue
            val source = ContentSource(
                id = old?.id ?: newId(),
                kind = kind ?: old?.kind ?: SourceKind.RSS,
                title = title,
                url = url,
                on = on,
                builtIn = old?.builtIn ?: false,
            )
            if (validateSource(source)) out += source
            else errors += "Feed \"${title.take(40)}\" needs a title and an https:// address."
        }
        // Only an explicit remove drops a source: one missing from the POST (stale or truncated form) stays as it is.
        for (o in existing) if (o.id !in seen && o.id !in removed) out += o
        if (out.size > MAX_SOURCES) errors += "At most $MAX_SOURCES feeds."
        return Submission(key, out.takeIf { it != existing }, errors)
    }

    /** Status line and the headers every response carries; [Response.body] follows. */
    fun head(response: Response): ByteArray = buildString {
        append("HTTP/1.1 ").append(response.status).append(' ').append(response.reason).append("\r\n")
        if (response.contentType != null) append("Content-Type: ").append(response.contentType).append("\r\n")
        append("Content-Length: ").append(response.body.size).append("\r\n")
        append("Cache-Control: no-store\r\n")
        append("Referrer-Policy: no-referrer\r\n")
        append("X-Frame-Options: DENY\r\n")
        append("X-Content-Type-Options: nosniff\r\n")
        append("Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; form-action 'self'\r\n")
        append("Connection: close\r\n\r\n")
    }.toByteArray(Charsets.ISO_8859_1)

    private const val FORM_TYPE = "application/x-www-form-urlencoded"
    private const val CR = '\r'.code.toByte()
    private const val LF = '\n'.code.toByte()
}
