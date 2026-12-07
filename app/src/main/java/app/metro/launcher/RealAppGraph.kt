package app.metro.launcher

import android.content.Context
import android.os.Build
import app.metro.launcher.audio.SynthSoundPlayer
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.ContentRepository
import app.metro.launcher.core.Feature
import app.metro.launcher.core.GameArt
import app.metro.launcher.core.LanSetup
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.RemoteImages
import app.metro.launcher.core.RetroidControls
import app.metro.launcher.core.RomLibrary
import app.metro.launcher.core.SnapController
import app.metro.launcher.core.featureOn
import app.metro.launcher.core.isOn
import app.metro.launcher.core.isRetroidPocket6
import app.metro.launcher.core.isRom
import app.metro.launcher.data.apps.IconTileArtLoader
import app.metro.launcher.data.apps.LauncherAppRepository
import app.metro.launcher.data.art.GameArtStore
import app.metro.launcher.data.backdrop.BackdropFileStore
import app.metro.launcher.data.content.AndroidContentRepository
import app.metro.launcher.data.content.AndroidLinkOpener
import app.metro.launcher.data.img.RemoteImageCache
import app.metro.launcher.data.media.MediaStoreCaptures
import app.metro.launcher.data.media.SessionNowPlaying
import app.metro.launcher.data.net.Http
import app.metro.launcher.data.prefs.BackgroundFileStore
import app.metro.launcher.data.prefs.DataStoreLibraryStore
import app.metro.launcher.data.prefs.DataStoreSettingsStore
import app.metro.launcher.data.prefs.ProfileFileStore
import app.metro.launcher.data.prefs.metroDataStore
import app.metro.launcher.data.roms.AndroidRomLibrary
import app.metro.launcher.data.roms.GameAppRepository
import app.metro.launcher.data.usage.AndroidUsageSource
import app.metro.launcher.data.usage.UsagePlayStats
import app.metro.launcher.lan.LanServer
import app.metro.launcher.system.AndroidDeviceControls
import app.metro.launcher.system.AndroidGuideService
import app.metro.launcher.system.AndroidNotificationCenter
import app.metro.launcher.system.AndroidStatusSource
import app.metro.launcher.system.AppPowerState
import app.metro.launcher.system.FeatureEnforcer
import app.metro.launcher.system.MetroNotificationListener
import app.metro.launcher.system.PServer
import app.metro.launcher.system.RetroidPerformanceController
import app.metro.launcher.system.RootRetroidControls
import app.metro.launcher.system.snap.AndroidSnapController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/**
 * The production [AppGraph]. Only what the first frame needs is built at process start; everything else is built on
 * first use, so a start for the in-game Guide's accessibility service alone loads no app list and no art. Feature
 * sources ([stats], [captures], [nowPlaying], [retroid]) register nothing when built and are reached only while
 * their feature is on, so a feature that is off never builds its source.
 */
