package app.metro.launcher.unified

import androidx.compose.ui.unit.dp
import app.metro.core.system.MetroExperienceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedModeTest {

    @Test
    fun unifiedPrefsDefaults_enableInstantHybridSwitchAndAutoSync() {
        val prefs = UnifiedPrefs()
        assertEquals(MetroExperienceMode.HYBRID_AUTO, prefs.experienceMode)
        assertTrue(prefs.hybridInstantSwitch)
        assertTrue(prefs.syncThemeAndWeather)
        assertTrue(prefs.handheldLiveTilesEnabled)
    }

    @Test
    fun webBookmarks_parsesPipeSeparatedLinesAndSkipsInvalid() {
        val prefs = UnifiedPrefs(
            handheldWebBookmarksRaw = """
                Cloud Games|https://cloud.example.com/play
                malformed_line_without_pipe
                |https://missing-title.example
                Evil Script|javascript:alert(1)
                Evil Intent|intent://foo#Intent;end
                Evil UserInfo|https://evil@good.com/path
                Web Portal|https://portal.example.com
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                HandheldWebBookmark("Cloud Games", "https://cloud.example.com/play"),
                HandheldWebBookmark("Web Portal", "https://portal.example.com"),
            ),
            prefs.webBookmarks(),
        )
    }

    @Test
    fun handheldLiveColumnWidth_collapsesToZeroWhenDisabledOrEmpty() {
        assertEquals(0.dp, handheldLiveColumnWidth(null))
        assertEquals(0.dp, handheldLiveColumnWidth(UnifiedPrefs(handheldLiveTilesEnabled = false)))
        assertEquals(
            0.dp,
            handheldLiveColumnWidth(
                UnifiedPrefs(
                    handheldLiveTilesEnabled = true,
                    handheldShowMusicTile = false,
                    handheldShowWeatherTile = false,
                    handheldShowClockBatteryTile = false,
                    handheldShowCapturesTile = false,
                    handheldShowPhoneSwitchTile = false,
                    handheldWebBookmarksRaw = "",
                ),
            ),
        )
        assertTrue(
            handheldLiveColumnWidth(
                UnifiedPrefs(
                    handheldLiveTilesEnabled = true,
                    handheldShowMusicTile = false,
                    handheldShowWeatherTile = false,
                    handheldShowClockBatteryTile = false,
                    handheldShowCapturesTile = false,
                    handheldShowPhoneSwitchTile = true,
                    handheldWebBookmarksRaw = "",
                ),
            ) > 0.dp,
        )
        assertTrue(handheldLiveColumnWidth(UnifiedPrefs()) > 0.dp)
        val withWeb = handheldLiveColumnWidth(UnifiedPrefs(handheldWebBookmarksRaw = "Cloud|https://cloud.example.com/play"))
        assertTrue(withWeb > handheldLiveColumnWidth(UnifiedPrefs()))
    }

    @Test
    fun webBookmarkAddRemove_validatesAutoPrefixesAndCapsAtThree() {
        var prefs = UnifiedPrefs()
        // Auto-prefixes https:// and falls back to host when title is blank; strips pipes
        prefs = prefs.withAddedBookmark("My | Portal", "portal.example.com")!!
        assertEquals(listOf(HandheldWebBookmark("My   Portal", "https://portal.example.com")), prefs.webBookmarks())

        prefs = prefs.withAddedBookmark("", "https://www.news.example.org/home")!!
        assertEquals("news.example.org", prefs.webBookmarks()[1].title)

        // Rejects duplicate and unsafe schemes
        assertEquals(null, prefs.withAddedBookmark("Dup", "https://portal.example.com"))
        assertEquals(null, prefs.withAddedBookmark("Bad", "javascript:alert(1)"))

        // Caps at 3
        prefs = prefs.withAddedBookmark("Third", "https://three.example.com")!!
        assertEquals(3, prefs.webBookmarks().size)
        assertEquals(null, prefs.withAddedBookmark("Fourth", "https://four.example.com"))

        // Removes cleanly
        val removed = prefs.withRemovedBookmark("https://portal.example.com")
        assertEquals(2, removed.webBookmarks().size)
        assertTrue(removed.webBookmarks().none { it.url == "https://portal.example.com" })
    }

    @Test
    fun parseHexAccentOrNull_parsesValidAndRejectsInvalid() {
        assertEquals(0xFF1BA1E2.toInt(), UnifiedPrefs.parseHexAccentOrNull("#1BA1E2"))
        assertEquals(0xFF00B294.toInt(), UnifiedPrefs.parseHexAccentOrNull("00b294"))
        assertEquals(null, UnifiedPrefs.parseHexAccentOrNull("#12345"))
        assertEquals(null, UnifiedPrefs.parseHexAccentOrNull("#GGGGGG"))
    }
}
