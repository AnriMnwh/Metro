package app.metro.launcher.ui.components

import android.app.Activity
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.AppRepository
import app.metro.launcher.core.BackdropStore
import app.metro.launcher.core.BackgroundStore
import app.metro.launcher.core.Capture
import app.metro.launcher.core.CaptureSource
import app.metro.launcher.core.DayPlay
import app.metro.launcher.core.DefError
import app.metro.launcher.core.DeviceControls
import app.metro.launcher.core.Emulator
import app.metro.launcher.core.FanMode
import app.metro.launcher.core.ForegroundSession
import app.metro.launcher.core.GuideService
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LibraryStore
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.MetroNotification
import app.metro.launcher.core.NotificationCenter
import app.metro.launcher.core.NowPlaying
import app.metro.launcher.core.NowPlayingSource
import app.metro.launcher.core.PerfMode
import app.metro.launcher.core.PerfSupport
import app.metro.launcher.core.PerformanceController
import app.metro.launcher.core.PlayStats
import app.metro.launcher.core.PowerState
import app.metro.launcher.core.ProfileStore
import app.metro.launcher.core.RetroidControl
import app.metro.launcher.core.RetroidControls
import app.metro.launcher.core.RetroidSetting
import app.metro.launcher.core.RetroidValue
import app.metro.launcher.core.RomLibrary
import app.metro.launcher.core.RomLogRecord
import app.metro.launcher.core.RomRef
import app.metro.launcher.core.RomRoot
import app.metro.launcher.core.RomSystemStatus
import app.metro.launcher.core.RunningRom
import app.metro.launcher.core.SettingsStore
import app.metro.launcher.core.SoundPlayer
import app.metro.launcher.core.StatsSnapshot
import app.metro.launcher.core.StatusSource
import app.metro.launcher.core.StorageInfo
import app.metro.launcher.core.StoreSlot
import app.metro.launcher.core.SystemDef
import app.metro.launcher.core.SystemStatus
import app.metro.launcher.core.TileArt
import app.metro.launcher.core.TileArtLoader
import app.metro.launcher.core.UiSound
import app.metro.launcher.core.UsageSource
import app.metro.launcher.data.apps.AppEntryComparator
import app.metro.launcher.data.backdrop.BackdropPainter
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

/**
 * In-memory [AppGraph] for `@Preview`s only: a handful of fake apps, flat-colour art, silent sounds, and stores that
 * keep their state in memory. Never use it at runtime.
 */
object PreviewGraph : AppGraph {
    override val isRp6: Boolean = true
    private val sampleApps = listOf(
        "Starfall" to true, "Kart Rush" to true, "Netflix" to false, "Spotify" to false, "Block Quest" to true,
        "Chrome" to false, "Retro Arch" to true, "YouTube" to false, "Files" to false,
    ).mapIndexed { i, (name, game) ->
        AppEntry(previewKey(name.lowercase().replace(" ", "")), "com.example.${name.lowercase()}", name, i > 7, game, i * 1000L, i * 2000L)
    }

    private val artColors = listOf(
        Color(0xFF107C10), Color(0xFF0063B1), Color(0xFFE81123), Color(0xFF1DB954), Color(0xFF744DA9), Color(0xFFDA3B01),
    )

    /** Two ROMs (a Switch game and a Vita title) so previews show ROM tiles, their menu and their emulator icon. */
    private val sampleRoms = listOf(
        AppEntry(
            key = AppKey("rom:switch/Starfall Odyssey [0100000000010000][v0].nsp"),
            packageName = "",
            label = "Starfall Odyssey",
            isSystem = false,
            isGame = true,
            firstInstallTime = 1_700_000_000_000L,
            lastUpdateTime = 1_700_000_000_000L,
            rom = RomRef("switch", 6_442_450_944L, "com.example.eden"),
        ),
        AppEntry(
            key = AppKey("rom:psvita/PCSG00042"),
            packageName = "",
            label = "Sky Drifter",
            isSystem = false,
            isGame = true,
            firstInstallTime = 1_700_100_000_000L,
            lastUpdateTime = 1_700_100_000_000L,
            rom = RomRef("psvita", 2_147_483_648L, "com.example.vita3k"),
        ),
    )

