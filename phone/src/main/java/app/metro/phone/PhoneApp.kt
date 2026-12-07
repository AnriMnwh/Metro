package app.metro.phone

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.net.toUri
import app.metro.core.apps.CoreAppCatalog
import app.metro.core.apps.MonochromeIconLoader
import app.metro.core.audio.CoreSoundPlayer
import app.metro.core.io.Http
import app.metro.core.model.AppKey
import app.metro.core.model.Capture
import app.metro.core.model.LiveProgressNotification
import app.metro.core.model.MetroNotification
import app.metro.core.model.NowPlaying
import app.metro.core.system.CoreClockBattery
import app.metro.core.system.CoreMediaStore
import app.metro.core.system.CoreNotificationMapper
import app.metro.core.system.CoreSessionNowPlaying
import app.metro.core.system.CoreSystemActions
import app.metro.core.system.MetroHaptics
import app.metro.core.system.NotificationHub
import app.metro.phone.data.AppLaunchHistoryStore
import app.metro.phone.data.BriefingEngine
import app.metro.phone.data.CalendarAgendaSource
import app.metro.phone.data.DailyBriefingDigest
import app.metro.phone.data.OnDeviceAiRuntime
import app.metro.phone.data.PeopleContactsSource
import app.metro.phone.data.PhoneSettingsStore
import app.metro.phone.data.ScreenTimeSource
import app.metro.phone.data.StartLayoutStore
import app.metro.phone.data.WeatherSource
import app.metro.phone.model.TileKind
import app.metro.phone.system.BiometricGate
import app.metro.phone.system.PhoneLanCloneServer
import app.metro.phone.system.PhoneNotificationListener
import app.metro.phone.system.PhoneWidgetController
import app.metro.phone.system.SmartCloneMapper
import app.metro.phone.ui.components.extractWallpaperAccentPalette
import app.metro.phone.ui.theme.UnfoldedLayoutMode
import app.metro.phone.ui.theme.WallpaperStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class PhoneGraph(
    context: Context,
    private val notificationHub: NotificationHub = PhoneNotificationListener.hub,
    private val notificationListenerClass: Class<out android.service.notification.NotificationListenerService> = PhoneNotificationListener::class.java,
) {
    private val app = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()
    fun setVisible(v: Boolean) {
        _visible.value = v
    }

    val notifHub: NotificationHub get() = notificationHub

    val settings = PhoneSettingsStore(app, scope)
    val layouts = StartLayoutStore(app.filesDir, scope)
    val aiRuntime = OnDeviceAiRuntime(app, settings, scope)
    val launchHistory = AppLaunchHistoryStore(app.filesDir, scope)
    val icons = MonochromeIconLoader(app)
    val haptics = MetroHaptics(app)
    val biometrics = BiometricGate(app)

    private val _aiBriefing = MutableStateFlow<DailyBriefingDigest?>(null)
    val aiBriefing: StateFlow<DailyBriefingDigest?> = _aiBriefing.asStateFlow()
    private val _aiBriefingLoading = MutableStateFlow(false)
    val aiBriefingLoading: StateFlow<Boolean> = _aiBriefingLoading.asStateFlow()
    private val _aiBriefingFailed = MutableStateFlow(false)
    val aiBriefingFailed: StateFlow<Boolean> = _aiBriefingFailed.asStateFlow()
    private var lastBriefingSignature: String = ""
    private var lastPrivacySignature: String = ""
    private var briefingJob: kotlinx.coroutines.Job? = null

    fun recordAppLaunch(key: AppKey, isPrivateSpace: Boolean = false) {
        if (isPrivateSpace) return
        if (key in lockedAppKeys.value) return
        val pkg = key.value.substringBefore('/')
        if (pkg in lockedPackages.value) return
        if (BriefingEngine.isSensitivePackage(pkg)) return
        launchHistory.recordLaunch(key)
    }

    fun refreshAiBriefingIfNeeded(hour24: Int, force: Boolean = false) {
        val prefs = settings.prefs.value
        if (!prefs.aiFeaturesEnabled || !prefs.aiDailyBriefing || !aiRuntime.isInferenceReady) {
            briefingJob?.cancel()
            briefingJob = null
            _aiBriefing.value = null
            _aiBriefingLoading.value = false
            _aiBriefingFailed.value = false
            lastBriefingSignature = ""
            lastPrivacySignature = ""
            return
        }
        val lockedNow = lockedPackages.value
        val privSerials = privateSpaceSerials.value
        val privacySig = "${prefs.hideNotificationBody}#${lockedNow.sorted().joinToString(",")}#${privSerials.sorted().joinToString(",")}"
        if (privacySig != lastPrivacySignature) {
            // Immediately wipe any previous unredacted digest so locked/hidden text never lingers during regeneration
            _aiBriefing.value = null
            lastPrivacySignature = privacySig
        }
        val sig = BriefingEngine.buildSignature(
            prefs = prefs,
            notifications = notifications.value,
            agenda = calendar.upcoming.value,
            weather = weather.weather.value,
            lockedPackages = lockedNow,
            hour24 = hour24,
            privateSpaceSerials = privSerials,
        )
        if (!force && sig == lastBriefingSignature && (_aiBriefing.value != null || _aiBriefingLoading.value)) return
        lastBriefingSignature = sig
        briefingJob?.cancel()
        _aiBriefingLoading.value = true
        _aiBriefingFailed.value = false
        briefingJob = scope.launch {
            val digest = BriefingEngine.generateOnDeviceDigest(
                runtime = aiRuntime,
                prefs = settings.prefs.value,
                notifications = notifications.value,
                agenda = calendar.upcoming.value,
                weather = weather.weather.value,
                lockedPackages = lockedPackages.value,
                hour24 = hour24,
                privateSpaceSerials = privateSpaceSerials.value,
            )
            if (lastBriefingSignature == sig) {
                _aiBriefingLoading.value = false
                _aiBriefing.value = digest
                _aiBriefingFailed.value = digest == null
            }
        }
    }

    /** Suspends until an on-device briefing refresh completes, returning the resulting digest (or null). */
    suspend fun awaitRefreshAiBriefing(hour24: Int, force: Boolean = true): DailyBriefingDigest? {
        refreshAiBriefingIfNeeded(hour24, force = force)
        briefingJob?.join()
        return _aiBriefing.value
    }

    /** Unified biometrically locked app keys across BOTH Cover and Inner layouts (Apps, App Pairs, Live Folders). */
    val lockedAppKeys: StateFlow<Set<AppKey>> = combine(layouts.coverTiles, layouts.innerTiles) { c, i ->
        StartLayoutStore.lockedAppKeysFor(c, i)
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    val lockedPackages: StateFlow<Set<String>> = combine(layouts.coverTiles, layouts.innerTiles) { c, i ->
        StartLayoutStore.lockedPackagesFor(c, i)
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** True whenever ANY tile on either Cover or Inner Start has a biometric lock (including system hubs, shortcuts, folders). */
    val hasAnyLockedTile: StateFlow<Boolean> = combine(layouts.coverTiles, layouts.innerTiles) { c, i ->
        c.any { it.biometricLocked } || i.any { it.biometricLocked }
    }.stateIn(scope, SharingStarted.Eagerly, false)

    val catalog = CoreAppCatalog(
        context = app,
        scope = scope,
        visible = visible,
        includeAllProfiles = true,
        onPackageChanged = { pkg -> icons.evictPackage(pkg) },
        onAppsSnapshot = { list -> layouts.ensureSeeded(list) },
    )

    val privateSpaceSerials: StateFlow<Set<Long>> = catalog.apps
        .map { list -> list.filter { it.isPrivateSpace }.mapTo(HashSet()) { it.userSerial } }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    val sounds = CoreSoundPlayer(
        context = app,
        soundsEnabled = settings.prefs.map { it.soundsOn }.distinctUntilChanged(),
        scope = scope,
    )

    val clockBattery = CoreClockBattery(app, visible, scope)
    val actions = CoreSystemActions(app, visible, scope)
    val http = Http(userAgent = "MetroStart")

    private val notifLabelCache = HashMap<String, String>()
    val notifications: StateFlow<List<MetroNotification>> = notificationHub.active
        .map { list -> CoreNotificationMapper.mapActive(app, list, notifLabelCache) }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    /** Profile-isolated notifications keyed by `"packageName#userSerial"` so Work/Personal twins never leak across profiles. */
    val notificationsByPackage: StateFlow<Map<String, List<MetroNotification>>> = notifications
        .map { list -> list.groupBy { "${it.packageName}#${it.userSerial}" } }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), emptyMap())

    val liveProgressByPackage: StateFlow<Map<String, LiveProgressNotification>> = notificationHub.active
        .map { list -> CoreNotificationMapper.mapOngoingProgress(app, list) }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), emptyMap())

    val hasNotificationAccess: Boolean
        get() = CoreNotificationMapper.hasAccess(app)

    fun openNotificationAccessSettings() =
        CoreNotificationMapper.openAccessSettings(app, notificationListenerClass)

    private val liveRefreshTrigger = MutableStateFlow(0)

    val nowPlaying = CoreSessionNowPlaying(
        context = app,
        listenerComponent = ComponentName(app, notificationListenerClass),
        maxArtWidth = 640,
        maxArtHeight = 640,
        refreshTrigger = liveRefreshTrigger,
        activeNotifications = notificationHub.active,
        visible = visible,
    )

    /** Single shared, visibility-gated NowPlaying stream that automatically masks biometrically locked media apps! */
    val nowPlayingState: StateFlow<NowPlaying?> = combine(nowPlaying.state, lockedPackages) { np, locked ->
        if (np != null && np.packageName in locked) null else np
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000L), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val recentPhotos: Flow<List<Capture>> = CoreMediaStore.observeMedia(
        context = app,
        video = false,
        limit = 14,
        refreshTrigger = liveRefreshTrigger,
    )

    /** Bounded in-memory LRU cache for Photos Live Tile thumbnails so 4.8s ticks never thrash MediaStore/disk! */
    val photoThumbCache = object : LruCache<Uri, ImageBitmap>(12) {}

    /** Bounded in-memory LRU cache for custom per-tile photos (`phone/tile_art/<id>.jpg`). */
    val tileArtCache = object : LruCache<String, ImageBitmap>(16) {}

    val calendar = CalendarAgendaSource(app)
    val weather = WeatherSource(app, http)
    val people = PeopleContactsSource(app)
    val screenTime = ScreenTimeSource(app)

    private val hasPinnedWidgets: Flow<Boolean> = combine(layouts.coverTiles, layouts.innerTiles) { c, i ->
        c.any { it.kind is TileKind.Widget } || i.any { it.kind is TileKind.Widget }
    }.distinctUntilChanged()

    val widgets = PhoneWidgetController(app, visible, scope, hasPinnedWidgets)

    val lanClone = PhoneLanCloneServer(
        wallpaperFile = settings.wallpaperFile,
        buildBundleJson = { buildCloneBundleJson() },
        scope = scope,
    )

    init {
        scope.launch {
            settings.prefs
                .map { it.iconPackPackage }
                .distinctUntilChanged()
                .collect { pkg -> icons.setIconPack(pkg) }
        }
    }

    fun refreshLiveSources(
        forceWeather: Boolean = false,
        forceContacts: Boolean = false,
        forceAll: Boolean = false,
    ) {
        liveRefreshTrigger.update { it + 1 }
        scope.launch {
            val p = settings.prefs.value
            val allTiles = layouts.coverTiles.value + layouts.innerTiles.value
            val panoramaActive = p.unfoldedMode == UnfoldedLayoutMode.START_PLUS_PANORAMA_HUB
            val needCalendar = forceAll || panoramaActive || allTiles.isEmpty() ||
                allTiles.any { it.kind is TileKind.Calendar || it.kind is TileKind.DailyBriefing }
            val needPeople = forceAll || forceContacts || allTiles.isEmpty() ||
                allTiles.any { it.kind is TileKind.PeopleHub }
            val needScreenTime = forceAll || allTiles.any { it.kind is TileKind.ScreenTime }
            val needWeather = forceAll || forceWeather || panoramaActive || allTiles.isEmpty() ||
                allTiles.any { it.kind is TileKind.Weather || it.kind is TileKind.DailyBriefing }

            if (needCalendar) calendar.refresh(lookaheadDays = p.calendarLookaheadDays)
            if (needPeople) people.refresh(force = forceContacts)
            if (needScreenTime) screenTime.refresh()
            if (needWeather) {
                weather.loadCachedOrFetch(
                    city = p.weatherCity,
                    lat = p.weatherLat,
                    lon = p.weatherLon,
                    celsius = p.useCelsius,
                    force = forceWeather,
                )
            }
        }
    }

    /** Releases transient bitmap caches when Metro is hidden or under memory pressure (`onTrimMemory`). */
    fun releaseMemory(aggressive: Boolean = false) {
        photoThumbCache.evictAll()
        tileArtCache.evictAll()
        if (aggressive) {
            icons.clear()
            aiRuntime.releaseLoadedModelMemory()
        } else {
            icons.trimToHalf()
        }
    }

    suspend fun buildCloneBundleJson(): String {
        val p = settings.prefs.value
        val coverJson = StartLayoutStore.encodeTiles(layouts.coverTiles.value)
        val innerJson = StartLayoutStore.encodeTiles(layouts.innerTiles.value)
        return JSONObject()
            .put("schema", 3)
            .put("accentArgb", p.accentArgb)
            .put("lightTheme", p.lightTheme)
            .put("wallpaperStyle", p.wallpaperStyle.name)
            .put("unfoldedMode", p.unfoldedMode.name)
            .put("tileGapDp", p.tileGapDp)
            .put("coverColumns", p.coverColumns)
            .put("prefs", JSONObject(settings.exportPrefsJson(p)))
            .put("cover", JSONArray(coverJson))
            .put("inner", JSONArray(innerJson))
            .toString()
    }

    suspend fun importFromLanPeer(rawLink: String): String {
        val fetched = PhoneLanCloneServer.fetchFromPeer(app, rawLink, settings.wallpaperFile)
            ?: return "Could not reach peer on local Wi-Fi. Ensure both phones are on the same network."
        val (root, gotWallpaper) = fetched
        val installed = catalog.apps.value
        val keepGhosts = settings.prefs.value.keepClonePlaceholders

        val coverIncoming = root.optJSONArray("cover")?.toString()?.let { StartLayoutStore.decodeTiles(it, regenerateIds = true) }.orEmpty()
        val innerIncoming = root.optJSONArray("inner")?.toString()?.let { StartLayoutStore.decodeTiles(it, regenerateIds = true) }.orEmpty()

        val coverReport = SmartCloneMapper.remapTilesForDevice(coverIncoming, installed, keepGhosts)
        val innerReport = SmartCloneMapper.remapTilesForDevice(innerIncoming, installed, keepGhosts)
        layouts.replaceBothLayouts(coverReport.tiles, innerReport.tiles) { wid -> widgets.deleteId(wid) }

        val fullPrefsObj = root.optJSONObject("prefs")
        if (fullPrefsObj != null) {
            settings.applyPrefsJson(fullPrefsObj.toString())
        }
        val clonedPalette = if (gotWallpaper) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                extractWallpaperAccentPalette(settings.wallpaperFile, maxColors = 6)
                    .joinToString(",") { argb -> String.format("%08X", argb) }
            }
        } else {
            null
        }
        settings.update { cur ->
            cur.copy(
                accentArgb = if (fullPrefsObj == null && root.opt("accentArgb") is Number) root.optInt("accentArgb", cur.accentArgb) else cur.accentArgb,
                lightTheme = if (fullPrefsObj == null) root.optBoolean("lightTheme", cur.lightTheme) else cur.lightTheme,
                wallpaperStyle = if (fullPrefsObj == null) runCatching { WallpaperStyle.valueOf(root.optString("wallpaperStyle")) }.getOrDefault(cur.wallpaperStyle) else cur.wallpaperStyle,
                unfoldedMode = if (fullPrefsObj == null) runCatching { UnfoldedLayoutMode.valueOf(root.optString("unfoldedMode")) }.getOrDefault(cur.unfoldedMode) else cur.unfoldedMode,
                tileGapDp = if (fullPrefsObj == null) root.optInt("tileGapDp", cur.tileGapDp).coerceIn(0, 10) else cur.tileGapDp,
                coverColumns = if (fullPrefsObj == null) root.optInt("coverColumns", cur.coverColumns).let { if (it in setOf(4, 6, 8)) it else cur.coverColumns } else cur.coverColumns,
                hasWallpaper = if (gotWallpaper) true else cur.hasWallpaper,
                wallpaperVersion = if (gotWallpaper) cur.wallpaperVersion + 1 else cur.wallpaperVersion,
                wallpaperPaletteCsv = clonedPalette ?: cur.wallpaperPaletteCsv,
            )
        }
        return "Cloned! ${coverReport.exactMatches} matched, ${coverReport.oemRemapped} OEM-mapped, ${coverReport.ghostPlaceholders} install placeholders."
    }

    fun openPlayStorePackage(packageName: String) {
        if (!SmartCloneMapper.VALID_PACKAGE_REGEX.matches(packageName)) return
        val encoded = Uri.encode(packageName)
        val market = Intent(Intent.ACTION_VIEW, "market://details?id=$encoded".toUri())
        val web = Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$encoded".toUri())
        if (!actions.start(market)) actions.start(web)
    }
}

val LocalPhoneGraph = staticCompositionLocalOf<PhoneGraph> { error("PhoneGraph not provided") }

class PhoneApp : Application() {
    lateinit var graph: PhoneGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = PhoneGraph(this)
    }
}
