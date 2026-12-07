package app.metro.launcher.lan

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.metro.launcher.core.ContentRepository
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.GameArt
import app.metro.launcher.core.LanSetup
import app.metro.launcher.core.LanState
import app.metro.launcher.core.MAX_SOURCES
import app.metro.launcher.core.SourceKind
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The short-lived "Set up from phone" server. It exists only inside [serve]: bound to the Wi-Fi network's
 * site-local IPv4 address on an ephemeral port, behind a fresh 128-bit token, for at most 5 minutes or until one
 * successful save. All request handling is in [LanHttp]; nothing is logged and the stored key is never sent.
 *
 * [gameArt] and [content] return the feature-gated instances; an `Off` one hides its section of the page. [accentArgb]
 * returns the user's current accent, used for the page's button.
 */
class LanServer(
    context: Context,
    private val gameArt: () -> GameArt,
    private val content: () -> ContentRepository,
    private val accentArgb: () -> Int,
) : LanSetup {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow<LanState>(LanState.Idle)
    override val state: StateFlow<LanState> = _state

    /** One server at a time: a new [serve] waits until the previous run has closed its sockets. */
    private val running = Mutex()
    private var runId = 0L

    override suspend fun serve() = running.withLock { serveOnce(++runId) }

    /** Sets [state] only while [run] is still the latest run, so a finished run never overwrites a newer one. */
    private fun publish(run: Long, value: LanState) {
        if (run == runId) _state.value = value
    }

    private suspend fun serveOnce(run: Long) {
        val address = withContext(Dispatchers.IO) { wifiAddress() }
        if (address == null) {
            publish(run, LanState.NoWifi)
            return
        }
        val server = try {
            // NonCancellable: a cancelled bind would otherwise return its socket to nobody, leaving the port
            // listening until GC; inside the block the try/finally below always gets to close it.
            withContext(NonCancellable + Dispatchers.IO) { ServerSocket(0, MAX_CONNECTIONS, address) }
        } catch (_: IOException) {
            publish(run, LanState.Failed)
            return
        }
        val clients = ConcurrentHashMap.newKeySet<Socket>()
        val closed = AtomicBoolean(false)
        var saved: LanState.Saved? = null
        try {
            val host = "${address.hostAddress}:${server.localPort}"
            val (token, qr) = withContext(Dispatchers.Default) {
                val t = newToken()
                t to QrEncoder.encode("http://$host/$t/")
            }
            val url = "http://$host/$token/"
            if (qr == null) {
                publish(run, LanState.Failed)
                return
            }
            publish(run, LanState.Serving(url, qr, System.currentTimeMillis() + LIFETIME_MS))
            val done = CompletableDeferred<LanState.Saved>()
            val saving = Saving()
            val open = AtomicInteger()
            val perPeer = ConcurrentHashMap<String, AtomicInteger>()
            coroutineScope {
                val acceptor = launch(Dispatchers.IO) {
                    while (isActive) {
                        val socket = try {
                            server.accept()
                        } catch (_: IOException) {
                            break
                        }
                        // Registered before the flag check, so teardown either sees it in clients or we see the flag.
                        clients += socket
                        if (closed.get()) {
                            clients -= socket
                            closeQuietly(socket)
                            break
                        }
                        val peerKey = socket.inetAddress?.hostAddress.orEmpty()
                        val peerCount = perPeer.computeIfAbsent(peerKey) { AtomicInteger() }
                        if (open.incrementAndGet() > MAX_CONNECTIONS || peerCount.incrementAndGet() > MAX_PER_PEER) {
                            peerCount.decrementAndGet()
                            open.decrementAndGet()
                            clients -= socket
                            closeQuietly(socket)
                            continue
                        }
                        launch {
                            try {
                                handle(socket, token, host, saving, done)
                            } finally {
                                clients -= socket
                                closeQuietly(socket)
                                peerCount.decrementAndGet()
                                open.decrementAndGet()
                            }
                        }
                    }
                }
                try {
                    saved = withTimeoutOrNull(LIFETIME_MS) { done.await() }
                } finally {
                    // accept() and reads do not see cancellation: closing the sockets is what unblocks them.
                    closed.set(true)
                    closeQuietly(server)
                    clients.forEach(::closeQuietly)
                    acceptor.cancel()
                }
            }
        } finally {
            closed.set(true)
            closeQuietly(server)
            clients.forEach(::closeQuietly)
            publish(run, saved ?: LanState.Idle)
        }
    }

    /** One request on one connection, then close. Total request + response must finish within [TOTAL_CONN_TIMEOUT_MS]. */
    private suspend fun handle(
        socket: Socket,
        token: String,
        host: String,
        saving: Saving,
        done: CompletableDeferred<LanState.Saved>,
    ) = coroutineScope {
        val handlerJob = coroutineContext[kotlinx.coroutines.Job]
        val watchdog = launch {
            delay(TOTAL_CONN_TIMEOUT_MS)
            closeQuietly(socket)
            handlerJob?.cancel()
        }
        try {
            socket.soTimeout = READ_TIMEOUT_MS.toInt()
            val reply = when (val parsed = LanHttp.parseRequest(socket.getInputStream().buffered(1024))) {
                LanHttp.Parsed.Bad -> Reply(LanHttp.BadRequest)
                LanHttp.Parsed.TooLarge -> Reply(LanHttp.PayloadTooLarge)
                is LanHttp.Parsed.Ok -> respond(parsed.request, socket.inetAddress, token, host, saving)
            }
            val out = socket.getOutputStream()
            out.write(LanHttp.head(reply.response))
            out.write(reply.response.body)
            out.flush()
            // Only now may serve() close everything, so the phone gets its "Saved" page.
            reply.saved?.let(done::complete)
        } catch (_: IOException) {
        } finally {
            watchdog.cancel()
        }
    }

    private class Reply(val response: LanHttp.Response, val saved: LanState.Saved? = null)

    /** Serialises saves; after the first successful one every later request is refused. */
    private class Saving {
        val lock = Mutex()
        @Volatile var committed = false
    }

    private suspend fun respond(
        req: LanHttp.Request,
        peer: InetAddress,
        token: String,
        host: String,
        saving: Saving,
    ): Reply = when (val route = LanHttp.route(req, token, host, peer)) {
        is LanHttp.Route.Reject -> Reply(route.response)
        LanHttp.Route.ShowPage ->
            Reply(if (saving.committed) LanHttp.NotFound else html(LanPage.form(keySaved(), sources(), accentArgb())))
        is LanHttp.Route.Save -> {
            if (saving.committed) return Reply(LanHttp.NotFound)
            val resolved = withTimeoutOrNull(YT_RESOLVE_TIMEOUT_MS) { resolveYoutubeRows(route.form) }
                ?: return Reply(
                    html(
                        LanPage.form(
                            keySaved(),
                            sources(),
                            accentArgb(),
                            listOf("YouTube lookup timed out. Try again or paste the channel's UC… ID."),
                        ),
                    ),
                )
            val (resolvedForm, resolveErrors) = resolved
            if (resolveErrors.isNotEmpty()) {
                return Reply(html(LanPage.form(keySaved(), sources(), accentArgb(), resolveErrors)))
            }
            saving.lock.withLock {
                if (saving.committed) return@withLock Reply(LanHttp.NotFound)
                val existing = sources()
                val sub = LanHttp.submission(resolvedForm, existing) { "u-" + UUID.randomUUID() }
                if (sub.errors.isNotEmpty()) return@withLock Reply(html(LanPage.form(keySaved(), existing, accentArgb(), sub.errors)))
                val art = gameArt()
                val keyChanged = art !== GameArt.Off && sub.key != LanHttp.KeyChange.Keep
                when (val k = sub.key) {
                    is LanHttp.KeyChange.Replace -> if (keyChanged) art.setKey(k.key)
                    LanHttp.KeyChange.Clear -> if (keyChanged) art.setKey(null)
                    LanHttp.KeyChange.Keep -> {}
                }
                val sourcesChanged = sub.sources != null
                sub.sources?.let { content().setSources(it) }
                saving.committed = true
                val result = LanState.Saved(keySaved = keyChanged, sourcesSaved = sourcesChanged)
                Reply(html(LanPage.done(result.keySaved, result.sourcesSaved, accentArgb())), result)
            }
        }
    }

    private fun keySaved(): Boolean? = gameArt().takeIf { it !== GameArt.Off }?.hasKey?.value

    private suspend fun resolveYoutubeRows(form: List<Pair<String, String>>): Pair<List<Pair<String, String>>, List<String>> {
        val repo = content()
        if (repo === ContentRepository.Off) return form to emptyList()
        val fields = HashMap<String, String>()
        for ((k, v) in form) fields.putIfAbsent(k, v)
        val overrides = HashMap<String, String>()
        val errors = ArrayList<String>()
        var row = 0
        while (fields.containsKey("id$row") && row <= MAX_SOURCES) {
            val kind = fields["kind$row"]
            val url = fields["url$row"].orEmpty().trim()
            val title = fields["title$row"].orEmpty().trim()
            val remove = fields["remove$row"] == "1"
            if (!remove && kind == SourceKind.YOUTUBE.name && url.isNotEmpty() && !url.contains("feeds/videos.xml?channel_id=")) {
                val res = repo.resolveSource(SourceKind.YOUTUBE, title, url)
                res.fold(
                    onSuccess = { resolved ->
                        overrides["url$row"] = resolved.url
                        if (title.isEmpty()) overrides["title$row"] = resolved.title
                    },
                    onFailure = { err ->
                        errors += err.message ?: "Couldn't resolve YouTube channel \"$url\"."
                    },
                )
            }
            row++
        }
        if (overrides.isEmpty()) return form to errors
        val mapped = form.map { (k, v) -> k to (overrides[k] ?: v) }
        return mapped to errors
    }

    private suspend fun sources(): List<ContentSource>? = content().takeIf { it !== ContentRepository.Off }?.loadedSources()

    private fun html(page: String) = LanHttp.Response(200, "OK", "text/html; charset=utf-8", page.toByteArray(Charsets.UTF_8))

    /** The site-local IPv4 address of a connected Wi-Fi network, or null. Never the wildcard address. */
    private fun wifiAddress(): Inet4Address? {
        val cm = connectivity ?: return null
        return try {
            @Suppress("DEPRECATION")
            cm.allNetworks.firstNotNullOfOrNull { network ->
                val caps = cm.getNetworkCapabilities(network)
                if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@firstNotNullOfOrNull null
                cm.getLinkProperties(network)?.linkAddresses.orEmpty()
                    .map { it.address }
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { it.isSiteLocalAddress }
            }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun newToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun closeQuietly(c: AutoCloseable) {
        try {
            c.close()
        } catch (_: IOException) {
        }
    }

    private companion object {
        const val LIFETIME_MS = 5 * 60_000L
        const val READ_TIMEOUT_MS = 5_000L
        const val TOTAL_CONN_TIMEOUT_MS = 10_000L
        const val YT_RESOLVE_TIMEOUT_MS = 7_500L
        const val MAX_CONNECTIONS = 8
        const val MAX_PER_PEER = 2
        const val TOKEN_BYTES = 16
    }
}
