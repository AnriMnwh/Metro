package app.metro.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContentRulesTest {
    private fun src(url: String, title: String = "Feed") = ContentSource("id", SourceKind.RSS, title, url)

    /** Bug: cache refetched before 1 h, or never again after a clock rollback. */
    @Test fun staleness() {
        val now = 10_000_000_000L
        val cases = listOf(
            0L to true,
            now - (CONTENT_STALE_MS - 1) to false,
            now - CONTENT_STALE_MS to true,
            now + 60_000 to true,
        )
        for ((fetched, stale) in cases) assertEquals("fetched=$fetched", stale, isStale(fetched, now))
    }

    /** Bug: an http:// or oversize feed accepted from the phone. */
    @Test fun sourceValidation() {
        val cases = listOf(
            src("https://example.com/feed") to true,
            src("http://example.com/feed") to false,
            src("https:///feed") to false,
            src("not a url") to false,
            src("https://example.com/" + "a".repeat(2048)) to false,
            src("https://example.com/feed", title = " ") to false,
            src("https://example.com/feed", title = "t".repeat(81)) to false,
            src("https://example.com/feed", title = "t".repeat(80)) to true,
        )
        for ((s, ok) in cases) assertEquals(s.url.take(40) + "/" + s.title.length, ok, validateSource(s))
    }

    /** Bug: an emulator shown as "update" when the tag equals the installed version; a fuzzy art match; a bad key accepted. */
    @Test fun emulatorAndArtRules() {
        fun r(tag: String, at: Long) = EmuRelease(tag, at, "https://x")
        assertEquals(false, emuUpdate(" V1.2.3 ", 100, r("v1.2.3", 200)))
        assertEquals(false, emuUpdate("1.2", 100, r("1.3", 100)))
        assertEquals(true, emuUpdate("1.2", 100, r("1.3", 101)))
        assertEquals(true, emuUpdate(null, 100, r("1.3", 101)))

        val results = listOf(1L to "Celeste 64", 2L to "Celeste", 3L to "CELESTE: Remix")
        assertEquals(2L, bestMatch("celeste!", results))
        assertNull(bestMatch("Cele", results))
        assertNull(bestMatch("Hades", results))

        assertEquals(true, sgdbKeyValid("a".repeat(32)))
        assertEquals(false, sgdbKeyValid("a".repeat(15)))
        assertEquals(false, sgdbKeyValid("a".repeat(31) + " "))
    }
}
