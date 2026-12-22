package app.metro.launcher.core

import android.app.Activity
import android.net.Uri
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val AlwaysSettled: StateFlow<Boolean> = MutableStateFlow(true)

interface AppRepository {
    /** Collator-sorted by label, updated live on package changes. */
    val apps: StateFlow<List<AppEntry>>

    /** False while ROM entries are still loading or re-merging; always true when ROMs are off. */
    val settled: StateFlow<Boolean> get() = AlwaysSettled

    /** Starts the app and records the launch in the library history. */
    fun launch(key: AppKey): Boolean
    fun openAppInfo(key: AppKey)
    fun requestUninstall(key: AppKey)
}

interface TileArtLoader {
    /** Art for a [widthPx] x [heightPx] tile; wide tiles get a background at their own aspect and a smaller foreground. */
    suspend fun load(key: AppKey, widthPx: Int, heightPx: Int): TileArt

    /** Drops every cached bitmap (tiles still composed keep theirs until disposed). */
    fun clear()
}

interface LibraryStore {
    /** Index 0 is the front (top-right of the Pins pane). */
    val pins: Flow<List<AppKey>>

    /** Newest first, at most 20. */
    val recents: Flow<List<AppKey>>
    suspend fun pin(key: AppKey)
    suspend fun unpin(key: AppKey)
    suspend fun moveToFront(key: AppKey)
    suspend fun recordLaunch(key: AppKey)

    /** Drops pins, recents, hidden flags and game overrides for keys [keep] returns false for. */
    suspend fun prune(keep: (AppKey) -> Boolean)

    val hidden: Flow<Set<AppKey>>
    suspend fun setHidden(key: AppKey, hidden: Boolean)

    val gameOverrides: Flow<Map<AppKey, Boolean>>

    /** `null` clears the override so the ApplicationInfo category applies again. */
    suspend fun setGameOverride(key: AppKey, isGame: Boolean?)
}

interface SettingsStore {
    val prefs: Flow<LauncherPrefs>
    suspend fun update(transform: (LauncherPrefs) -> LauncherPrefs)
}

interface BackgroundStore {
    /** filesDir/background.jpg */
    val file: File

    /** Images under Pictures/Metro/Backgrounds; empty if none or without READ_MEDIA_IMAGES. */
    suspend fun listFolder(): List<Uri>

    /** Decodes, downscales to at most 1920x1080, writes [file], sets hasBackground and bumps backgroundVersion. */
    suspend fun import(uri: Uri): Boolean
    suspend fun clear()
}

interface StatusSource {
    val status: StateFlow<SystemStatus>
}

enum class StoreSlot { HOME, GAMES, APPS, MOVIES_TV, MUSIC, SEARCH, REDEEM }

interface DeviceControls {
    val canWriteSettings: Boolean
    fun requestWriteSettings()

    /** 0..1 */
    val brightness: StateFlow<Float>
    fun setBrightness(v: Float)

    /** STREAM_MUSIC, 0..1 */
    val volume: StateFlow<Float>
    fun setVolume(v: Float)

    fun openWifiPanel()
    fun openBluetooth()
    fun openAndroidSettings()
    fun openHomeSettings()
    fun expandNotifications(): Boolean
    fun expandQuickSettings(): Boolean
    fun isDefaultHome(): Boolean
    fun requestDefaultHome(activity: Activity)
    fun openStore(slot: StoreSlot): Boolean
    fun storeSlots(): List<StoreSlot>
}

interface UsageSource {
    val hasAccess: Boolean
    fun openAccessSettings()
    suspend fun lastForegroundApp(excludingPackage: String): String?
    suspend fun appSizeBytes(packageName: String): Long?
    suspend fun storage(): StorageInfo?

    /** The app in front now (never Metro, a launcher or Recents) and when its current session began; null without access or when nothing is in front. */
    suspend fun foregroundSession(): ForegroundSession?

    /** Launchable non-HOME apps resumed recently, newest first; empty without usage access. */
    suspend fun recentForegroundApps(excludingPackage: String, limit: Int = 12): List<RecentAppRecord> = emptyList()
}

interface NotificationCenter {
    val hasAccess: Boolean
    fun openAccessSettings()

    /** Newest first. */
    val items: StateFlow<List<MetroNotification>>
    fun open(key: String): Boolean
    fun dismiss(key: String)
    fun dismissAll()
}

typealias SoundPlayer = app.metro.core.model.SoundPlayer

