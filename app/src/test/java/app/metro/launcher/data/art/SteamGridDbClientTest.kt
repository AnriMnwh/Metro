package app.metro.launcher.data.art

import app.metro.launcher.core.ArtResult
import app.metro.launcher.core.ArtShape
import app.metro.launcher.data.net.Http
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SteamGridDbClientTest {
    private lateinit var server: HttpServer
    private val requests: MutableList<HttpExchange> = Collections.synchronizedList(mutableListOf())
    private val auth: MutableList<String?> = Collections.synchronizedList(mutableListOf())

    /** Status and body for each request path (query excluded). */
    @Volatile private var respond: (path: String) -> Pair<Int, String> = { 404 to "" }

    private val key = "a".repeat(32)

    private fun client() = SteamGridDbClient(Http(allowLoopbackHttp = true), "http://127.0.0.1:${server.address.port}/api/v2")

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { ex ->
            requests += ex
            auth += ex.requestHeaders.getFirst("Authorization")
            val (code, body) = respond(ex.requestURI.rawPath)
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    /** Bug: a refused key looks like "no art" (and would be negative-cached), and is retried for every game. */
    @Test fun badKeyIsReportedAndStopsTheSession() = runBlocking {
        respond = { 401 to """{"success":false,"errors":["Invalid key"]}""" }
        val c = client()
        assertEquals(ArtResult.BadKey, c.find(key, "Celeste", ArtShape.WIDE))
        assertEquals(ArtResult.BadKey, c.find(key, "Hades", ArtShape.SQUARE))
        assertEquals(ArtResult.BadKey, c.grids(key, 7, ArtShape.HERO))
        assertEquals(1, requests.size)
        assertEquals("Bearer $key", auth.single())
    }

    /** Bug: a wrong `dimensions` value is sent for a shape, so tiles get art of the wrong aspect. */
    @Test fun eachShapeAsksForItsDimensions() = runBlocking {
        respond = { path ->
            when {
                path.startsWith("/api/v2/search/autocomplete/") ->
                    200 to """{"success":true,"data":[{"id":5,"name":"Celeste 64"},{"id":7,"name":"Celeste"}]}"""
                path == "/api/v2/grids/game/7" ->
                    200 to """{"success":true,"data":[{"id":11,"url":"https://cdn/x.png","thumb":"https://cdn/t.png","width":920,"height":430,"score":3}]}"""
                else -> 404 to ""
            }
        }
        val c = client()
        for (shape in ArtShape.entries) {
            requests.clear()
            val result = c.find(key, "Celeste", shape)
            assertTrue("$shape: $result", result is ArtResult.Ok)
            assertEquals(11L, (result as ArtResult.Ok).choices.single().id)
            val grid = requests.single { it.requestURI.rawPath == "/api/v2/grids/game/7" }
            val query = grid.requestURI.rawQuery.split('&').associate {
                val (k, v) = it.split('=', limit = 2)
                k to URLDecoder.decode(v, "UTF-8")
            }
            assertEquals(shape.toString(), shape.dimensions, query["dimensions"])
            assertEquals("static", query["types"])
        }
    }
}