    override val apps = object : AppRepository {
        override val apps: StateFlow<List<AppEntry>> =
            MutableStateFlow((sampleApps + sampleRoms).sortedWith(AppEntryComparator))
        override fun launch(key: AppKey) = true
        override fun openAppInfo(key: AppKey) = Unit
        override fun requestUninstall(key: AppKey) = Unit
    }

    /** In-memory [RomLibrary]: the two sample ROMs, no roots and no IO. */
    override val roms = object : RomLibrary {
        override val entries: StateFlow<List<AppEntry>?> = MutableStateFlow(sampleRoms)
        override val portPrefixes: StateFlow<List<String>> = MutableStateFlow(emptyList())
        override val roots: StateFlow<List<RomRoot>> = MutableStateFlow(emptyList())
        override val systems: StateFlow<List<RomSystemStatus>> = MutableStateFlow(
            listOf(
                RomSystemStatus(
                    SystemDef("switch", "Switch", listOf("switch"), setOf(".nsp", ".xci"), null, listOf("eden")),
                    sampleRoms.count { it.rom?.system == "switch" },
                    listOf(Emulator("eden", "com.example.eden", "Eden")),
                    Emulator("eden", "com.example.eden", "Eden"),
                ),
                RomSystemStatus(
                    SystemDef("psvita", "PS Vita", listOf("psvita"), setOf(".psvita"), null, listOf("vita3k")),
                    sampleRoms.count { it.rom?.system == "psvita" },
                    listOf(Emulator("vita3k", "com.example.vita3k", "Vita3K")),
                    Emulator("vita3k", "com.example.vita3k", "Vita3K"),
                ),
            ),
        )
        override val unlaunchable: StateFlow<Int> = MutableStateFlow(0)
        override val errors: StateFlow<List<DefError>> = MutableStateFlow(emptyList())
        override val scanning: StateFlow<Boolean> = MutableStateFlow(false)
        override fun load() = Unit
        override fun release() = Unit
        override fun initialFolderUri(): Uri? = null
        override suspend fun addRoot(treeUri: Uri) = false
        override suspend fun removeRoot(treeUri: String) = Unit
        override suspend fun refresh() = Unit
        override fun emulatorsFor(key: AppKey): List<Emulator> {
            val rom = sampleRoms.firstOrNull { it.key == key }?.rom ?: return emptyList()
            return listOf(Emulator("${rom.system}-emu", rom.emulatorPackage, rom.emulatorPackage))
        }
        override fun currentEmulator(key: AppKey): Emulator? = emulatorsFor(key).firstOrNull()
        override suspend fun setSystemDefault(system: String, emulator: Emulator?) = Unit
        override fun launch(key: AppKey) = true
        override fun playWith(key: AppKey, emulator: Emulator?) = true
        override suspend fun running(packageName: String): RunningRom? = null
        override fun markEnded(packageName: String) = Unit
        override suspend fun launchesSince(ms: Long): List<RomLogRecord> = emptyList()
        override fun emulatorArtKey(key: AppKey): AppKey? {
            val packageName = sampleRoms.firstOrNull { it.key == key }?.rom?.emulatorPackage ?: return null
            return AppKey("$packageName/.Main")
        }
    }

    override val art = object : TileArtLoader {
        override suspend fun load(key: AppKey, widthPx: Int, heightPx: Int) =
            TileArt(null, artColors[Math.floorMod(key.value.hashCode(), artColors.size)], ImageBitmap(1, 1))
        override fun clear() = Unit
    }

    override val library = object : LibraryStore {
        override val pins = MutableStateFlow(sampleApps.take(4).map { it.key })
        override val recents = MutableStateFlow(sampleApps.drop(2).take(6).map { it.key })
        override val hidden = MutableStateFlow(emptySet<AppKey>())
        override val gameOverrides = MutableStateFlow(emptyMap<AppKey, Boolean>())
        override suspend fun pin(key: AppKey) = pins.update { listOf(key) + (it - key) }
        override suspend fun unpin(key: AppKey) = pins.update { it - key }
        override suspend fun moveToFront(key: AppKey) = pins.update { if (key in it) listOf(key) + (it - key) else it }
        override suspend fun recordLaunch(key: AppKey) = recents.update { (listOf(key) + (it - key)).take(20) }
        override suspend fun prune(keep: (AppKey) -> Boolean) {
            pins.update { it.filter(keep) }
            recents.update { it.filter(keep) }
        }
        override suspend fun setHidden(key: AppKey, hidden: Boolean) = this.hidden.update { if (hidden) it + key else it - key }
        override suspend fun setGameOverride(key: AppKey, isGame: Boolean?) =
            gameOverrides.update { if (isGame == null) it - key else it + (key to isGame) }
    }

