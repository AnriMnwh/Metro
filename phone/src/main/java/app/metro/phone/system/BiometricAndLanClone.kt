package app.metro.phone.system

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import app.metro.core.io.ImageImporter
import app.metro.core.lan.QrEncoder
import app.metro.core.lan.QrMatrix
import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.phone.data.StartLayoutStore
import app.metro.phone.model.FolderChild
import app.metro.phone.model.StartTile
import app.metro.phone.model.TileKind
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// --- 1. Native Android BiometricPrompt Gate for Locked Tiles & Inline Folders ------------------------------------

class BiometricGate(context: Context) {
    private val app = context.applicationContext
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val _unlockedFolders = MutableStateFlow<Set<String>>(emptySet())
    val unlockedFolders: StateFlow<Set<String>> = _unlockedFolders.asStateFlow()

    private val authInFlight = AtomicBoolean(false)
    @Volatile private var activeSignal: CancellationSignal? = null
    @Volatile private var receiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                lockAllFolders()
            }
        }
    }

    init {
        receiverRegistered = runCatching {
            ContextCompat.registerReceiver(
                app,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            true
        }.getOrDefault(false)
    }

    fun close() {
        activeSignal?.cancel()
        activeSignal = null
        if (receiverRegistered) {
            runCatching { app.unregisterReceiver(screenOffReceiver) }
            receiverRegistered = false
        }
    }

    fun isFolderUnlocked(folderId: String): Boolean = folderId in _unlockedFolders.value

    fun markFolderUnlocked(folderId: String) {
        _unlockedFolders.update { it + folderId }
    }

    fun lockFolder(folderId: String) {
        _unlockedFolders.update { it - folderId }
    }

    fun lockAllFolders() {
        _unlockedFolders.update { if (it.isEmpty()) it else emptySet() }
    }

    fun canAuthenticate(): Boolean {
        val bm = app.getSystemService(BiometricManager::class.java)
        val bio = bm?.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        )
        return bio == BiometricManager.BIOMETRIC_SUCCESS || keyguard?.isDeviceSecure == true
    }

    fun authenticate(
        activityContext: Context,
        title: String,
        subtitle: String = "Unlock private Metro tile",
        onSuccess: () -> Unit,
        onFailedOrCancelled: () -> Unit = {},
    ) {
        if (!canAuthenticate()) {
            onSuccess()
            return
        }
        if (!authInFlight.compareAndSet(false, true)) return
        val signal = CancellationSignal()
        activeSignal = signal
        val executor = ContextCompat.getMainExecutor(activityContext)
        val prompt = BiometricPrompt.Builder(activityContext)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()

        runCatching {
            prompt.authenticate(
                signal,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        activeSignal = null
                        authInFlight.set(false)
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        activeSignal = null
                        authInFlight.set(false)
                        onFailedOrCancelled()
                    }
                },
            )
        }.onFailure {
            activeSignal = null
            authInFlight.set(false)
            onFailedOrCancelled()
        }
    }
}

// --- 2. Smart OEM Category Mapper for Cross-Phone LAN QR Clone ----------------------------------------------------

data class CloneRemapReport(
    val tiles: List<StartTile>,
    val exactMatches: Int,
    val oemRemapped: Int,
    val ghostPlaceholders: Int,
    val dropped: Int,
)