interface PerformanceController {
    /** Starts at the non-root fallback; becomes DIRECT once a [refresh] reads a valid mode. */
    val support: StateFlow<PerfSupport>

    /** Re-reads mode and fan and re-probes [support]. Call when the Guide opens. */
    suspend fun refresh()
    val mode: StateFlow<PerfMode?>

    /** false → the caller falls back to [openVendorUi]. */
    suspend fun set(mode: PerfMode): Boolean

    /** null when the fan setting cannot be read. */
    val fanMode: StateFlow<FanMode?>

    /** false → the caller falls back to [openVendorUi]. */
    suspend fun setFan(mode: FanMode): Boolean
    fun openVendorUi(): Boolean
}

/** Feature `play_stats`. */
interface PlayStats {
    /** null without usage access (or before the first [refresh]). */
    val snapshot: StateFlow<StatsSnapshot?>

    /** Folds new usage events into the stats file (throttled to 10 minutes unless [force] is true). */
    suspend fun refresh(force: Boolean = false)
}

/** Feature `captures`. */
interface CaptureSource {
    val hasAccess: Boolean

    /** Runtime permissions to request on first use. */
    val permissions: Array<String>

    /** Newest first. Cold: observes MediaStore only while collected; empty without access. */
    fun recent(video: Boolean, limit: Int): Flow<List<Capture>>
    suspend fun thumbnail(c: Capture, widthPx: Int, heightPx: Int): ImageBitmap?
    fun open(c: Capture): Boolean
}

/** Feature `now_playing`; needs notification access. */
interface NowPlayingSource {
    /** Cold: registers its session callbacks only while collected; null when nothing is playing or without access. */
    val state: Flow<NowPlaying?>
    fun playPause()
    fun next()
    fun previous()
    fun open(): Boolean
}

interface ProfileStore {
    /** filesDir/profile.jpg, 256x256; absent → monogram. */
    val pictureFile: File

    /** Centre-crops and scales to 256x256, writes [pictureFile] and bumps [LauncherPrefs.profilePictureVersion]. */
    suspend fun importPicture(uri: Uri): Boolean
    suspend fun clearPicture()
}

/** Original procedural backdrops, tinted from the accent. */
interface BackdropStore {
    val count: Int
    fun name(index: Int): String

    /** A 960x411 image for the band, drawn scaled x2; generated off the main thread on first request. */
    suspend fun file(index: Int, accentArgb: Int): File
}

interface PowerState {
    /** Between the activity's onStart and onStop. Clock, battery, brightness, volume and the listener run only while true. */
    val visible: StateFlow<Boolean>
    fun setVisible(v: Boolean)

    /** Drops tile art, the sound pool and cached notifications; safe to call at any time. */
    fun releaseMemory()

    /** True while the in-game Guide overlay window is attached. */
    val overlayVisible: StateFlow<Boolean>
    fun setOverlayVisible(v: Boolean)

    /** visible || overlayVisible. Brightness and volume observers run only while true; clock, listener rebind stay on `visible`. */
    val uiActive: StateFlow<Boolean>
}

interface AppGraph {
    val isRp6: Boolean get() = false
    val apps: AppRepository
    val art: TileArtLoader
    val library: LibraryStore
    val settings: SettingsStore
    val backgrounds: BackgroundStore
    val status: StatusSource
    val device: DeviceControls
    val perf: PerformanceController
    val usage: UsageSource
    val notifications: NotificationCenter
    val sounds: SoundPlayer

    /** Feature sources: reach them only through [gate] so they are never built while their feature is off. */
    val stats: PlayStats
    val captures: CaptureSource
    val nowPlaying: NowPlayingSource
    val profile: ProfileStore
    val backdrops: BackdropStore
    val power: PowerState
    val guide: GuideService

    /** Feature `retroid_controls`: reach it only when the feature is on; never built otherwise. */
    val retroid: RetroidControls

    /** Phase 2c feature sources. Each defaults to its permanent feature-off state; reach them only through [gate]. */
    val content: ContentRepository get() = ContentRepository.Off
    val images: RemoteImages get() = RemoteImages.Off
    val links: LinkOpener get() = LinkOpener.Off
    val gameArt: GameArt get() = GameArt.Off
    val lan: LanSetup get() = LanSetup.Off
    val snap: SnapController get() = SnapController.Off

    /** Feature `roms`: the ROM side of the list. Reached only through the composite or while the feature is on. */
    val roms: RomLibrary get() = RomLibrary.Off
}

val LocalAppGraph = staticCompositionLocalOf<AppGraph> { error("no graph") }