    override val settings = object : SettingsStore {
        override val prefs = MutableStateFlow(LauncherPrefs())
        override suspend fun update(transform: (LauncherPrefs) -> LauncherPrefs) = prefs.update(transform)
    }

    override val backgrounds = object : BackgroundStore {
        override val file = File("background.jpg")
        override suspend fun listFolder() = emptyList<Uri>()
        override suspend fun import(uri: Uri) = false
        override suspend fun clear() = Unit
    }

    override val status = object : StatusSource {
        override val status: StateFlow<SystemStatus> =
            MutableStateFlow(SystemStatus("9:41", "Tuesday, December 1", 76, false, listOf("com.example.chrome")))
    }

    override val device = object : DeviceControls {
        override val canWriteSettings = true
        override fun requestWriteSettings() = Unit
        override val brightness = MutableStateFlow(0.6f)
        override fun setBrightness(v: Float) { brightness.value = v }
        override val volume = MutableStateFlow(0.4f)
        override fun setVolume(v: Float) { volume.value = v }
        override fun openWifiPanel() = Unit
        override fun openBluetooth() = Unit
        override fun openAndroidSettings() = Unit
        override fun openHomeSettings() = Unit
        override fun expandNotifications() = false
        override fun expandQuickSettings() = false
        override fun isDefaultHome() = true
        override fun requestDefaultHome(activity: Activity) = Unit
        override fun openStore(slot: StoreSlot) = false
        override fun storeSlots() = StoreSlot.entries.toList()
    }

    override val perf = object : PerformanceController {
        override val support = MutableStateFlow(PerfSupport.DIRECT)
        override suspend fun refresh() = Unit
        override val mode = MutableStateFlow<PerfMode?>(PerfMode.STANDARD)
        override val fanMode = MutableStateFlow<FanMode?>(FanMode.SMART)
        override suspend fun set(mode: PerfMode): Boolean { this.mode.value = mode; return true }
        override suspend fun setFan(mode: FanMode): Boolean { fanMode.value = mode; return true }
        override fun openVendorUi() = false
    }

    override val usage = object : UsageSource {
        override val hasAccess = false
        override fun openAccessSettings() = Unit
        override suspend fun lastForegroundApp(excludingPackage: String): String? = null
        override suspend fun appSizeBytes(packageName: String): Long? = null
        override suspend fun storage(): StorageInfo? = null
        override suspend fun foregroundSession() = ForegroundSession("com.example.starfall", "Starfall", 1_700_000_000_000L)
        override suspend fun recentForegroundApps(excludingPackage: String, limit: Int) =
            sampleApps.take(limit).mapIndexed { i, entry ->
                app.metro.launcher.core.RecentAppRecord(
                    packageName = entry.packageName,
                    lastUsedMs = System.currentTimeMillis() - (i + 1) * 900_000L,
                    label = entry.label,
                )
            }
    }

    override val notifications = object : NotificationCenter {
        override val hasAccess = true
        override fun openAccessSettings() = Unit
        override val items = MutableStateFlow(
            listOf(MetroNotification("1", "com.example.chrome", "Chrome", "Download complete", "metro.apk", 0L, true)),
        )
        override fun open(key: String) = false
        override fun dismiss(key: String) = items.update { list -> list.filterNot { it.key == key } }
        override fun dismissAll() = items.update { list -> list.filterNot { it.clearable } }
    }

    override val sounds = object : SoundPlayer {
        override fun play(sound: UiSound) = Unit
    }

