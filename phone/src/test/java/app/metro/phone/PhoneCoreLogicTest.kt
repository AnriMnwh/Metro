package app.metro.phone

import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.core.model.MetroNotification
import app.metro.core.system.CoreNotificationMapper
import app.metro.phone.data.BriefingEngine
import app.metro.phone.data.CalendarAgendaItem
import app.metro.phone.data.ContextualNextUpEngine
import app.metro.phone.data.LocalStartArchitect
import app.metro.phone.data.StartLayoutStore
import app.metro.phone.data.WeatherCondition
import app.metro.phone.data.WeatherSnapshot
import app.metro.phone.model.FolderChild
import app.metro.phone.model.GridPacker
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.QuickActionType
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.StartTile
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.system.PhoneLanCloneServer
import app.metro.phone.system.SmartCloneMapper
import app.metro.phone.ui.screens.AllAppsGrouping
import app.metro.phone.ui.theme.FocusProfile
import app.metro.phone.ui.theme.TileFocusTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCoreLogicTest {

    private fun sampleApps(): List<AppEntry> = listOf(
        AppEntry(AppKey("com.google.android.dialer/.Dialer"), "com.google.android.dialer", "Phone", isSystem = true, isGame = false, 0, 0),
        AppEntry(AppKey("com.google.android.apps.messaging/.Main"), "com.google.android.apps.messaging", "Messages", isSystem = true, isGame = false, 0, 0),
        AppEntry(AppKey("com.android.chrome/.Main"), "com.android.chrome", "Chrome", isSystem = false, isGame = false, 0, 0),
        AppEntry(AppKey("com.spotify.music/.Main"), "com.spotify.music", "Spotify", isSystem = false, isGame = false, 0, 0),
        AppEntry(AppKey("com.chase.sig.android/.Main"), "com.chase.sig.android", "Chase Bank", isSystem = false, isGame = false, 0, 0),
        AppEntry(AppKey("com.slack/.Main"), "com.slack", "Slack", isSystem = false, isGame = false, 0, 0, isWorkProfile = true),
        AppEntry(AppKey("md.obsidian/.Main"), "md.obsidian", "Obsidian", isSystem = false, isGame = false, 0, 0),
        AppEntry(AppKey("com.sec.android.app.camera/.Camera"), "com.sec.android.app.camera", "Camera", isSystem = true, isGame = false, 0, 0),
    )

    @Test
    fun gridPacker_packsSpansWithoutOverlapAndExpandsInlineFolder() {
        val folderId = "folder_1"
        val tiles = listOf(
            StartTile("t1", TileKind.PeopleHub, TileSpan.MEDIUM),
            StartTile("t2", TileKind.Weather, TileSpan.WIDE),
            StartTile(
                folderId,
                TileKind.LiveFolder(
                    "utilities",
                    listOf(
                        FolderChild("c1", AppKey("a/1"), TileSpan.MEDIUM),
                        FolderChild("c2", AppKey("b/2"), TileSpan.MEDIUM),
                    ),
                ),
                TileSpan.MEDIUM,
            ),
            StartTile("t4", TileKind.Calendar, TileSpan.WIDE),
            StartTile("t5", TileKind.Music, TileSpan.WIDE),
        )
        val packedClosed = GridPacker.pack(tiles, columns = 6, allowLarge = true, expandedFolderId = null)
        assertNull(packedClosed.inlineFolder)
        assertEquals(5, packedClosed.tiles.size)

        val packedOpen = GridPacker.pack(tiles, columns = 6, allowLarge = true, expandedFolderId = folderId)
        assertNotNull(packedOpen.inlineFolder)
        assertTrue(packedOpen.totalRows > packedClosed.totalRows)
        // t4 sits beside folder_1 on row 2 so it stays put; t5 sits below folder_1 on row 4 so it gets pushed down!
        val t4Closed = packedClosed.tiles.first { it.tile.id == "t4" }
        val t4Open = packedOpen.tiles.first { it.tile.id == "t4" }
        assertEquals(t4Closed.row, t4Open.row)
        val t5Closed = packedClosed.tiles.first { it.tile.id == "t5" }
        val t5Open = packedOpen.tiles.first { it.tile.id == "t5" }
        assertTrue("Tiles below expanded folder must be pushed down", t5Open.row >= t5Closed.row + 3)
    }

    @Test
    fun aiMasterKillSwitch_completelyHidesAllAiTilesAndDisablesEngines() {
        val tiles = listOf(
            StartTile("a", TileKind.Calendar, TileSpan.WIDE),
            StartTile("b", TileKind.DailyBriefing, TileSpan.WIDE),
            StartTile("c", TileKind.ContextualNextUp, TileSpan.MEDIUM),
            StartTile("d", TileKind.QuickAction(QuickActionType.AI_ASSISTANT), TileSpan.SMALL),
            StartTile("e", TileKind.QuickAction(QuickActionType.WIFI), TileSpan.SMALL),
        )

        val filteredOff = StartLayoutStore.filterVisibleTiles(
            tiles = tiles,
            activeFocus = FocusProfile.DEFAULT,
            aiEnabled = false,
        )
        assertEquals(listOf("a", "e"), filteredOff.map { it.id })

        val disabledPrefs = PhonePrefs(aiFeaturesEnabled = false)
        assertNull(
            BriefingEngine.buildDigest(
                prefs = disabledPrefs,
                notifications = emptyList(),
                agenda = listOf(CalendarAgendaItem("Standup", "9:00 AM", "", false)),
                weather = null,
                lockedPackages = emptySet(),
                hour24 = 9,
            ),
        )
        assertNull(
            ContextualNextUpEngine.resolve(
                prefs = disabledPrefs,
                hour24 = 9,
                isWeekend = false,
                posture = ScreenPosture.COVER_OR_PHONE,
                audioRoute = "Galaxy Buds",
                nowPlaying = null,
                apps = sampleApps(),
                tiles = tiles,
                lockedPackages = emptySet(),
            ),
        )
    }

    @Test
    fun focusProfileFiltering_respectsWorkAndQuietTags() {
        val tiles = listOf(
            StartTile("always", TileKind.Calendar, TileSpan.WIDE, focusTag = TileFocusTag.ALWAYS),
            StartTile("personal", TileKind.Photos, TileSpan.MEDIUM, focusTag = TileFocusTag.PERSONAL),
            StartTile("work", TileKind.App(AppKey("com.slack/.Main")), TileSpan.MEDIUM, focusTag = TileFocusTag.WORK),
            StartTile("focus", TileKind.FocusToggle, TileSpan.SMALL, focusTag = TileFocusTag.WORK),
        )
        val inWork = StartLayoutStore.filterVisibleTiles(tiles, FocusProfile.WORK, aiEnabled = true)
        assertEquals(listOf("always", "work", "focus"), inWork.map { it.id })

        val inQuiet = StartLayoutStore.filterVisibleTiles(tiles, FocusProfile.QUIET_NIGHT, aiEnabled = true)
        assertEquals(listOf("always", "personal", "focus"), inQuiet.map { it.id })
    }

    @Test
    fun briefingEngine_excludesOtpFinanceAndLockedApps() {
        val notifs = listOf(
            MetroNotification("k1", "com.google.android.apps.messaging", "Messages", "Bank", "Your verification code is 482910", 100L, true, otpCode = "482910"),
            MetroNotification("k2", "com.chase.sig.android", "Chase", "Transfer", "Sent $500", 200L, true),
            MetroNotification("k3", "com.locked.app", "Secret", "DM", "Private text", 300L, true),
            MetroNotification("k4", "com.slack", "Slack", "Alex", "Ship it!", 400L, true),
        )
        val digest = BriefingEngine.buildDigest(
            prefs = PhonePrefs(aiFeaturesEnabled = true, aiDailyBriefing = true),
            notifications = notifs,
            agenda = emptyList(),
            weather = WeatherSnapshot("New York", 72, 76, 61, 74, WeatherCondition.CLEAR, WeatherCondition.CLEAR, false, 0L),
            lockedPackages = setOf("com.locked.app"),
            hour24 = 10,
        )
        assertNotNull(digest)
        assertEquals(1, digest!!.badgeCount)
        assertEquals(3, digest.excludedSensitiveCount)
        assertTrue(digest.headline.contains("Slack"))
        assertFalse(digest.detail.contains("482910"))
    }

    @Test
    fun otpExtractor_findsCodesOnlyWithVerificationKeywords() {
        assertEquals("739201", CoreNotificationMapper.extractOtpCode("Security", "Your login code is 739201."))
        assertNull(CoreNotificationMapper.extractOtpCode("Delivery", "Order 123456 arrived at front door"))
    }

    @Test
    fun localStartArchitect_parsesPromptsAndLocksVaultWhenRequested() {
        val res = LocalStartArchitect.generate(
            prompt = "minimal work focus and lock finance",
            posture = ScreenPosture.UNFOLDED_INNER,
            apps = sampleApps(),
            includeAiTiles = false,
        )
        assertTrue(res.tiles.isNotEmpty())
        assertFalse("Must respect includeAiTiles = false", res.tiles.any { it.kind == TileKind.DailyBriefing || it.kind == TileKind.ContextualNextUp })
        assertTrue("Should create locked finance vault", res.tiles.any { it.kind is TileKind.LiveFolder && it.biometricLocked })
    }

    @Test
    fun smartCloneMapper_remapsOemPackagesAndCreatesGhostPlaceholders() {
        val incoming = listOf(
            StartTile("1", TileKind.App(AppKey("com.samsung.android.dialer/.Dialtacts")), TileSpan.MEDIUM),
            StartTile("2", TileKind.App(AppKey("com.unknown.indiegame/.Main")), TileSpan.MEDIUM),
            StartTile("3", TileKind.Weather, TileSpan.MEDIUM),
        )
        val report = SmartCloneMapper.remapTilesForDevice(incoming, sampleApps(), keepPlaceholders = true)
        assertEquals(1, report.oemRemapped)
        assertEquals(1, report.ghostPlaceholders)
        assertTrue(report.tiles[0].kind is TileKind.App)
        assertEquals("com.google.android.dialer/.Dialer", (report.tiles[0].kind as TileKind.App).appKey.value)
        assertTrue(report.tiles[1].kind is TileKind.InstallPlaceholder)
    }

    @Test
    fun lanCloneUrlNormalizer_acceptsPrivateLanAndRejectsPublicIpsAndSsrf() {
        val token = "0123456789abcdef0123456789abcdef"
        val ok = PhoneLanCloneServer.normalizeBaseUrl("metrostart://clone?host=192.168.1.42&port=48123&t=$token")
        assertEquals("http://192.168.1.42:48123/$token", ok)
        assertEquals("http://10.0.0.5:8080/$token", PhoneLanCloneServer.normalizeBaseUrl("http://10.0.0.5:8080/$token"))
        assertNull(PhoneLanCloneServer.normalizeBaseUrl("metrostart://clone?host=8.8.8.8&port=48123&t=$token"))
        // Security regressions: reject arbitrary LAN paths, userinfo, queries, leading-zero octets, and host spoofing
        assertNull(PhoneLanCloneServer.normalizeBaseUrl("metrostart://cloneevil?host=192.168.1.1&port=8080&t=$token"))
        assertNull(PhoneLanCloneServer.normalizeBaseUrl("http://192.168.1.1:8080/admin/reset"))
        assertNull(PhoneLanCloneServer.normalizeBaseUrl("http://user@192.168.1.1:8080/$token"))
        assertNull(PhoneLanCloneServer.normalizeBaseUrl("http://192.168.01.1:8080/$token"))
        assertNull(PhoneLanCloneServer.normalizeBaseUrl("http://192.168.1.1:8080/$token?extra=1"))
    }

    @Test
    fun gridPacker_inlineFolderBesideLargeTileNeverOverlapsDrawer() {
        val folderId = "f_beside_large"
        val tiles = listOf(
            StartTile("large", TileKind.Photos, TileSpan.LARGE), // cols 0..3, rows 0..3
            StartTile(
                folderId,
                TileKind.LiveFolder("vault", listOf(FolderChild("c1", AppKey("a/1"), TileSpan.MEDIUM))),
                TileSpan.MEDIUM,
            ), // cols 4..5, rows 0..1
            StartTile("under_folder", TileKind.Weather, TileSpan.MEDIUM), // cols 4..5, rows 2..3
            StartTile("below_band", TileKind.Music, TileSpan.WIDE), // cols 0..3, rows 4..5
        )
        val packed = GridPacker.pack(tiles, columns = 6, allowLarge = true, expandedFolderId = folderId)
        val drawer = packed.inlineFolder!!
        val drawerRange = drawer.startRow until (drawer.startRow + drawer.totalRows)
        for (p in packed.tiles) {
            val tileRows = p.row until (p.row + p.rowSpan)
            val overlaps = tileRows.any { it in drawerRange }
            assertFalse("Tile ${p.tile.id} ($tileRows) must not overlap drawer ($drawerRange)", overlaps)
        }
    }

    @Test
    fun assistantSubSwitchAndUnifiedBiometricLockCollection() {
        val tiles = listOf(
            StartTile("a", TileKind.QuickAction(QuickActionType.AI_ASSISTANT), TileSpan.SMALL),
            StartTile("w", TileKind.QuickAction(QuickActionType.WIFI), TileSpan.SMALL),
        )
        val hiddenWhenSubOff = StartLayoutStore.filterVisibleTiles(
            tiles = tiles,
            activeFocus = FocusProfile.DEFAULT,
            aiEnabled = true,
            assistantEnabled = false,
        )
        assertEquals(listOf("w"), hiddenWhenSubOff.map { it.id })

        val cover = listOf(
            StartTile("t1", TileKind.App(AppKey("com.bank.app/.Main")), biometricLocked = true),
            StartTile(
                "f1",
                TileKind.LiveFolder("vault", listOf(FolderChild("c1", AppKey("com.secret.notes/.Main")))),
                biometricLocked = true,
            ),
        )
        val inner = listOf(
            StartTile("p1", TileKind.AppPair(AppKey("com.one/.A"), AppKey("com.two/.B"), "1+2"), biometricLocked = true),
        )
        val lockedPkgs = StartLayoutStore.lockedPackagesFor(cover, inner)
        assertEquals(setOf("com.bank.app", "com.secret.notes", "com.one", "com.two"), lockedPkgs)
    }

    @Test
    fun otpExtractor_prefersCodeAfterKeywordOverYearNumber() {
        assertEquals("482910", CoreNotificationMapper.extractOtpCode("2026 Security", "Your login code is 482910"))
    }

    @Test
    fun allAppsGrouping_chunksUnfoldedThreeColumnsAndFiltersQuery() {
        val apps = sampleApps().sortedBy { it.label }
        val (rows3, jumpMap) = AllAppsGrouping.buildRows(apps, query = "", hidden = emptySet(), columnsPerRow = 3)
        assertTrue(jumpMap.containsKey("c"))
        assertTrue(rows3.any { it is AllAppsGrouping.RowItem.AppChunk })

        val (filtered, _) = AllAppsGrouping.buildRows(apps, query = "spot", hidden = emptySet(), columnsPerRow = 1)
        assertEquals(1, filtered.size)
        assertEquals("Spotify", (filtered.first() as AllAppsGrouping.RowItem.SingleApp).app.label)
    }

    @Test
    fun layoutStore_roundTripsCustomTilesAndRejectsUnsafeBookmarkSchemes() {
        val tiles = listOf(
            StartTile(
                id = "a1",
                kind = TileKind.App(AppKey("com.test/.App")),
                span = TileSpan.WIDE,
                customLabel = "My Custom App",
                showLabel = false,
                customAlpha = 0.45f,
                customAccentArgb = StartTile.TRANSPARENT_GLASS_SENTINEL,
            ),
            StartTile(
                id = "w1",
                kind = TileKind.WebBookmark("Docs", "https://example.com/docs"),
                span = TileSpan.MEDIUM,
            ),
            StartTile(
                id = "c1",
                kind = TileKind.DirectContact("Alex", "+1 555-0199"),
                span = TileSpan.SMALL,
            ),
        )
        val encoded = StartLayoutStore.encodeTiles(tiles)
        val decoded = StartLayoutStore.decodeTiles(encoded)
        assertEquals(3, decoded.size)
        assertEquals("My Custom App", decoded[0].customLabel)
        assertFalse(decoded[0].showLabel)
        assertEquals(0.45f, decoded[0].customAlpha!!, 0.01f)
        assertEquals(StartTile.TRANSPARENT_GLASS_SENTINEL, decoded[0].customAccentArgb)
        assertEquals(TileKind.WebBookmark("Docs", "https://example.com/docs"), decoded[1].kind)
        assertEquals(TileKind.DirectContact("Alex", "+1 555-0199"), decoded[2].kind)

        // Reject unsafe non-http(s) URL scheme in crafted backup JSON
        val badJson = """[{"id":"x","type":"web","title":"Evil","url":"javascript:alert(1)"}]"""
        assertTrue(StartLayoutStore.decodeTiles(badJson).isEmpty())
    }

    @Test
    fun parseHexColor_validatesSixAndEightDigitHex() {
        assertEquals(0xFF00B294.toInt(), app.metro.phone.ui.screens.parseHexColorOrNull("#00B294"))
        assertEquals(0xFF1BA1E2.toInt(), app.metro.phone.ui.screens.parseHexColorOrNull("1ba1e2"))
        assertEquals(0x80FF0000.toInt(), app.metro.phone.ui.screens.parseHexColorOrNull("#80FF0000"))
        assertNull(app.metro.phone.ui.screens.parseHexColorOrNull("not-a-color"))
        assertNull(app.metro.phone.ui.screens.parseHexColorOrNull("#123"))
    }

    @Test
    fun universalSearchMath_evaluatesArithmeticPercentagesAndRejectsNonMath() {
        assertEquals("432", app.metro.phone.data.UniversalSearchMath.evaluate("24 * 18"))
        assertEquals("11.52", app.metro.phone.data.UniversalSearchMath.evaluate("18% of 64"))
        assertEquals("25", app.metro.phone.data.UniversalSearchMath.evaluate("(10 + 15) * 2 / 2"))
        assertEquals("8", app.metro.phone.data.UniversalSearchMath.evaluate("2^3"))
        assertNull(app.metro.phone.data.UniversalSearchMath.evaluate("10 / 0"))
        assertNull(app.metro.phone.data.UniversalSearchMath.evaluate("spotify"))
        assertNull(app.metro.phone.data.UniversalSearchMath.evaluate("42"))
    }

    @Test
    fun sectionHeaderSpansFullWidthAndAppShortcutsRoundTrip() {
        val tiles = listOf(
            StartTile("s1", TileKind.SectionHeader("communication"), TileSpan.WIDE),
            StartTile("sc1", TileKind.AppShortcut("com.test.app", "compose_msg", "New Message"), TileSpan.MEDIUM, customImageVersion = 2),
        )
        val packed = GridPacker.pack(tiles, columns = 6)
        assertEquals(0, packed.tiles[0].col)
        assertEquals(6, packed.tiles[0].colSpan)
        assertEquals(1, packed.tiles[0].rowSpan)
        assertEquals(1, packed.tiles[1].row)

        val decoded = StartLayoutStore.decodeTiles(StartLayoutStore.encodeTiles(tiles))
        assertEquals(2, decoded.size)
        assertEquals(TileKind.SectionHeader("communication"), decoded[0].kind)
        assertEquals(TileKind.AppShortcut("com.test.app", "compose_msg", "New Message"), decoded[1].kind)
        assertEquals(2, decoded[1].customImageVersion)
    }

    @Test
    fun bookmarkUrlNormalizer_strictlyValidatesHostAndScheme() {
        assertEquals("https://example.com", StartLayoutStore.normalizeBookmarkUrl("example.com", autoPrefixHttps = true))
        assertNull(StartLayoutStore.normalizeBookmarkUrl("example.com", autoPrefixHttps = false))
        assertEquals("https://example.com/play", StartLayoutStore.normalizeBookmarkUrl("https://example.com/play"))
        assertEquals("http://localhost:8080/test", StartLayoutStore.normalizeBookmarkUrl("http://localhost:8080/test"))
        assertNull(StartLayoutStore.normalizeBookmarkUrl("javascript:alert(1)", autoPrefixHttps = true))
        assertNull(StartLayoutStore.normalizeBookmarkUrl("intent://foo#Intent;end", autoPrefixHttps = true))
        assertNull(StartLayoutStore.normalizeBookmarkUrl("file:///etc/hosts", autoPrefixHttps = true))
        assertNull(StartLayoutStore.normalizeBookmarkUrl("https://"))
    }

    @Test
    fun sectionHeader_actsAsFullRowBarrierSoSubsequentTilesNeverBackfillAbove() {
        val tiles = listOf(
            StartTile("small_before", TileKind.Weather, TileSpan.MEDIUM), // cols 0..1, rows 0..1 (leaves cols 2..5 empty!)
            StartTile("header", TileKind.SectionHeader("below"), TileSpan.WIDE), // row 2, cols 0..5
            StartTile("after", TileKind.Calendar, TileSpan.MEDIUM), // MUST land on row >= 3, NEVER backfill row 0 col 2!
        )
        val packed = GridPacker.pack(tiles, columns = 6)
        val headerRow = packed.tiles.first { it.tile.id == "header" }.row
        val afterRow = packed.tiles.first { it.tile.id == "after" }.row
        assertTrue("Tile after SectionHeader must sit below header row ($headerRow), got $afterRow", afterRow > headerRow)
    }

    @Test
    fun computeWallpaperPlacement_respectsZoomPanAndMonotonicPagerParallax() {
        val base = app.metro.phone.ui.components.computeWallpaperPlacement(
            bmpW = 2000, bmpH = 2000, viewportW = 1080f, viewportH = 2400f,
            zoom = 1f, panX = 0.5f, panY = 0.5f, pagerFraction = 0f,
        )
        val midSwipe = app.metro.phone.ui.components.computeWallpaperPlacement(
            bmpW = 2000, bmpH = 2000, viewportW = 1080f, viewportH = 2400f,
            zoom = 1f, panX = 0.5f, panY = 0.5f, pagerFraction = 0.5f,
        )
        val zoomed = app.metro.phone.ui.components.computeWallpaperPlacement(
            bmpW = 2000, bmpH = 2000, viewportW = 1080f, viewportH = 2400f,
            zoom = 2f, panX = 0.5f, panY = 0.5f, pagerFraction = 0f,
        )
        assertTrue("Swiping left to All Apps must move wallpaper origin monotonically", midSwipe.originLeftInScaled > base.originLeftInScaled)
        assertEquals(base.scaledW * 2f, zoomed.scaledW, 0.5f)
        assertEquals(base.scaledH * 2f, zoomed.scaledH, 0.5f)
    }

    @Test
    fun phase1_switchToHandheldRoundTripsAndDefaultsAreClean() {
        val defaults = PhonePrefs()
        assertEquals(app.metro.phone.ui.theme.EmptySpaceDoubleTap.OFF, defaults.doubleTapAction)
        assertTrue(defaults.openHubFirst)
        assertTrue(defaults.shouldOpenHubFirst("weather"))

        val withDirectMusic = defaults.copy(hubDirectKindsCsv = "music,people")
        assertFalse(withDirectMusic.shouldOpenHubFirst("music"))
        assertFalse(withDirectMusic.shouldOpenHubFirst("people"))
        assertTrue(withDirectMusic.shouldOpenHubFirst("weather"))

        val withGlobalOff = defaults.copy(openHubFirst = false)
        assertFalse(withGlobalOff.shouldOpenHubFirst("weather"))

        val palette = defaults.copy(wallpaperPaletteCsv = "FF1BA1E2,FF00B294,invalid").wallpaperPalette()
        assertEquals(listOf(0xFF1BA1E2.toInt(), 0xFF00B294.toInt()), palette)

        val switchTiles = listOf(StartTile("sw1", TileKind.SwitchToHandheld, TileSpan.MEDIUM))
        val decoded = StartLayoutStore.decodeTiles(StartLayoutStore.encodeTiles(switchTiles))
        assertEquals(1, decoded.size)
        assertEquals(TileKind.SwitchToHandheld, decoded.first().kind)

        val starterCover = StartLayoutStore.buildStarterLayout(sampleApps(), wideInner = false)
        assertTrue("Starter cover layout should be breathable (<= 14 tiles), got ${starterCover.size}", starterCover.size <= 14)
        assertTrue("Starter layout includes SwitchToHandheld tile", starterCover.any { it.kind == TileKind.SwitchToHandheld })
    }

    @Test
    fun phase2_aiTierPolicy_enforcesTier1ThenTier2OfferThenCleanDisable() {
        // Tier 1 ready wins immediately
        assertEquals(
            app.metro.phone.data.AiAvailabilityState.Tier1Ready("Gemini Nano"),
            app.metro.phone.data.AiTierPolicy.resolveState(
                aiEnabled = true,
                tier1Status = app.metro.phone.data.Tier1ProbeStatus.AVAILABLE,
                tier1ModelName = "Gemini Nano",
                tier2InstalledName = null,
                tier2InstalledSizeMb = 0,
            ),
        )
        // Tier 1 downloadable offered before Tier 2 when no Tier 2 is installed
        assertEquals(
            app.metro.phone.data.AiAvailabilityState.Tier1Downloadable,
            app.metro.phone.data.AiTierPolicy.resolveState(
                aiEnabled = true,
                tier1Status = app.metro.phone.data.Tier1ProbeStatus.DOWNLOADABLE,
                tier1ModelName = null,
                tier2InstalledName = null,
                tier2InstalledSizeMb = 0,
            ),
        )
        // Tier 1 downloadable + Tier 2 already installed -> Tier2Ready (never strands user's installed Tier 2 model!)
        assertEquals(
            app.metro.phone.data.AiAvailabilityState.Tier2Ready("Qwen3 0.6B", 585),
            app.metro.phone.data.AiTierPolicy.resolveState(
                aiEnabled = true,
                tier1Status = app.metro.phone.data.Tier1ProbeStatus.DOWNLOADABLE,
                tier1ModelName = null,
                tier2InstalledName = "Qwen3 0.6B",
                tier2InstalledSizeMb = 585,
            ),
        )
        // Tier 1 unavailable & no Tier 2 -> MUST offer Tier 2 (never fake AI)
        assertEquals(
            app.metro.phone.data.AiAvailabilityState.Tier2OfferRequired,
            app.metro.phone.data.AiTierPolicy.resolveState(
                aiEnabled = true,
                tier1Status = app.metro.phone.data.Tier1ProbeStatus.UNAVAILABLE,
                tier1ModelName = null,
                tier2InstalledName = null,
                tier2InstalledSizeMb = 0,
            ),
        )
        // Tier 1 unavailable & Tier 2 installed -> Tier2Ready
        assertEquals(
            app.metro.phone.data.AiAvailabilityState.Tier2Ready("Qwen3 0.6B", 585),
            app.metro.phone.data.AiTierPolicy.resolveState(
                aiEnabled = true,
                tier1Status = app.metro.phone.data.Tier1ProbeStatus.UNAVAILABLE,
                tier1ModelName = null,
                tier2InstalledName = "Qwen3 0.6B",
                tier2InstalledSizeMb = 585,
            ),
        )
        // User declines / disables AI -> strictly DisabledByUser regardless of Tier 1/2
        assertEquals(
            app.metro.phone.data.AiAvailabilityState.DisabledByUser,
            app.metro.phone.data.AiTierPolicy.resolveState(
                aiEnabled = false,
                tier1Status = app.metro.phone.data.Tier1ProbeStatus.AVAILABLE,
                tier1ModelName = "Gemini Nano",
                tier2InstalledName = "Qwen3 0.6B",
                tier2InstalledSizeMb = 585,
            ),
        )
    }

    @Test
    fun phase2_aiLayoutArchitect_parsesStructuredOpsAndProducesNonDestructiveDiff() {
        val rawModelOutput = """
            <think>reasoning hidden</think>
            {
              "summary": "Move camera up & group bank",
              "ops": [
                {"op":"move_top","target":"Camera"},
                {"op":"resize","target":"Music","span":"4x2"},
                {"op":"set_backdrop","target":"Weather","style":"glass"},
                {"op":"group_folder","name":"Productivity","targets":["Obsidian","Chrome"],"lock":true},
                {"op":"unpin","target":"Chase Bank"}
              ]
            }
        """.trimIndent()
        val cleaned = app.metro.phone.data.OnDeviceAiRuntime.stripThinkingTags(rawModelOutput)
        val parsed = app.metro.phone.data.AiLayoutArchitect.parseOpsJson(cleaned)
        assertNotNull(parsed)
        val (summary, ops) = parsed!!
        assertEquals("Move camera up & group bank", summary)
        assertEquals(5, ops.size)

        val apps = sampleApps()
        val bankApp = apps.first { it.label == "Chase Bank" }
        val hiddenApp = apps.first { it.label == "Slack" }
        val current = listOf(
            StartTile("t_weather", TileKind.Weather, TileSpan.MEDIUM),
            StartTile("t_music", TileKind.Music, TileSpan.MEDIUM),
            StartTile("t_cam", TileKind.App(apps.first { it.label == "Camera" }.key), TileSpan.MEDIUM),
            StartTile("t_bank", TileKind.App(bankApp.key), TileSpan.MEDIUM, biometricLocked = true),
        )
        val prompt = app.metro.phone.data.AiLayoutArchitect.buildUserPrompt(
            request = "organize my start screen",
            currentTiles = current,
            installedApps = apps,
            lockedKeys = setOf(bankApp.key),
            lockedPackages = setOf(bankApp.packageName),
            hiddenApps = setOf(hiddenApp.key),
        )
        // Biometrically locked tiles, hidden apps, and sensitive banking apps must NEVER leak into prompts
        assertFalse(prompt.contains("Chase Bank"))
        assertFalse(prompt.contains("Slack"))
        assertTrue(prompt.contains("Camera"))

        val preview = app.metro.phone.data.AiLayoutArchitect.applyOpsForPreview(
            posture = ScreenPosture.COVER_OR_PHONE,
            summary = summary,
            ops = ops,
            currentTiles = current,
            installedApps = apps,
            lockedKeys = setOf(bankApp.key),
            lockedPackages = setOf(bankApp.packageName),
            hiddenApps = setOf(hiddenApp.key),
            themeAccentArgb = 0xFF1BA1E2.toInt(),
            allowLarge = true,
            includeAiTiles = true,
        )
        // Unpin on locked Chase Bank must be silently rejected, while the 4 safe ops apply
        assertEquals(4, preview.diffLines.size)
        assertTrue(preview.touchesLockedTiles)
        assertTrue(preview.resultingTiles.any { it.id == "t_bank" && it.biometricLocked })
        assertEquals("t_cam", preview.resultingTiles.first().id)
        assertEquals(TileSpan.WIDE, preview.resultingTiles.first { it.id == "t_music" }.span)
        assertEquals(StartTile.TRANSPARENT_GLASS_SENTINEL, preview.resultingTiles.first { it.id == "t_weather" }.customAccentArgb)
        assertTrue(preview.resultingTiles.any { it.kind is TileKind.LiveFolder && it.biometricLocked })
    }

    @Test
    fun phase2_jsonAndThinkTagAndOtpEdgeCases() {
        // Unclosed <think> tag must not swallow the entire output if JSON follows or leave raw tags
        val stripped = app.metro.phone.data.OnDeviceAiRuntime.stripThinkingTags("<think>thinking... </think>Sure {preamble}: {\"summary\":null,\"ops\":[{\"op\":\"move_top\",\"target\":\"Camera\"}]}")
        val parsed = app.metro.phone.data.AiLayoutArchitect.parseOpsJson(stripped)
        assertNotNull(parsed)
        assertEquals("Proposed layout update", parsed!!.first)
        assertEquals(1, parsed.second.size)

        val unclosed = app.metro.phone.data.OnDeviceAiRuntime.stripThinkingTags("Hello <think>dangling chain of thought")
        assertEquals("Hello", unclosed)

        // Broadened OTP detection (hyphenated & authentication/mfa keywords)
        assertEquals(
            "482910",
            app.metro.core.system.CoreNotificationMapper.extractOtpCode(
                title = "MFA Authentication",
                text = "Use 482-910 to sign in",
            )
        )
    }

    @Test
    fun phase2_realBriefingParserAndNextUpLearnedHabits() {
        val digest = BriefingEngine.parseLlmDigest(
            rawText = """{"headline":"2 messages from Alex · rain at 4pm","detail":"Standup moved to 10:30 AM"}""",
            badgeCount = 2,
            excludedSensitiveCount = 1,
        )
        assertNotNull(digest)
        assertTrue(digest!!.generatedByOnDeviceAi)
        assertEquals("2 messages from Alex · rain at 4pm", digest.headline)

        val apps = sampleApps()
        val obsidian = apps.first { it.label == "Obsidian" }
        val learnedRec = ContextualNextUpEngine.resolve(
            prefs = PhonePrefs(aiFeaturesEnabled = true, aiNextUpTile = true),
            hour24 = 9,
            isWeekend = false,
            posture = ScreenPosture.COVER_OR_PHONE,
            audioRoute = null,
            nowPlaying = null,
            apps = apps,
            tiles = emptyList(),
            lockedPackages = emptySet(),
            launchScores = mapOf(obsidian.key to 12.0f),
            aiReady = true,
        )
        assertNotNull(learnedRec)
        assertEquals("Obsidian", learnedRec!!.title)
        assertEquals("morning habit", learnedRec.reasonTag)

        // When no on-device model is active (aiReady = false), Next Up must return null!
        val noAiRec = ContextualNextUpEngine.resolve(
            prefs = PhonePrefs(aiFeaturesEnabled = true, aiNextUpTile = true),
            hour24 = 9,
            isWeekend = false,
            posture = ScreenPosture.COVER_OR_PHONE,
            audioRoute = null,
            nowPlaying = null,
            apps = apps,
            tiles = emptyList(),
            lockedPackages = emptySet(),
            launchScores = mapOf(obsidian.key to 12.0f),
            aiReady = false,
        )
        assertNull(noAiRec)
    }

    @Test
    fun phase3_inlineShutterPacker_avoidsTallNeighborOverlapAndPushesLowerTilesDown() {
        val tiles = listOf(
            StartTile("tall", TileKind.Photos, TileSpan.LARGE),
            StartTile("weather", TileKind.Weather, TileSpan.MEDIUM),
            StartTile("music", TileKind.Music, TileSpan.MEDIUM),
            StartTile("below", TileKind.Calendar, TileSpan.WIDE),
        )
        val closed = GridPacker.pack(tiles, columns = 6, allowLarge = true)
        assertNull(closed.inlineShutter)
        val open = GridPacker.pack(tiles, columns = 6, allowLarge = true, expandedShutterId = "weather")
        val shutter = open.inlineShutter
        assertNotNull(shutter)
        // `tall` is 4x4 spanning rows 0..3; `weather` is 2x2 at col 4, row 0..1.
        // Fixpoint expansion must push shutterStartRow to >= 4 so it never overlaps `tall`!
        assertTrue("Shutter startRow (${shutter!!.startRow}) must clear 4x4 neighbor", shutter.startRow >= 4)
        val belowClosed = closed.tiles.first { it.tile.id == "below" }
        val belowOpen = open.tiles.first { it.tile.id == "below" }
        assertTrue("Tiles below shutter must shift down", belowOpen.row >= belowClosed.row + shutter.totalRows)

        // SectionHeader and Widget cannot open as a shutter
        val headerGrid = GridPacker.pack(
            listOf(StartTile("hdr", TileKind.SectionHeader("tools"), TileSpan.WIDE)),
            columns = 6,
            expandedShutterId = "hdr",
        )
        assertNull(headerGrid.inlineShutter)

        // Unknown/hidden tile ID returns null shutter; folder takes precedence if both set
        assertNull(GridPacker.pack(tiles, columns = 6, expandedShutterId = "missing_id").inlineShutter)
        val folderTiles = listOf(
            StartTile("f1", TileKind.LiveFolder("apps", listOf(FolderChild("c1", AppKey("a/1")))), TileSpan.MEDIUM),
            StartTile("w1", TileKind.Weather, TileSpan.MEDIUM),
        )
        val both = GridPacker.pack(folderTiles, columns = 6, expandedFolderId = "f1", expandedShutterId = "w1")
        assertNotNull(both.inlineFolder)
        assertNull(both.inlineShutter)
    }

    @Test
    fun phase3_liveActivityCodecAndUniversalUnitConversions() {
        val encoded = StartLayoutStore.encodeTiles(listOf(StartTile("la1", TileKind.LiveActivity, TileSpan.WIDE)))
        val decoded = StartLayoutStore.decodeTiles(encoded)
        assertEquals(1, decoded.size)
        assertEquals(TileKind.LiveActivity, decoded.first().kind)
        assertEquals(TileSpan.WIDE, decoded.first().span)

        // Locked AppShortcut must protect its host package in lockedPackagesFor
        val lockedShortcut = StartTile("sc1", TileKind.AppShortcut("com.secret.app", "s1", "Secret"), biometricLocked = true)
        assertTrue("com.secret.app" in StartLayoutStore.lockedPackagesFor(listOf(lockedShortcut), emptyList()))

        // AiLayoutArchitect supports live_activity and resets preferredCol on move/resize
        val parsed = app.metro.phone.data.AiLayoutArchitect.parseOpsJson(
            """{"summary":"Pin live activity","ops":[{"op":"pin_builtin","kind":"live_activity","span":"4x2"},{"op":"move_top","target":"Weather"}]}""",
        )
        assertNotNull(parsed)
        val preview = app.metro.phone.data.AiLayoutArchitect.applyOpsForPreview(
            summary = parsed!!.first,
            ops = parsed.second,
            currentTiles = listOf(
                StartTile("t1", TileKind.Music, TileSpan.MEDIUM),
                StartTile("t2", TileKind.Weather, TileSpan.MEDIUM, preferredCol = 2),
            ),
            installedApps = sampleApps(),
            themeAccentArgb = 0xFF1BA1E2.toInt(),
            allowLarge = true,
            includeAiTiles = true,
        )
        assertTrue(preview.resultingTiles.any { it.kind == TileKind.LiveActivity })
        assertEquals(-1, preview.resultingTiles.first { it.id == "t2" }.preferredCol)

        assertEquals("32°F", app.metro.phone.data.UniversalSearchMath.evaluate("0 c to f"))
        assertEquals("0°C", app.metro.phone.data.UniversalSearchMath.evaluate("32f to c"))
        assertEquals("0°C", app.metro.phone.data.UniversalSearchMath.evaluate("0 c to c"))
        assertEquals("2 GB", app.metro.phone.data.UniversalSearchMath.evaluate("2 gb to gb"))
        assertEquals("2048 MB", app.metro.phone.data.UniversalSearchMath.evaluate("2 gb to mb"))
        assertEquals("1000 m", app.metro.phone.data.UniversalSearchMath.evaluate("1 km to m"))
        assertEquals("36", app.metro.phone.data.UniversalSearchMath.evaluate("18% of 200"))
        assertEquals("-40°F", app.metro.phone.data.UniversalSearchMath.evaluate("-40 c to f"))
        assertNull(app.metro.phone.data.UniversalSearchMath.evaluate("10 kg to km"))
    }
}