class RealAppGraph(
    context: Context,
    private val listenerVisibleOverride: Flow<Boolean>? = null,
    private val extraListenerWanted: Flow<Boolean> = flowOf(false),
    private val lockedPackages: Flow<Set<String>> = flowOf(emptySet()),
) : AppGraph {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override val isRp6: Boolean = isRetroidPocket6(Build.MANUFACTURER, Build.MODEL)

    override val library = DataStoreLibraryStore(app.metroDataStore, scope)
    override val settings = DataStoreSettingsStore(app.metroDataStore, scope)

    /** null until the first read, so the UI can wait for real prefs instead of flashing defaults. */
    val prefs: StateFlow<LauncherPrefs?> = settings.prefs.stateIn(scope, SharingStarted.Eagerly, null)

    private val artLazy = lazy {
        IconTileArtLoader(
            app,
            gameArt = { gameArt },
            // A ROM's tile falls back to its emulator's icon; game art itself stays keyed by the ROM.
            iconKey = { key -> if (key.isRom) roms.emulatorArtKey(key) else null },
        )
    }
    override val art by artLazy

    /** The launcher's own repository: the composite and the ROM library both read it. */
    private val launcherAppsLazy = lazy {
        LauncherAppRepository(
            app, library, scope, visible = power.visible,
            onPackageChanged = { if (artLazy.isInitialized()) artLazy.value.evict(it) },
        )
    }

    /**
     * Feature `roms`. Built on first read while the feature is on; the getter returns [RomLibrary.Off] otherwise, so an
     * off feature never reads prefs, definitions or the index.
     */
    private val romsLazy = lazy {
        AndroidRomLibrary(
            app,
            app.metroDataStore,
            launcherAppsLazy.value.apps,
            library,
            on = prefs.filterNotNull().featureOn(Feature.ROMS),
            visible = power.visible,
            scope = scope,
        )
    }
    override val roms: RomLibrary
        get() = if (on(Feature.ROMS)) romsLazy.value else RomLibrary.Off

    /** [apps] is the launcher's list merged with the ROMs; it stays lazy so the in-game Guide builds no list. */
    private val gameAppsLazy = lazy {
        GameAppRepository(launcherAppsLazy.value, { roms }, prefs.filterNotNull().featureOn(Feature.ROMS), scope)
    }
    override val apps by gameAppsLazy

    /** Releases the ROM entries for a DEEP sleep; only touches what was already built. */
    fun releaseRoms() {
        if (gameAppsLazy.isInitialized()) gameAppsLazy.value.release()
        if (romsLazy.isInitialized()) romsLazy.value.release()
    }

    /** Reloads the ROM index after a DEEP sleep; a no-op when the library was never built or the feature is off. */
    fun reloadRoms() {
        if (romsLazy.isInitialized() && on(Feature.ROMS)) romsLazy.value.load()
    }

    /**
     * True when [apps] is the list to draw: the feature is off, or ROM entries have been merged into the last list.
     * The feature check comes first so a ROMS-off start never holds the first frame on the composite's first emission.
     */
    val romsSettled: Boolean
        get() = !on(Feature.ROMS) || (gameAppsLazy.isInitialized() && gameAppsLazy.value.settled.value)

    suspend fun awaitRomsSettled() {
        if (!on(Feature.ROMS) || !gameAppsLazy.isInitialized()) return
        gameAppsLazy.value.settled.first { it }
    }

    private val soundsLazy = lazy { SynthSoundPlayer(app, settings, scope) }
    override val sounds by soundsLazy

    override val power = AppPowerState(onRelease = {
        if (artLazy.isInitialized()) artLazy.value.clear()
        if (soundsLazy.isInitialized()) soundsLazy.value.release()
        if (contentLazy.isInitialized()) contentLazy.value.release()
        if (imagesLazy.isInitialized()) imagesLazy.value.release()
        MetroNotificationListener.releaseCached()
    })

    override val notifications by lazy {
        AndroidNotificationCenter(app, prefs.filterNotNull().featureOn(Feature.NOTIFICATIONS), scope, lockedPackages)
    }
    override val status by lazy { AndroidStatusSource(app, notifications, power.visible, scope) }
    override val device by lazy { AndroidDeviceControls(app, power.uiActive, scope) }

    /** One root client for perf, Retroid controls and Close game, so all share its mutex and hang guard. */
    private val pserver by lazy { PServer() }
    override val perf by lazy { RetroidPerformanceController(pserver, device, scope) }
    override val guide by lazy { AndroidGuideService(app, pserver) }
    override val retroid: RetroidControls by lazy {
        if (isRp6) RootRetroidControls(pserver, app.contentResolver) else RetroidControls.Off
    }
    override val usage by lazy { AndroidUsageSource(app) }
    override val backgrounds by lazy { BackgroundFileStore(app, settings) }
    override val profile by lazy { ProfileFileStore(app, settings) }
    override val backdrops by lazy { BackdropFileStore(app) }

    private val statsLazy = lazy {
        UsagePlayStats(app, usage, apps, library, scope, roms = { if (on(Feature.ROMS)) romsLazy.value else null })
    }
    override val stats by statsLazy
    override val captures by lazy { MediaStoreCaptures(app) }
    override val nowPlaying by lazy { SessionNowPlaying(app, lockedPackages) }

    /**
     * Online content. Each member below is a getter, not a cached value: it reads the current prefs on every access
     * and returns the feature's `Off` object while the feature is off (or prefs are still unread), so an off feature's
     * class is never constructed and a later toggle-on builds it on the next read. The `by lazy` holders are touched
     * only from inside the `on(...)` branch. Release builds never allow cleartext ([BuildConfig.DEBUG] only).
     */
    private fun on(f: Feature) = prefs.value?.isOn(f) == true

    private val http by lazy { Http(allowLoopbackHttp = BuildConfig.DEBUG) }

    private val contentLazy = lazy { AndroidContentRepository(app, http, scope) }
    override val content: ContentRepository
        get() = if (on(Feature.STORE_ONLINE) || on(Feature.NEWS)) contentLazy.value else ContentRepository.Off

    private val imagesLazy = lazy { RemoteImageCache(app, http) }
    override val images: RemoteImages
        get() = if (on(Feature.STORE_ONLINE) || on(Feature.NEWS) || on(Feature.GAME_ART)) imagesLazy.value else RemoteImages.Off

    override val links by lazy { AndroidLinkOpener(app) }

    private val gameArtLazy = lazy { GameArtStore(app, http) }
    override val gameArt: GameArt
        get() = if (on(Feature.GAME_ART)) gameArtLazy.value else GameArt.Off

    private val lanLazy = lazy { LanServer(
            app,
            gameArt = { gameArt },
            content = { content },
            accentArgb = { (prefs.value ?: LauncherPrefs()).accentArgb },
        ) }
    override val lan: LanSetup
        get() = if (on(Feature.LAN_SETUP)) lanLazy.value else LanSetup.Off

    private val snapLazy = lazy { AndroidSnapController(app, apps, usage, library) }
    override val snap: SnapController
        get() = if (on(Feature.SNAP)) snapLazy.value else SnapController.Off

    init {
        FeatureEnforcer(
            app, prefs.filterNotNull(), power.visible,
            wipeStats = {
                if (statsLazy.isInitialized()) statsLazy.value.wipe()
                else withContext(Dispatchers.IO) { UsagePlayStats.deleteFiles(app) }
            },
            reloadStats = { stats.refresh() },
            wipeContent = { area ->
                if (contentLazy.isInitialized()) contentLazy.value.wipe(area)
                else withContext(Dispatchers.IO) { FeatureEnforcer.deleteContentFiles(app, area) }
            },
            wipeImages = {
                if (imagesLazy.isInitialized()) imagesLazy.value.wipe()
                else withContext(Dispatchers.IO) { FeatureEnforcer.deleteImageFiles(app) }
            },
            wipeArt = {
                if (gameArtLazy.isInitialized()) gameArtLazy.value.wipe()
                else withContext(Dispatchers.IO) { FeatureEnforcer.deleteArtFiles(app) }
            },
            wipeRoms = {
                if (romsLazy.isInitialized()) romsLazy.value.wipe()
                else withContext(Dispatchers.IO) { AndroidRomLibrary.deleteFiles(app) }
            },
            listenerVisible = listenerVisibleOverride ?: power.visible,
            extraListenerWanted = extraListenerWanted,
        ).start(scope)
    }
}