    /** Five weeks of varied play on the four sample games, folded by the real scoring function. */
    override val stats = object : PlayStats {
        private val today = LocalDate.now().toEpochDay()
        private val games = sampleApps.filter { it.isGame }.map { it.packageName }
        private val days = (0L until 36L).flatMap { back ->
            games.mapIndexedNotNull { i, id ->
                val minutes = ((back * 37 + i * 53) % 95) - 15 * i
                if (minutes > 0 && back % (i + 2) != 1L) DayPlay(today - back, id, minutes * 60_000) else null
            }
        }
        override val snapshot: StateFlow<StatsSnapshot?> =
            MutableStateFlow(app.metro.launcher.core.snapshot(days, games.toSet(), today, DayOfWeek.MONDAY))
        override suspend fun refresh(force: Boolean) = Unit
    }

    override val captures = object : CaptureSource {
        override val hasAccess = true
        override val permissions = emptyArray<String>()
        override fun recent(video: Boolean, limit: Int): Flow<List<Capture>> = flowOf(
            List(if (video) 2 else 3) { i ->
                Capture(Uri.parse("content://preview/${if (video) "video" else "image"}/$i"), video, 1_700_000_000_000L - i * 3_600_000L)
            }.take(limit),
        )
        override suspend fun thumbnail(c: Capture, widthPx: Int, heightPx: Int): ImageBitmap? = null
        override fun open(c: Capture) = false
    }

    override val nowPlaying = object : NowPlayingSource {
        val current = MutableStateFlow<NowPlaying?>(
            NowPlaying("com.example.spotify", "Spotify", "Midnight Drive", "The Night Shift", null, playing = true),
        )
        override val state: Flow<NowPlaying?> = current
        override fun playPause() = current.update { it?.copy(playing = !it.playing) }
        override fun next() = Unit
        override fun previous() = Unit
        override fun open() = false
    }

    override val profile = object : ProfileStore {
        override val pictureFile = File("profile.jpg")
        override suspend fun importPicture(uri: Uri) = false
        override suspend fun clearPicture() = Unit
    }

    override val backdrops = object : BackdropStore {
        private val designs = BackdropPainter.Design.entries
        override val count = designs.size
        override fun name(index: Int) = designs[index].title
        override suspend fun file(index: Int, accentArgb: Int) = File("backdrop_$index.webp")
    }

    override val power = object : PowerState {
        override val visible = MutableStateFlow(true)
        override fun setVisible(v: Boolean) { visible.value = v }
        override fun releaseMemory() = Unit
        override val overlayVisible = MutableStateFlow(false)
        override fun setOverlayVisible(v: Boolean) { overlayVisible.value = v }
        override val uiActive = MutableStateFlow(true)
    }

    override val guide = object : GuideService {
        override val isEnabled = false
        override fun openSettings() = Unit
        override val launcherResumed = true
        override fun setLauncherResumed(resumed: Boolean) = Unit
        override val launcherRequests = MutableSharedFlow<Unit>()
        override fun requestLauncherGuide() = Unit
        override val launcherSwitcherRequests = MutableSharedFlow<Unit>()
        override fun requestLauncherSwitcher() = Unit
        override suspend fun canCloseApps() = true
        override suspend fun closeApp(packageName: String) = true
    }

    override val retroid = object : RetroidControls {
        private val current = listOf(
            RetroidValue.HZ_120, RetroidValue.STYLE_XBOX, RetroidValue.TRIGGER_BOTH,
            RetroidValue.CHARGE_LIMIT_OFF, RetroidValue.BYPASS_OFF, RetroidValue.LED_ON,
        )
        override val settings = MutableStateFlow(
            RetroidControl.entries.map { c ->
                RetroidSetting(c, RetroidValue.entries.filter { it.control == c }, current.first { it.control == c })
            },
        )
        override suspend fun refresh() = Unit
        override suspend fun set(value: RetroidValue): Boolean {
            settings.update { list -> list.map { if (it.control == value.control) it.copy(current = value) else it } }
            return true
        }
    }
}

/**
 * [PreviewGraph] and a [LaunchZoomState] on a black backdrop, for `@Preview` functions. Density is left at the
 * preview's own so small preview canvases are not shrunk to 1080p design units; the default accent applies.
 */
@Composable
fun PreviewHost(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalAppGraph provides PreviewGraph,
        LocalLaunchZoom provides remember { LaunchZoomState() },
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { content() }
    }
}

private fun previewKey(name: String) = AppKey("com.example.$name/.Main")