object SmartCloneMapper {
    val VALID_PACKAGE_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$""")

    private enum class OemCategory(val keywords: List<String>) {
        DIALER(listOf("dialer", "telecom", "incallui", "contacts", "phone")),
        MESSAGES(listOf("messaging", "mms", "messages")),
        CAMERA(listOf("camera", "sec.android.app.camera", "opencamera")),
        BROWSER(listOf("chrome", "sbrowser", "firefox", "brave", "edge", "browser", "opera", "vivaldi")),
        GALLERY(listOf("gallery", "photos", "gallery3d", "simplegallery")),
        MAIL(listOf("gmail", "email", "outlook", "proton", "k9", "thunderbird")),
        CLOCK(listOf("deskclock", "clockpackage", "clock", "alarm")),
        CALCULATOR(listOf("calculator", "popupcalculator", "calc")),
        CALENDAR(listOf("calendar", "ecalendar")),
        FILES(listOf("documentsui", "myfiles", "files")),
        NOTES(listOf("notes", "keep", "samsung.android.app.notes", "obsidian")),
        SETTINGS(listOf("android.settings")),
    }

    private fun detectCategory(pkgOrKey: String): OemCategory? {
        val lower = pkgOrKey.lowercase(Locale.US)
        return OemCategory.entries.firstOrNull { cat -> cat.keywords.any { lower.contains(it) } }
    }

    fun remapTilesForDevice(
        incoming: List<StartTile>,
        installedApps: List<AppEntry>,
        keepPlaceholders: Boolean,
    ): CloneRemapReport {
        val byKey = installedApps.associateBy { it.key }
        val byPkg = installedApps.associateBy { it.packageName }
        val byCategory = HashMap<OemCategory, AppEntry>()
        for (cat in OemCategory.entries) {
            val match = installedApps.firstOrNull { e ->
                cat.keywords.any { kw -> e.packageName.contains(kw, ignoreCase = true) || e.label.equals(kw, ignoreCase = true) }
            }
            if (match != null) byCategory[cat] = match
        }

        var exact = 0
        var remapped = 0
        var ghosts = 0
        var dropped = 0

        fun resolveAppKey(key: AppKey): Pair<AppEntry?, Boolean> {
            byKey[key]?.let { return it to false }
            val pkg = key.value.substringBefore('/').substringBefore("#u")
            byPkg[pkg]?.let { return it to false }
            val cat = detectCategory(pkg)
            if (cat != null) {
                byCategory[cat]?.let { return it to true }
            }
            return null to false
        }

        val out = ArrayList<StartTile>(incoming.size.coerceAtMost(256))
        for (tile in incoming.take(256)) {
            if (tile.kind is TileKind.Widget) {
                dropped++
                continue
            }
            when (val k = tile.kind) {
                is TileKind.App -> {
                    val (resolved, wasRemap) = resolveAppKey(k.appKey)
                    if (resolved != null) {
                        if (wasRemap) remapped++ else exact++
                        out += tile.copy(id = StartLayoutStore.newId(), kind = TileKind.App(resolved.key))
                    } else if (keepPlaceholders) {
                        val pkg = k.appKey.value.substringBefore('/').substringBefore("#u")
                        if (VALID_PACKAGE_REGEX.matches(pkg)) {
                            ghosts++
                            val guessLabel = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                            out += tile.copy(id = StartLayoutStore.newId(), kind = TileKind.InstallPlaceholder(pkg, guessLabel))
                        } else {
                            dropped++
                        }
                    } else {
                        dropped++
                    }
                }
                is TileKind.AppPair -> {
                    val (p1, r1) = resolveAppKey(k.primaryKey)
                    val (p2, r2) = resolveAppKey(k.secondaryKey)
                    if (p1 != null && p2 != null) {
                        if (r1 || r2) remapped++ else exact++
                        out += tile.copy(id = StartLayoutStore.newId(), kind = k.copy(primaryKey = p1.key, secondaryKey = p2.key))
                    } else {
                        dropped++
                    }
                }
                is TileKind.LiveFolder -> {
                    val mappedKids = ArrayList<FolderChild>(k.children.size.coerceAtMost(64))
                    for (child in k.children.take(64)) {
                        val (res, wasRemap) = resolveAppKey(child.appKey)
                        if (res != null) {
                            if (wasRemap) remapped++ else exact++
                            mappedKids += child.copy(id = StartLayoutStore.newId(), appKey = res.key)
                        }
                    }
                    if (mappedKids.isNotEmpty()) {
                        out += tile.copy(id = StartLayoutStore.newId(), kind = k.copy(children = mappedKids))
                    } else {
                        dropped++
                    }
                }
                is TileKind.InstallPlaceholder -> {
                    if (keepPlaceholders && VALID_PACKAGE_REGEX.matches(k.packageName)) {
                        ghosts++
                        out += tile.copy(id = StartLayoutStore.newId())
                    } else {
                        dropped++
                    }
                }
                else -> {
                    exact++
                    out += tile.copy(id = StartLayoutStore.newId())
                }
            }
        }

        return CloneRemapReport(out, exact, remapped, ghosts, dropped)
    }
}

// --- 3. Hardened Ephemeral Wi-Fi LAN QR Cross-Phone Instant Clone Server & Socket Client --------------------------

data class LanCloneSession(
    val shareUrl: String,
    val deepLinkUrl: String,
    val qrMatrix: QrMatrix?,
    val expiresAtMs: Long,
    val servedCount: Int = 0,
)

data class ParsedLanPeer(
    val host: String,
    val port: Int,
    val token: String,
) {
    val displayHostPort: String get() = "$host:$port"
    val baseUrl: String get() = "http://$host:$port/$token"
}

class PhoneLanCloneServer(
    private val wallpaperFile: File,
    private val buildBundleJson: suspend () -> String,
    private val scope: CoroutineScope,
) {
    private val _session = MutableStateFlow<LanCloneSession?>(null)
    val session: StateFlow<LanCloneSession?> = _session.asStateFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private val activeClients = ConcurrentHashMap.newKeySet<Socket>()
    private val activeConnCount = AtomicInteger(0)
    private val perPeerCount = ConcurrentHashMap<String, AtomicInteger>()

    fun start(timeoutMs: Long = 5 * 60_000L): Boolean {
        stop()
        val bindAddr = findLanIpv4Address() ?: return false
        val ip = bindAddr.hostAddress ?: return false
        val sock = runCatching { ServerSocket(0, MAX_CONNECTIONS, bindAddr) }.getOrNull() ?: return false
        val port = sock.localPort
        val tokenBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val token = tokenBytes.joinToString("") { "%02x".format(it) }
        val httpUrl = "http://$ip:$port/$token"
        val deepLink = "metrostart://clone?host=$ip&port=$port&t=$token"
        val qr = QrEncoder.encode(deepLink) ?: QrEncoder.encode(httpUrl)
        val expires = System.currentTimeMillis() + timeoutMs

        serverSocket = sock
        _session.value = LanCloneSession(httpUrl, deepLink, qr, expires, 0)

        serverJob = scope.launch(Dispatchers.IO) {
            val timeoutGuard = launch {
                delay(timeoutMs)
                stop()
            }
            try {
                while (isActive && !sock.isClosed) {
                    val client = runCatching { sock.accept() }.getOrNull() ?: break
                    val peerAddr = client.inetAddress
                    val peerIp = peerAddr?.hostAddress.orEmpty()
                    if (peerAddr == null || !isPrivateLanHost(peerIp)) {
                        runCatching { client.close() }
                        continue
                    }
                    val total = activeConnCount.incrementAndGet()
                    val peerCounter = perPeerCount.computeIfAbsent(peerIp) { AtomicInteger(0) }
                    val peerNow = peerCounter.incrementAndGet()
                    if (total > MAX_CONNECTIONS || peerNow > MAX_PER_PEER) {
                        peerCounter.decrementAndGet()
                        activeConnCount.decrementAndGet()
                        runCatching { client.close() }
                        continue
                    }
                    activeClients.add(client)
                    launch(Dispatchers.IO) {
                        try {
                            handleClient(client, expectedHost = "$ip:$port", expectedToken = token)
                        } catch (_: Exception) {
                            // Never allow remote socket errors to crash the launcher process
                        } finally {
                            activeClients.remove(client)
                            runCatching { client.close() }
                            if (peerCounter.decrementAndGet() <= 0) perPeerCount.remove(peerIp, peerCounter)
                            activeConnCount.decrementAndGet()
                        }
                    }
                }
            } finally {
                timeoutGuard.cancel()
                runCatching { sock.close() }
                if (_session.value?.shareUrl == httpUrl) _session.value = null
            }
        }
        return true
    }

    fun stop() {
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        for (client in activeClients) runCatching { client.close() }
        activeClients.clear()
        perPeerCount.clear()
        activeConnCount.set(0)
        _session.value = null
    }

    private suspend fun handleClient(socket: Socket, expectedHost: String, expectedToken: String) {
        val deadlineMs = System.currentTimeMillis() + MAX_CONN_DURATION_MS
        socket.soTimeout = SOCKET_READ_TIMEOUT_MS
        val input = BufferedInputStream(socket.getInputStream())
        val rawHeader = readHttpHeaderBounded(input, MAX_HEADER_BYTES, deadlineMs) ?: return
        val lines = rawHeader.split("\r\n")
        val reqLine = lines.firstOrNull() ?: return
        val parts = reqLine.split(' ')
        if (parts.size < 2 || parts[0] != "GET") return

        // Strict Host header validation against DNS rebinding
        val hostHeader = lines.drop(1)
            .firstOrNull { it.startsWith("Host:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
            .orEmpty()
        if (hostHeader != expectedHost) return

        val rawPath = parts[1].substringBefore('?')
        val segments = rawPath.trim('/').split('/')
        val tokenSeg = segments.firstOrNull().orEmpty()
        val tokenMatches = MessageDigest.isEqual(
            tokenSeg.toByteArray(Charsets.UTF_8),
            expectedToken.toByteArray(Charsets.UTF_8),
        )
        val out = socket.getOutputStream()

        fun writeHeaders(status: String, contentType: String, contentLength: Long) {
            val hdr = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(contentLength).append("\r\n")
                append("Cache-Control: no-store\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("X-Frame-Options: DENY\r\n")
                append("Referrer-Policy: no-referrer\r\n")
                append("Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.UTF_8)
            out.write(hdr)
        }

        fun writeBytes(status: String, contentType: String, body: ByteArray) {
            writeHeaders(status, contentType, body.size.toLong())
            out.write(body)
            out.flush()
        }

        if (!tokenMatches || segments.size > 2) {
            writeBytes("404 Not Found", "text/plain; charset=utf-8", "Not found".toByteArray(Charsets.UTF_8))
            return
        }

        val leaf = segments.getOrNull(1).orEmpty()
        when (leaf) {
            "" -> {
                val html = """
                    <!doctype html><html><body style="background:#000;color:#fff;font-family:sans-serif;padding:24px;">
                    <h1 style="font-weight:300">metro start clone</h1>
                    <p>Open Metro Start on your other Android phone and paste this link or scan the QR code:</p>
                    <p><a style="color:#1BA1E2" href="/$expectedToken/bundle.json">Download Layout Bundle (JSON)</a></p>
                    </body></html>
                """.trimIndent().toByteArray(Charsets.UTF_8)
                writeBytes("200 OK", "text/html; charset=utf-8", html)
            }
            "bundle.json" -> {
                val json = buildBundleJson().toByteArray(Charsets.UTF_8)
                _session.update { it?.copy(servedCount = it.servedCount + 1) }
                writeBytes("200 OK", "application/json; charset=utf-8", json)
            }
            "wallpaper.jpg" -> {
                if (wallpaperFile.isFile && wallpaperFile.length() in 1..MAX_WALLPAPER_BYTES) {
                    val len = wallpaperFile.length()
                    writeHeaders("200 OK", "image/jpeg", len)
                    FileInputStream(wallpaperFile).use { fis ->
                        val buf = ByteArray(16 * 1024)
                        var remaining = len
                        while (remaining > 0) {
                            if (System.currentTimeMillis() > deadlineMs) throw IOException("Transfer timeout")
                            val read = fis.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            remaining -= read
                        }
                    }
                    out.flush()
                } else {
                    writeBytes("404 Not Found", "text/plain; charset=utf-8", "No wallpaper".toByteArray(Charsets.UTF_8))
                }
            }
            else -> writeBytes("404 Not Found", "text/plain; charset=utf-8", "Not found".toByteArray(Charsets.UTF_8))
        }
    }

    companion object {
        private const val MAX_CONNECTIONS = 8
        private const val MAX_PER_PEER = 3
        private const val MAX_HEADER_BYTES = 8 * 1024
        private const val SOCKET_READ_TIMEOUT_MS = 4_000
        private const val MAX_CONN_DURATION_MS = 10_000L
        private const val MAX_BUNDLE_BYTES = 512 * 1024
        private const val MAX_WALLPAPER_BYTES = 8 * 1024 * 1024L
        private val TOKEN_REGEX = Regex("""^[0-9a-fA-F]{32}$""")
        private val PATH_TOKEN_REGEX = Regex("""^/([0-9a-fA-F]{32})(?:/bundle\.json)?/?$""")

        fun findLanIpv4Address(): Inet4Address? = runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            val candidates = ArrayList<Inet4Address>()
            while (ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val name = ni.name.lowercase(Locale.US)
                if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet")) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress && a.isSiteLocalAddress) {
                        candidates += a
                    }
                }
            }
            candidates.firstOrNull {
                val h = it.hostAddress.orEmpty()
                h.startsWith("192.168.") || h.startsWith("10.") || h.startsWith("172.")
            } ?: candidates.firstOrNull()
        }.getOrNull()

        fun findLanIpv4(): String? = findLanIpv4Address()?.hostAddress

        /**
         * Strictly parses either `metrostart://clone?host=..&port=..&t=..` or `http://ip:port/<32-hex-token>`
         * rejecting public IPs, leading-zero octets, userinfo, arbitrary paths, queries, and fragments.
         */
        fun parseLanPeer(rawInput: String): ParsedLanPeer? {
            val s = rawInput.trim()
            if (s.isEmpty() || s.length > 256) return null
            val uri = runCatching { URI(s) }.getOrNull() ?: return null
            return when (uri.scheme?.lowercase(Locale.US)) {
                "metrostart" -> {
                    if (uri.host != "clone" || uri.userInfo != null || uri.fragment != null) return null
                    val query = uri.rawQuery ?: return null
                    val params = query.split('&').mapNotNull { kv ->
                        val i = kv.indexOf('=')
                        if (i <= 0) null else kv.substring(0, i) to kv.substring(i + 1)
                    }.toMap()
                    val host = params["host"]?.takeIf { isPrivateLanHost(it) } ?: return null
                    val port = params["port"]?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: return null
                    val token = params["t"]?.takeIf { TOKEN_REGEX.matches(it) } ?: return null
                    ParsedLanPeer(host, port, token)
                }
                "http" -> {
                    if (uri.userInfo != null || uri.rawQuery != null || uri.fragment != null) return null
                    val host = uri.host?.takeIf { isPrivateLanHost(it) } ?: return null
                    val port = uri.port.takeIf { it in 1024..65535 } ?: return null
                    val path = uri.rawPath ?: return null
                    val token = PATH_TOKEN_REGEX.matchEntire(path)?.groupValues?.getOrNull(1) ?: return null
                    ParsedLanPeer(host, port, token)
                }
                else -> null
            }
        }

        fun normalizeBaseUrl(rawInput: String): String? = parseLanPeer(rawInput)?.baseUrl

        internal fun isPrivateLanHost(host: String): Boolean {
            val parts = host.split('.')
            if (parts.size != 4) return false
            val nums = IntArray(4)
            for (i in 0 until 4) {
                val p = parts[i]
                if (p.isEmpty() || (p.length > 1 && p.startsWith('0'))) return false
                val v = p.toIntOrNull() ?: return false
                if (v !in 0..255) return false
                nums[i] = v
            }
            return nums[0] == 10 ||
                (nums[0] == 192 && nums[1] == 168) ||
                (nums[0] == 172 && nums[1] in 16..31)
        }

        /**
         * Fetches layout bundle (and validated, re-encoded wallpaper JPEG) strictly from a verified RFC 1918 peer
         * over a direct local TCP socket so `network_security_config` can keep `cleartextTrafficPermitted="false"`
         * globally across the entire app!
         */
        suspend fun fetchFromPeer(
            context: Context,
            rawLink: String,
            targetWallpaperFile: File,
        ): Pair<JSONObject, Boolean>? = withContext(Dispatchers.IO) {
            val peer = parseLanPeer(rawLink) ?: return@withContext null
            val bundleRaw = localLanHttpGet(peer, "/${peer.token}/bundle.json", MAX_BUNDLE_BYTES)
                ?: return@withContext null
            val json = runCatching { JSONObject(String(bundleRaw, Charsets.UTF_8)) }.getOrNull()
                ?: return@withContext null

            var gotWallpaper = false
            val wpBytes = localLanHttpGet(peer, "/${peer.token}/wallpaper.jpg", MAX_WALLPAPER_BYTES.toInt())
            if (wpBytes != null && wpBytes.size > 100) {
                val staging = File(context.cacheDir, "lan_clone_wp_${System.nanoTime()}.tmp")
                try {
                    staging.writeBytes(wpBytes)
                    // Decode, bound <= 2560x2560, and re-encode as valid JPEG via ImageImporter (prevents OOM bombs!)
                    gotWallpaper = ImageImporter.importJpeg(
                        context = context,
                        uri = Uri.fromFile(staging),
                        dest = targetWallpaperFile,
                        maxWidth = 2560,
                        maxHeight = 2560,
                    )
                } finally {
                    runCatching { staging.delete() }
                }
            }
            json to gotWallpaper
        }

        private fun localLanHttpGet(peer: ParsedLanPeer, path: String, maxBytes: Int): ByteArray? = runCatching {
            val addr = InetAddress.getByName(peer.host)
            Socket().use { sock ->
                sock.connect(InetSocketAddress(addr, peer.port), 4_000)
                sock.soTimeout = 6_000
                val req = buildString {
                    append("GET ").append(path).append(" HTTP/1.1\r\n")
                    append("Host: ").append(peer.host).append(':').append(peer.port).append("\r\n")
                    append("Connection: close\r\n\r\n")
                }.toByteArray(Charsets.UTF_8)
                sock.getOutputStream().write(req)
                sock.getOutputStream().flush()

                val input = BufferedInputStream(sock.getInputStream())
                val deadline = System.currentTimeMillis() + MAX_CONN_DURATION_MS
                val headerBlock = readHttpHeaderBounded(input, MAX_HEADER_BYTES, deadline) ?: return@runCatching null
                val lines = headerBlock.split("\r\n")
                val statusLine = lines.firstOrNull().orEmpty()
                if (!statusLine.startsWith("HTTP/1.") || !statusLine.contains(" 200 ")) return@runCatching null

                val contentLen = lines.drop(1)
                    .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.toIntOrNull()
                if (contentLen != null && (contentLen < 0 || contentLen > maxBytes)) return@runCatching null

                val out = ByteArrayOutputStream(contentLen?.coerceAtMost(65536) ?: 4096)
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    if (System.currentTimeMillis() > deadline) return@runCatching null
                    val maxRead = if (contentLen != null) minOf(buf.size, contentLen - total) else buf.size
                    if (maxRead <= 0) break
                    val n = input.read(buf, 0, maxRead)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return@runCatching null
                    out.write(buf, 0, n)
                }
                if (contentLen != null && total != contentLen) return@runCatching null
                out.toByteArray()
            }
        }.getOrNull()

        private fun readHttpHeaderBounded(input: BufferedInputStream, maxBytes: Int, deadlineMs: Long): String? {
            val buf = ByteArrayOutputStream(512)
            var state = 0 // tracks \r\n\r\n
            while (buf.size() < maxBytes) {
                if (System.currentTimeMillis() > deadlineMs) return null
                val b = input.read()
                if (b < 0) return null
                buf.write(b)
                state = when {
                    b == '\r'.code && (state == 0 || state == 2) -> state + 1
                    b == '\n'.code && (state == 1 || state == 3) -> state + 1
                    b == '\r'.code -> 1
                    else -> 0
                }
                if (state == 4) return String(buf.toByteArray(), Charsets.UTF_8).trimEnd('\r', '\n')
            }
            return null
        }
    }
}
