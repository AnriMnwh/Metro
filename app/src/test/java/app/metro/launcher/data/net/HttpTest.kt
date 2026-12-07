package app.metro.launcher.data.net

import app.metro.core.io.Http
import app.metro.core.io.HttpResult
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HttpTest {
    private lateinit var server: HttpServer
    private val pool = Executors.newCachedThreadPool()
    private val http = Http(allowLoopbackHttp = true)

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = pool
        server.start()
    }

    @After
    fun stop() {
        server.stop(0)
        pool.shutdownNow()
    }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    private fun route(path: String, handler: (HttpExchange) -> Unit) {
        server.createContext(path) { ex ->
            try {
                handler(ex)
            } catch (_: IOException) {
                // The client went away; expected in the cap and cancel tests.
            } finally {
                ex.close()
            }
        }
    }

    /** Bug: a body over the cap is read fully into memory (an endless stream would never return). */
    @Test(timeout = 20_000)
    fun bodyOverTheCapIsRefusedAfterAtMostCapPlusOneBytes() = runBlocking {
        val cap = 1024
        route("/declared") { ex ->
            ex.sendResponseHeaders(200, 50L * 1024 * 1024) // declares 50 MB, sends nothing
        }
        route("/endless") { ex ->
            ex.sendResponseHeaders(200, 0) // chunked, no length
            val chunk = ByteArray(64 * 1024)
            ex.responseBody.use { out -> while (true) out.write(chunk) }
        }
        route("/exact") { ex ->
            val body = ByteArray(cap) { it.toByte() }
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { it.write(body) }
        }
        assertSame(HttpResult.TooLarge, http.get(url("/declared"), cap))
        assertSame(HttpResult.TooLarge, http.get(url("/endless"), cap))
        val exact = http.get(url("/exact"), cap)
        assertTrue("a body of exactly the cap is accepted", exact is HttpResult.Ok)
        assertArrayEquals(ByteArray(cap) { it.toByte() }, (exact as HttpResult.Ok).body)
    }

    /** Bug: an ETag/Last-Modified 304 is treated as an empty feed instead of "keep the cache". */
    @Test(timeout = 20_000)
    fun conditionalGetReturnsNotModifiedAndSendsBothValidators() = runBlocking {
        val seenEtag = AtomicReference<String?>()
        val seenSince = AtomicReference<String?>()
        route("/feed") { ex ->
            val inm = ex.requestHeaders.getFirst("If-None-Match")
            val ims = ex.requestHeaders.getFirst("If-Modified-Since")
            if (inm != null) {
                seenEtag.set(inm)
                seenSince.set(ims)
                ex.sendResponseHeaders(304, -1)
            } else {
                ex.responseHeaders.add("ETag", "\"v1\"")
                ex.responseHeaders.add("Last-Modified", "Wed, 02 Dec 2026 08:00:00 GMT")
                val body = "<rss/>".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
        }
        val first = http.get(url("/feed"), 1 shl 20)
        first as HttpResult.Ok
        assertEquals("\"v1\"", first.etag)
        assertEquals("Wed, 02 Dec 2026 08:00:00 GMT", first.lastModified)
        assertNull(seenEtag.get())

        val second = http.get(url("/feed"), 1 shl 20, etag = first.etag, lastModified = first.lastModified)
        assertSame(HttpResult.NotModified, second)
        assertEquals("\"v1\"", seenEtag.get())
        assertEquals("Wed, 02 Dec 2026 08:00:00 GMT", seenSince.get())
    }

    /** Bug: a cached ETag with non-ASCII/control characters makes setRequestProperty throw and crashes the pane. */
    @Test(timeout = 20_000)
    fun aCorruptCachedValidatorIsDroppedInsteadOfThrowing() = runBlocking {
        val seenEtag = AtomicReference<String?>("unset")
        route("/feed") { ex ->
            seenEtag.set(ex.requestHeaders.getFirst("If-None-Match"))
            val body = "<rss/>".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        val result = http.get(url("/feed"), 1 shl 20, etag = "\"caf\u00e9\nv1\"", lastModified = "Wed,\u0000 02 Dec")
        assertTrue("got $result", result is HttpResult.Ok)
        assertNull(seenEtag.get())
    }

    /** Bug: leaving the pane leaves a stalled socket open until the 10 s read timeout. */
    @Test(timeout = 20_000)
    fun cancellingTheCallerAbortsABlockedRead() = runBlocking {
        val responding = CountDownLatch(1)
        val hold = CountDownLatch(1)
        route("/stall") { ex ->
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.write(ByteArray(16))
            ex.responseBody.flush()
            responding.countDown()
            hold.await(30, TimeUnit.SECONDS)
        }
        val job = launch(Dispatchers.Default) { http.get(url("/stall"), 1 shl 20) }
        assertTrue(responding.await(5, TimeUnit.SECONDS))
        delay(300) // the client is now blocked reading the body
        val t0 = System.nanoTime()
        job.cancelAndJoin()
        val ms = (System.nanoTime() - t0) / 1_000_000
        hold.countDown()
        assertTrue("cancel took $ms ms", ms < 2_000)
    }

    @Test(timeout = 20_000)
    fun redirectsAreControlledAndStripAuthorization() = runBlocking {
        val seenAuth = AtomicReference<String?>("unset")
        route("/start") { ex ->
            ex.responseHeaders.add("Location", "/dest")
            ex.sendResponseHeaders(302, -1)
        }
        route("/dest") { ex ->
            seenAuth.set(ex.requestHeaders.getFirst("Authorization"))
            val body = "ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        assertEquals(
            HttpResult.Status(302),
            http.get(url("/start"), 1024, headers = mapOf("Authorization" to "Bearer secret"), followRedirects = false),
        )
        val redirected = http.get(url("/start"), 1024, headers = mapOf("Authorization" to "Bearer secret"), followRedirects = true)
        assertTrue(redirected is HttpResult.Ok)
        assertNull(seenAuth.get())
    }

    @Test
    fun ssrfRejectsPrivateAndLocalAddresses() {
        assertFalse(Http.isPublicAddress(InetAddress.getByName("127.0.0.1")))
        assertFalse(Http.isPublicAddress(InetAddress.getByName("10.0.0.1")))
        assertFalse(Http.isPublicAddress(InetAddress.getByName("172.16.0.1")))
        assertFalse(Http.isPublicAddress(InetAddress.getByName("192.168.1.1")))
        assertFalse(Http.isPublicAddress(InetAddress.getByName("169.254.169.254")))
        assertFalse(Http.isPublicAddress(InetAddress.getByName("100.64.0.1")))
        assertFalse(Http.isPublicAddress(InetAddress.getByName("::1")))
        assertFalse(Http.isPublicAddress(InetAddress.getByName("fc00::1")))
        assertTrue(Http.isPublicAddress(InetAddress.getByName("93.184.216.34")))
    }
}
