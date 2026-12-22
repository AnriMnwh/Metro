package app.metro.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitcherModelTest {
    private val hades = AppEntry(
        key = AppKey("com.supergiant.hades/.Main"),
        packageName = "com.supergiant.hades",
        label = "Hades",
        isSystem = false,
        isGame = true,
        firstInstallTime = 1L,
        lastUpdateTime = 1L,
    )
    private val dolphin = AppEntry(
        key = AppKey("org.dolphinemu.dolphinemu/.Main"),
        packageName = "org.dolphinemu.dolphinemu",
        label = "Dolphin",
        isSystem = false,
        isGame = true,
        firstInstallTime = 2L,
        lastUpdateTime = 2L,
    )
    private val metroidRom = AppEntry(
        key = AppKey("rom:gc/Metroid Prime.rvz"),
        packageName = "",
        label = "Metroid Prime",
        isSystem = false,
        isGame = true,
        firstInstallTime = 3L,
        lastUpdateTime = 3L,
        rom = RomRef("gc", 1_400_000_000L, "org.dolphinemu.dolphinemu"),
    )
    private val windWakerRom = AppEntry(
        key = AppKey("rom:gc/Wind Waker.rvz"),
        packageName = "",
        label = "Wind Waker",
        isSystem = false,
        isGame = true,
        firstInstallTime = 4L,
        lastUpdateTime = 4L,
        rom = RomRef("gc", 1_300_000_000L, "org.dolphinemu.dolphinemu"),
    )
    private val spotify = AppEntry(
        key = AppKey("com.spotify.music/.Main"),
        packageName = "com.spotify.music",
        label = "Spotify",
        isSystem = false,
        isGame = false,
        firstInstallTime = 5L,
        lastUpdateTime = 5L,
    )
    private val discord = AppEntry(
        key = AppKey("com.discord/.Main"),
        packageName = "com.discord",
        label = "Discord",
        isSystem = false,
        isGame = false,
        firstInstallTime = 6L,
        lastUpdateTime = 6L,
    )
    private val systemSettings = AppEntry(
        key = AppKey("com.android.settings/.Settings"),
        packageName = "com.android.settings",
        label = "Settings",
        isSystem = true,
        isGame = false,
        firstInstallTime = 7L,
        lastUpdateTime = 7L,
    )

    private val allApps = listOf(hades, dolphin, metroidRom, windWakerRom, spotify, discord, systemSettings)

    @Test
    fun `active session comes first and deduplicates usage and library recents`() {
        val cards = buildSwitcherCards(
            apps = allApps,
            usageRecents = listOf(
                RecentAppRecord("com.spotify.music", 2_000L, "Spotify"),
                RecentAppRecord("com.supergiant.hades", 3_000L, "Hades"),
                RecentAppRecord("com.discord", 1_000L, "Discord"),
            ),
            libraryRecents = listOf(hades.key, spotify.key, windWakerRom.key),
            activeSession = ForegroundSession("com.supergiant.hades", "Hades", 2_500L),
            excludedPackages = setOf("app.metro.launcher"),
        )

        assertEquals(listOf(hades.key.value, spotify.key.value, discord.key.value, windWakerRom.key.value), cards.map { it.id })
        assertTrue(cards[0].isActive)
        assertEquals("PLAYING NOW", cards[0].badge)
        assertEquals(2_500L, cards[0].activeSinceMs)
        assertTrue(cards[0].canClose)
        assertFalse(cards[1].isActive)
        assertEquals("APP", cards[1].badge)
        assertEquals("GC ROM", cards[3].badge)
        // Non-running ROM from launch history must not offer Close app.
        assertFalse(cards[3].canClose)
    }

    @Test
    fun `non-game active session uses ACTIVE NOW badge and system apps are not closeable`() {
        val cards = buildSwitcherCards(
            apps = allApps,
            usageRecents = listOf(RecentAppRecord("com.android.settings", 1_000L, "Settings")),
            libraryRecents = emptyList(),
            activeSession = ForegroundSession("com.spotify.music", "Spotify", 2_000L),
        )

        assertEquals("ACTIVE NOW", cards[0].badge)
        assertTrue(cards[0].canClose)
        assertEquals("Settings", cards[1].label)
        assertFalse(cards[1].canClose)
    }

    @Test
    fun `running emulator resolves to ROM title and art without duplicating emulator`() {
        val running = mapOf(
            "org.dolphinemu.dolphinemu" to RunningRom(metroidRom.key, "Metroid Prime"),
        )
        val cards = buildSwitcherCards(
            apps = allApps,
            usageRecents = listOf(
                RecentAppRecord("org.dolphinemu.dolphinemu", 5_000L, "Dolphin"),
                RecentAppRecord("com.spotify.music", 4_000L, "Spotify"),
            ),
            libraryRecents = listOf(metroidRom.key, dolphin.key, windWakerRom.key),
            runningRoms = running,
        )

        assertEquals(listOf(metroidRom.key.value, spotify.key.value, windWakerRom.key.value), cards.map { it.id })
        assertEquals("Metroid Prime", cards[0].label)
        assertEquals("org.dolphinemu.dolphinemu", cards[0].packageName)
        assertEquals("GC ROM", cards[0].badge)
        assertEquals(metroidRom, cards[0].entry)
        assertTrue(cards[0].canClose)
        // Wind Waker shares Dolphin's package but is NOT running — must not allow closing Dolphin!
        assertFalse(cards[2].canClose)
    }

    @Test
    fun `hidden running ROM does not leak bare emulator and removedPackages suppresses closed ROM emulator`() {
        val running = mapOf(
            "org.dolphinemu.dolphinemu" to RunningRom(metroidRom.key, "Metroid Prime"),
        )
        val hiddenCards = buildSwitcherCards(
            apps = allApps,
            usageRecents = listOf(RecentAppRecord("org.dolphinemu.dolphinemu", 5_000L, "Dolphin")),
            libraryRecents = listOf(dolphin.key, spotify.key),
            runningRoms = running,
            hidden = setOf(metroidRom.key),
        )
        assertEquals(listOf(spotify.key.value), hiddenCards.map { it.id })

        val afterClose = buildSwitcherCards(
            apps = allApps,
            usageRecents = listOf(RecentAppRecord("org.dolphinemu.dolphinemu", 5_000L, "Dolphin")),
            libraryRecents = listOf(metroidRom.key, dolphin.key, spotify.key),
            removedPackages = setOf("org.dolphinemu.dolphinemu"),
        )
        assertEquals(listOf(spotify.key.value), afterClose.map { it.id })
    }

    @Test
    fun `biometric locked apps are marked in launcher and hidden when non-active in-game`() {
        val launcherCards = buildSwitcherCards(
            apps = allApps,
            usageRecents = listOf(
                RecentAppRecord("com.discord", 5_000L, "Discord"),
                RecentAppRecord("com.spotify.music", 4_000L, "Spotify"),
            ),
            libraryRecents = listOf(hades.key),
            lockedPackages = setOf("com.discord"),
            hideLockedNonActive = false,
        )
        assertEquals(listOf(discord.key.value, spotify.key.value, hades.key.value), launcherCards.map { it.id })
        assertTrue(launcherCards[0].isLocked)
        assertFalse(launcherCards[1].isLocked)

        val inGameCards = buildSwitcherCards(
            apps = allApps,
            usageRecents = listOf(
                RecentAppRecord("com.discord", 5_000L, "Discord"),
                RecentAppRecord("com.spotify.music", 4_000L, "Spotify"),
            ),
            libraryRecents = listOf(hades.key),
            activeSession = ForegroundSession("com.supergiant.hades", "Hades", 6_000L),
            lockedPackages = setOf("com.discord"),
            hideLockedNonActive = true,
        )
        assertEquals(listOf(hades.key.value, spotify.key.value), inGameCards.map { it.id })
    }

    @Test
    fun `falls back to Metro library recents when usage access is unavailable and honors maxItems`() {
        val cards = buildSwitcherCards(
            apps = allApps,
            usageRecents = emptyList(),
            libraryRecents = listOf(hades.key, metroidRom.key, spotify.key),
        )
        assertEquals(listOf("Hades", "Metroid Prime", "Spotify"), cards.map { it.label })
        assertEquals(listOf("GAME", "GC ROM", "APP"), cards.map { it.badge })

        assertTrue(buildSwitcherCards(allApps, emptyList(), listOf(hades.key), maxItems = 0).isEmpty())
        assertEquals(2, buildSwitcherCards(allApps, emptyList(), listOf(hades.key, spotify.key, discord.key), maxItems = 2).size)
    }

    @Test
    fun `filters hidden apps, excluded packages, and removed ids while keeping unindexed usage apps`() {
        val cards = buildSwitcherCards(
            apps = allApps,
            usageRecents = listOf(
                RecentAppRecord("app.metro.launcher", 9_000L, "Metro"),
                RecentAppRecord("com.spotify.music", 8_000L, "Spotify"),
                RecentAppRecord("com.discord", 7_000L, "Discord"),
                RecentAppRecord("com.example.sideload", 6_000L, "Sideloaded Tool"),
            ),
            libraryRecents = listOf(hades.key, spotify.key),
            hidden = setOf(spotify.key),
            excludedPackages = setOf("app.metro.launcher"),
            removedIds = setOf(discord.key.value),
        )

        assertEquals(listOf("com.example.sideload", hades.key.value), cards.map { it.id })
        assertNull(cards[0].entry)
        assertEquals("Sideloaded Tool", cards[0].label)
        assertEquals("APP", cards[0].badge)
    }

    @Test
    fun `effectiveSwitcherTrigger avoids exact and subset-superset conflicts with GuideTrigger`() {
        assertEquals(SwitcherTrigger.SELECT_START, LauncherPrefs().effectiveSwitcherTrigger(isRp6 = true))
        assertEquals(SwitcherTrigger.SELECT_START, LauncherPrefs().effectiveSwitcherTrigger(isRp6 = false))
        // Exact collision falls back cleanly.
        assertEquals(
            SwitcherTrigger.L1_R1,
            LauncherPrefs(guideTrigger = GuideTrigger.SELECT_START).effectiveSwitcherTrigger(isRp6 = false),
        )
        // Subset/superset collision: Guide = L1+R1+Select conflicts with Switcher = L1+R1!
        assertTrue(triggersConflict(GuideTrigger.L1_R1_SELECT.keys, SwitcherTrigger.L1_R1.keys))
        assertEquals(
            SwitcherTrigger.SELECT_START,
            LauncherPrefs(
                guideTrigger = GuideTrigger.L1_R1_SELECT,
                switcherTrigger = SwitcherTrigger.L1_R1,
            ).effectiveSwitcherTrigger(isRp6 = false),
        )
        // M2 is gated to RP6 and avoided when RP6's default GuideTrigger is already M2.
        assertEquals(
            SwitcherTrigger.SELECT_START,
            LauncherPrefs(switcherTrigger = SwitcherTrigger.M2).effectiveSwitcherTrigger(isRp6 = true),
        )
        assertEquals(
            SwitcherTrigger.M2,
            LauncherPrefs(
                guideTrigger = GuideTrigger.L3_R3,
                switcherTrigger = SwitcherTrigger.M2,
            ).effectiveSwitcherTrigger(isRp6 = true),
        )
        assertEquals(
            SwitcherTrigger.SELECT_START,
            LauncherPrefs(
                guideTrigger = GuideTrigger.L3_R3,
                switcherTrigger = SwitcherTrigger.M2,
            ).effectiveSwitcherTrigger(isRp6 = false),
        )
        // Explicit OFF stays OFF with empty key set.
        val off = LauncherPrefs(switcherTrigger = SwitcherTrigger.OFF).effectiveSwitcherTrigger(isRp6 = true)
        assertEquals(SwitcherTrigger.OFF, off)
        assertTrue(off.keys.isEmpty())
    }

    @Test
    fun `relative time and playtime format in uppercase Metro style`() {
        val now = 1_700_000_000_000L
        assertEquals("RECENT", switcherRelativeTime(now, 0L))
        assertEquals("RECENT", switcherRelativeTime(now, -5_000L))
        assertEquals("JUST NOW", switcherRelativeTime(now, now + 10_000L))
        assertEquals("JUST NOW", switcherRelativeTime(now, now - 20_000L))
        assertEquals("18 MIN AGO", switcherRelativeTime(now, now - 18 * 60_000L))
        assertEquals("2 H AGO", switcherRelativeTime(now, now - 2 * 3_600_000L))
        assertEquals("3 D AGO", switcherRelativeTime(now, now - 3 * 86_400_000L))

        assertEquals("PLAYING FOR 0 MIN", switcherPlaytime(0L))
        assertEquals("PLAYING FOR 45 MIN", switcherPlaytime(45 * 60_000L))
        assertEquals("PLAYING FOR 2 H", switcherPlaytime(120 * 60_000L))
        assertEquals("PLAYING FOR 1 H 12 MIN", switcherPlaytime(72 * 60_000L))
    }
}
