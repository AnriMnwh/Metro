package app.metro.phone.data

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.metro.core.io.ImageImporter
import app.metro.core.ui.TileTextColor
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.ScreenPosture
import app.metro.phone.ui.components.extractWallpaperAccentPalette
import app.metro.phone.ui.theme.AllAppsViewMode
import app.metro.phone.ui.theme.EmptySpaceDoubleTap
import app.metro.phone.ui.theme.FocusProfile
import app.metro.phone.ui.theme.HeaderEra
import app.metro.phone.ui.theme.HomeButtonAction
import app.metro.phone.ui.theme.LaunchTransitionStyle
import app.metro.phone.ui.theme.LiveTileCadence
import app.metro.phone.ui.theme.NotificationBadgeStyle
import app.metro.phone.ui.theme.SwipeDownGesture
import app.metro.phone.ui.theme.TileLabelMode
import app.metro.phone.ui.theme.UnfoldedLayoutMode
import app.metro.phone.ui.theme.WallpaperStyle
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

class PhoneSettingsStore(
    private val context: Context,
    scope: CoroutineScope,
) {
    val wallpaperFile: File = File(context.filesDir, "phone_start_wallpaper.jpg")
    val innerWallpaperFile: File = File(context.filesDir, "phone_start_wallpaper_inner.jpg")
    private val wallpaperMutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun wallpaperFileFor(posture: ScreenPosture): File =
        if (posture == ScreenPosture.UNFOLDED_INNER) innerWallpaperFile else wallpaperFile

    private val store: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = ioScope,
        produceFile = { File(context.filesDir, "datastore/phone_prefs.preferences_pb") },
    )

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    val prefs: StateFlow<PhonePrefs> = store.data
        .map(::decode)
        .onEach { _loaded.value = true }
        .stateIn(scope, SharingStarted.Eagerly, PhonePrefs())

    suspend fun update(transform: (PhonePrefs) -> PhonePrefs) {
        store.edit { mutable ->
            val next = transform(decode(mutable))
            encode(mutable, next)
        }
    }

    suspend fun importWallpaper(
        uri: Uri,
        targetPosture: ScreenPosture = ScreenPosture.COVER_OR_PHONE,
    ): Boolean = wallpaperMutex.withLock {
        val dest = wallpaperFileFor(targetPosture)
        if (!ImageImporter.importJpeg(context, uri, dest, maxWidth = 2560, maxHeight = 2560)) return false
        val extractedPalette = withContext(Dispatchers.IO) {
            extractWallpaperAccentPalette(dest, maxColors = 6)
                .joinToString(",") { argb -> String.format("%08X", argb) }
        }
        update { cur ->
            val nextStyle = if (cur.wallpaperStyle == WallpaperStyle.SOLID_CANVAS || cur.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER) {
                WallpaperStyle.WP81_CUTOUT_PARALLAX
            } else {
                cur.wallpaperStyle
            }
            if (targetPosture == ScreenPosture.UNFOLDED_INNER) {
                cur.copy(
                    separateFoldedUnfoldedWallpapers = true,
                    hasInnerWallpaper = true,
                    wallpaperStyle = nextStyle,
                    innerWallpaperVersion = cur.innerWallpaperVersion + 1,
                    innerWallpaperZoom = 1f,
                    innerWallpaperPanX = 0.5f,
                    innerWallpaperPanY = 0.5f,
                    wallpaperPaletteCsv = extractedPalette.ifEmpty { cur.wallpaperPaletteCsv },
                )
            } else {
                cur.copy(
                    hasWallpaper = true,
                    wallpaperStyle = nextStyle,
                    wallpaperVersion = cur.wallpaperVersion + 1,
                    wallpaperZoom = 1f,
                    wallpaperPanX = 0.5f,
                    wallpaperPanY = 0.5f,
                    wallpaperPaletteCsv = extractedPalette.ifEmpty { cur.wallpaperPaletteCsv },
                )
            }
        }
        true
    }

    suspend fun updateWallpaperTransform(
        targetPosture: ScreenPosture,
        zoom: Float,
        panX: Float,
        panY: Float,
        dim: Float,
    ) = wallpaperMutex.withLock {
        val z = if (zoom.isFinite()) zoom.coerceIn(1f, 3f) else 1f
        val px = if (panX.isFinite()) panX.coerceIn(0f, 1f) else 0.5f
        val py = if (panY.isFinite()) panY.coerceIn(0f, 1f) else 0.5f
        val d = if (dim.isFinite()) dim.coerceIn(0f, 0.85f) else 0.22f
        update { cur ->
            if (targetPosture == ScreenPosture.UNFOLDED_INNER) {
                cur.copy(
                    innerWallpaperZoom = z,
                    innerWallpaperPanX = px,
                    innerWallpaperPanY = py,
                    wallpaperDim = d,
                )
            } else {
                cur.copy(
                    wallpaperZoom = z,
                    wallpaperPanX = px,
                    wallpaperPanY = py,
                    wallpaperDim = d,
                )
            }
        }
    }

    suspend fun clearWallpaper(targetPosture: ScreenPosture = ScreenPosture.COVER_OR_PHONE) = wallpaperMutex.withLock {
        val target = wallpaperFileFor(targetPosture)
        val fallbackFile = if (targetPosture == ScreenPosture.UNFOLDED_INNER) wallpaperFile else innerWallpaperFile
        val fallbackPalette = withContext(Dispatchers.IO) {
            target.delete()
            if (fallbackFile.isFile) {
                extractWallpaperAccentPalette(fallbackFile, maxColors = 6)
                    .joinToString(",") { argb -> String.format("%08X", argb) }
            } else {
                ""
            }
        }
        update { cur ->
            if (targetPosture == ScreenPosture.UNFOLDED_INNER) {
                cur.copy(
                    hasInnerWallpaper = false,
                    innerWallpaperVersion = cur.innerWallpaperVersion + 1,
                    innerWallpaperZoom = 1f,
                    innerWallpaperPanX = 0.5f,
                    innerWallpaperPanY = 0.5f,
                    wallpaperPaletteCsv = if (cur.hasWallpaper) fallbackPalette else "",
                )
            } else {
                cur.copy(
                    hasWallpaper = false,
                    wallpaperVersion = cur.wallpaperVersion + 1,
                    wallpaperZoom = 1f,
                    wallpaperPanX = 0.5f,
                    wallpaperPanY = 0.5f,
                    wallpaperPaletteCsv = if (cur.hasInnerWallpaper) fallbackPalette else "",
                )
            }
        }
    }

    fun tileImageFile(tileId: String): File {
        val safe = tileId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(32).ifEmpty { "tile" }
        return File(context.filesDir, "phone/tile_art/$safe.jpg")
    }

    suspend fun importTileImage(tileId: String, uri: Uri): Boolean = wallpaperMutex.withLock {
        val target = tileImageFile(tileId)
        withContext(Dispatchers.IO) { target.parentFile?.mkdirs() }
        ImageImporter.importJpeg(context, uri, target, maxWidth = 1024, maxHeight = 1024)
    }

    suspend fun deleteTileImage(tileId: String) = withContext(Dispatchers.IO) {
        runCatching { tileImageFile(tileId).delete() }
        Unit
    }

    /** Exports theme, grid, geometry, gestures, and AI switches into portable JSON for Snapshots & Full Backups. */
    fun exportPrefsJson(p: PhonePrefs = prefs.value): String = JSONObject()
        .put("accentArgb", p.accentArgb)
        .put("dynamicSystemAccent", p.dynamicSystemAccent)
        .put("lightTheme", p.lightTheme)
        .put("headerEra", p.headerEra.name)
        .put("wallpaperStyle", p.wallpaperStyle.name)
        .put("launchTransition", p.launchTransition.name)
        .put("separateFoldedUnfoldedWallpapers", p.separateFoldedUnfoldedWallpapers)
        .put("wallpaperZoom", p.wallpaperZoom.toDouble())
        .put("wallpaperPanX", p.wallpaperPanX.toDouble())
        .put("wallpaperPanY", p.wallpaperPanY.toDouble())
        .put("innerWallpaperZoom", p.innerWallpaperZoom.toDouble())
        .put("innerWallpaperPanX", p.innerWallpaperPanX.toDouble())
        .put("innerWallpaperPanY", p.innerWallpaperPanY.toDouble())
        .put("wallpaperDim", p.wallpaperDim.toDouble())
        .put("tileAlpha", p.tileAlpha.toDouble())
        .put("tileGapDp", p.tileGapDp)
        .put("tileCornerRadiusDp", p.tileCornerRadiusDp)
        .put("startSidePaddingDp", p.startSidePaddingDp)
        .put("tileLabelMode", p.tileLabelMode.name)
        .put("tileTextColor", p.tileTextColor.name)
        .put("iconScalePct", p.iconScalePct)
        .put("badgeStyle", p.badgeStyle.name)
        .put("liveTileCadence", p.liveTileCadence.name)
        .put("coverColumns", p.coverColumns)
        .put("unfoldedMode", p.unfoldedMode.name)
        .put("allowLargeTiles", p.allowLargeTiles)
        .put("bottomSearchBar", p.bottomSearchBar)
        .put("swipeDownGesture", p.swipeDownGesture.name)
        .put("doubleTapAction", p.doubleTapAction.name)
        .put("homeButtonAction", p.homeButtonAction.name)
        .put("allAppsViewMode", p.allAppsViewMode.name)
        .put("stayInAllAppsOnPin", p.stayInAllAppsOnPin)
        .put("autoFocusAllAppsSearch", p.autoFocusAllAppsSearch)
        .put("aiFeaturesEnabled", p.aiFeaturesEnabled)
        .put("aiDailyBriefing", p.aiDailyBriefing)
        .put("aiNextUpTile", p.aiNextUpTile)
        .put("aiStartArchitect", p.aiStartArchitect)
        .put("aiAssistantHandoff", p.aiAssistantHandoff)
        .put("openHubFirst", p.openHubFirst)
        .put("hubDirectKindsCsv", p.hubDirectKindsCsv)
        .toString()

    suspend fun applyPrefsJson(rawJson: String): Boolean {
        if (rawJson.isBlank()) return false
        val o = runCatching { JSONObject(rawJson) }.getOrNull() ?: return false
        fun optFiniteFloat(key: String, min: Float, max: Float, fallback: Float): Float {
            if (!o.has(key)) return fallback
            val d = o.optDouble(key, Double.NaN)
            return if (d.isFinite()) d.toFloat().coerceIn(min, max) else fallback
        }
        update { cur ->
            cur.copy(
                accentArgb = if (o.opt("accentArgb") is Number) o.optInt("accentArgb", cur.accentArgb) else cur.accentArgb,
                dynamicSystemAccent = o.optBoolean("dynamicSystemAccent", cur.dynamicSystemAccent),
                lightTheme = o.optBoolean("lightTheme", cur.lightTheme),
                headerEra = o.optString("headerEra").let { runCatching { HeaderEra.valueOf(it) }.getOrNull() } ?: cur.headerEra,
                wallpaperStyle = o.optString("wallpaperStyle").let { runCatching { WallpaperStyle.valueOf(it) }.getOrNull() } ?: cur.wallpaperStyle,
                launchTransition = o.optString("launchTransition").let { runCatching { LaunchTransitionStyle.valueOf(it) }.getOrNull() } ?: cur.launchTransition,
                separateFoldedUnfoldedWallpapers = o.optBoolean("separateFoldedUnfoldedWallpapers", cur.separateFoldedUnfoldedWallpapers),
                wallpaperZoom = optFiniteFloat("wallpaperZoom", 1f, 3f, cur.wallpaperZoom),
                wallpaperPanX = optFiniteFloat("wallpaperPanX", 0f, 1f, cur.wallpaperPanX),
                wallpaperPanY = optFiniteFloat("wallpaperPanY", 0f, 1f, cur.wallpaperPanY),
                innerWallpaperZoom = optFiniteFloat("innerWallpaperZoom", 1f, 3f, cur.innerWallpaperZoom),
                innerWallpaperPanX = optFiniteFloat("innerWallpaperPanX", 0f, 1f, cur.innerWallpaperPanX),
                innerWallpaperPanY = optFiniteFloat("innerWallpaperPanY", 0f, 1f, cur.innerWallpaperPanY),
                wallpaperDim = optFiniteFloat("wallpaperDim", 0f, 0.85f, cur.wallpaperDim),
                tileAlpha = optFiniteFloat("tileAlpha", 0.15f, 1f, cur.tileAlpha),
                tileGapDp = o.optInt("tileGapDp", cur.tileGapDp).coerceIn(0, 10),
                tileCornerRadiusDp = o.optInt("tileCornerRadiusDp", cur.tileCornerRadiusDp).coerceIn(0, 12),
                startSidePaddingDp = o.optInt("startSidePaddingDp", cur.startSidePaddingDp).coerceIn(0, 16),
                tileLabelMode = o.optString("tileLabelMode").let { runCatching { TileLabelMode.valueOf(it) }.getOrNull() } ?: cur.tileLabelMode,
                tileTextColor = o.optString("tileTextColor").let { runCatching { TileTextColor.valueOf(it) }.getOrNull() } ?: cur.tileTextColor,
                iconScalePct = o.optInt("iconScalePct", cur.iconScalePct).coerceIn(75, 130),
                badgeStyle = o.optString("badgeStyle").let { runCatching { NotificationBadgeStyle.valueOf(it) }.getOrNull() } ?: cur.badgeStyle,
                liveTileCadence = o.optString("liveTileCadence").let { runCatching { LiveTileCadence.valueOf(it) }.getOrNull() } ?: cur.liveTileCadence,
                coverColumns = o.optInt("coverColumns", cur.coverColumns).let { if (it in setOf(4, 6, 8)) it else cur.coverColumns },
                unfoldedMode = o.optString("unfoldedMode").let { runCatching { UnfoldedLayoutMode.valueOf(it) }.getOrNull() } ?: cur.unfoldedMode,
                allowLargeTiles = o.optBoolean("allowLargeTiles", cur.allowLargeTiles),
                bottomSearchBar = o.optBoolean("bottomSearchBar", cur.bottomSearchBar),
                swipeDownGesture = o.optString("swipeDownGesture").let { runCatching { SwipeDownGesture.valueOf(it) }.getOrNull() } ?: cur.swipeDownGesture,
                doubleTapAction = o.optString("doubleTapAction").let { runCatching { EmptySpaceDoubleTap.valueOf(it) }.getOrNull() } ?: cur.doubleTapAction,
                homeButtonAction = o.optString("homeButtonAction").let { runCatching { HomeButtonAction.valueOf(it) }.getOrNull() } ?: cur.homeButtonAction,
                allAppsViewMode = o.optString("allAppsViewMode").let { runCatching { AllAppsViewMode.valueOf(it) }.getOrNull() } ?: cur.allAppsViewMode,
                stayInAllAppsOnPin = o.optBoolean("stayInAllAppsOnPin", cur.stayInAllAppsOnPin),
                autoFocusAllAppsSearch = o.optBoolean("autoFocusAllAppsSearch", cur.autoFocusAllAppsSearch),
                aiFeaturesEnabled = o.optBoolean("aiFeaturesEnabled", cur.aiFeaturesEnabled),
                aiDailyBriefing = o.optBoolean("aiDailyBriefing", cur.aiDailyBriefing),
                aiNextUpTile = o.optBoolean("aiNextUpTile", cur.aiNextUpTile),
                aiStartArchitect = o.optBoolean("aiStartArchitect", cur.aiStartArchitect),
                aiAssistantHandoff = o.optBoolean("aiAssistantHandoff", cur.aiAssistantHandoff),
                openHubFirst = o.optBoolean("openHubFirst", cur.openHubFirst),
                hubDirectKindsCsv = if (o.has("hubDirectKindsCsv")) o.optString("hubDirectKindsCsv", cur.hubDirectKindsCsv).take(128) else cur.hubDirectKindsCsv,
            )
        }
        return true
    }

    private fun decode(p: Preferences): PhonePrefs {
        val d = PhonePrefs()
        return PhonePrefs(
            accentArgb = p[K_ACCENT] ?: d.accentArgb,
            dynamicSystemAccent = p[K_DYN_ACCENT] ?: d.dynamicSystemAccent,
            lightTheme = p[K_LIGHT] ?: d.lightTheme,
            headerEra = p[K_ERA]?.let { runCatching { HeaderEra.valueOf(it) }.getOrNull() } ?: d.headerEra,
            wallpaperStyle = p[K_WALLPAPER_STYLE]?.let { runCatching { WallpaperStyle.valueOf(it) }.getOrNull() } ?: d.wallpaperStyle,
            launchTransition = p[K_TRANSITION]?.let { runCatching { LaunchTransitionStyle.valueOf(it) }.getOrNull() } ?: d.launchTransition,
            hasWallpaper = p[K_HAS_WALLPAPER] ?: d.hasWallpaper,
            wallpaperVersion = p[K_WALLPAPER_VER] ?: d.wallpaperVersion,
            wallpaperZoom = (p[K_WALLPAPER_ZOOM] ?: d.wallpaperZoom).coerceIn(1f, 3f),
            wallpaperPanX = (p[K_WALLPAPER_PAN_X] ?: d.wallpaperPanX).coerceIn(0f, 1f),
            wallpaperPanY = (p[K_WALLPAPER_PAN_Y] ?: d.wallpaperPanY).coerceIn(0f, 1f),
            separateFoldedUnfoldedWallpapers = p[K_SEP_FOLD_WALLPAPERS] ?: d.separateFoldedUnfoldedWallpapers,
            hasInnerWallpaper = p[K_HAS_INNER_WALLPAPER] ?: d.hasInnerWallpaper,
            innerWallpaperVersion = p[K_INNER_WALLPAPER_VER] ?: d.innerWallpaperVersion,
            innerWallpaperZoom = (p[K_INNER_WALLPAPER_ZOOM] ?: d.innerWallpaperZoom).coerceIn(1f, 3f),
            innerWallpaperPanX = (p[K_INNER_WALLPAPER_PAN_X] ?: d.innerWallpaperPanX).coerceIn(0f, 1f),
            innerWallpaperPanY = (p[K_INNER_WALLPAPER_PAN_Y] ?: d.innerWallpaperPanY).coerceIn(0f, 1f),
            wallpaperDim = (p[K_WALLPAPER_DIM] ?: d.wallpaperDim).coerceIn(0f, 0.85f),
            tileAlpha = (p[K_TILE_ALPHA] ?: d.tileAlpha).coerceIn(0.15f, 1f),
            tileGapDp = (p[K_TILE_GAP] ?: d.tileGapDp).coerceIn(0, 10),
            coverColumns = (p[K_COVER_COLS] ?: d.coverColumns).let { if (it in setOf(4, 6, 8)) it else 6 },
            innerColumns = (p[K_INNER_COLS] ?: d.innerColumns).let { if (it in setOf(6, 8, 10, 12)) it else 12 },
            unfoldedMode = p[K_UNFOLDED_MODE]?.let { runCatching { UnfoldedLayoutMode.valueOf(it) }.getOrNull() } ?: d.unfoldedMode,
            allowLargeTiles = p[K_ALLOW_LARGE] ?: d.allowLargeTiles,
            bottomSearchBar = p[K_BOTTOM_SEARCH] ?: d.bottomSearchBar,
            soundsOn = p[K_SOUNDS] ?: d.soundsOn,
            hapticTilt = p[K_HAPTICS] ?: d.hapticTilt,
            liveTileNotifications = p[K_LIVE_NOTIF] ?: d.liveTileNotifications,
            hideNotificationBody = p[K_HIDE_NOTIF_BODY] ?: d.hideNotificationBody,
            swipeDownNotifications = p[K_SWIPE_SHADE] ?: d.swipeDownNotifications,
            doubleTapAction = p[K_DOUBLE_TAP]?.let { runCatching { EmptySpaceDoubleTap.valueOf(it) }.getOrNull() } ?: d.doubleTapAction,
            iconPackPackage = p[K_ICON_PACK] ?: d.iconPackPackage,
            focusProfile = p[K_FOCUS]?.let { runCatching { FocusProfile.valueOf(it) }.getOrNull() } ?: d.focusProfile,
            focusScheduleEnabled = p[K_FOCUS_SCHED] ?: d.focusScheduleEnabled,
            workStartHour = (p[K_WORK_START] ?: d.workStartHour).coerceIn(0, 23),
            workEndHour = (p[K_WORK_END] ?: d.workEndHour).coerceIn(0, 23),
            quietStartHour = (p[K_QUIET_START] ?: d.quietStartHour).coerceIn(0, 23),
            quietEndHour = (p[K_QUIET_END] ?: d.quietEndHour).coerceIn(0, 23),
            aiFeaturesEnabled = p[K_AI_MASTER] ?: d.aiFeaturesEnabled,
            aiDailyBriefing = p[K_AI_BRIEFING] ?: d.aiDailyBriefing,
            aiNextUpTile = p[K_AI_NEXT_UP] ?: d.aiNextUpTile,
            aiStartArchitect = p[K_AI_ARCHITECT] ?: d.aiStartArchitect,
            aiAssistantHandoff = p[K_AI_ASSISTANT] ?: d.aiAssistantHandoff,
            keepClonePlaceholders = p[K_CLONE_GHOSTS] ?: d.keepClonePlaceholders,
            onboardingCompleted = p[K_ONBOARDING_DONE] ?: d.onboardingCompleted,
            weatherCity = p[K_WEATHER_CITY] ?: d.weatherCity,
            weatherLat = p[K_WEATHER_LAT] ?: d.weatherLat,
            weatherLon = p[K_WEATHER_LON] ?: d.weatherLon,
            savedCitiesRaw = p[K_SAVED_CITIES] ?: d.savedCitiesRaw,
            useCelsius = p[K_CELSIUS] ?: d.useCelsius,
            preferredWeatherAppKey = p[K_PREF_WEATHER_APP] ?: d.preferredWeatherAppKey,
            preferredCalendarAppKey = p[K_PREF_CAL_APP] ?: d.preferredCalendarAppKey,
            preferredPeopleAppKey = p[K_PREF_PEOPLE_APP] ?: d.preferredPeopleAppKey,
            preferredMusicAppKey = p[K_PREF_MUSIC_APP] ?: d.preferredMusicAppKey,
            calendarLookaheadDays = (p[K_CAL_DAYS] ?: d.calendarLookaheadDays).let { if (it in setOf(1, 3, 7)) it else 3 },
            musicShowAlbumArt = p[K_MUSIC_ART] ?: d.musicShowAlbumArt,
            musicMarqueeEnabled = p[K_MUSIC_MARQUEE] ?: d.musicMarqueeEnabled,
            peopleShowPhotos = p[K_PEOPLE_PHOTOS] ?: d.peopleShowPhotos,
            tileCornerRadiusDp = (p[K_TILE_RADIUS] ?: d.tileCornerRadiusDp).coerceIn(0, 12),
            startSidePaddingDp = (p[K_START_SIDE_PAD] ?: d.startSidePaddingDp).coerceIn(0, 16),
            tileLabelMode = p[K_TILE_LABEL_MODE]?.let { runCatching { TileLabelMode.valueOf(it) }.getOrNull() } ?: d.tileLabelMode,
            tileTextColor = p[K_TILE_TEXT_COLOR]?.let { runCatching { TileTextColor.valueOf(it) }.getOrNull() } ?: d.tileTextColor,
            iconScalePct = (p[K_ICON_SCALE] ?: d.iconScalePct).coerceIn(75, 130),
            badgeStyle = p[K_BADGE_STYLE]?.let { runCatching { NotificationBadgeStyle.valueOf(it) }.getOrNull() } ?: d.badgeStyle,
            liveTileCadence = p[K_LIVE_CADENCE]?.let { runCatching { LiveTileCadence.valueOf(it) }.getOrNull() } ?: d.liveTileCadence,
            swipeDownGesture = p[K_SWIPE_DOWN_GESTURE]?.let { runCatching { SwipeDownGesture.valueOf(it) }.getOrNull() }
                ?: if (p[K_SWIPE_SHADE] == false) SwipeDownGesture.OFF else d.swipeDownGesture,
            allAppsViewMode = p[K_ALL_APPS_VIEW]?.let { runCatching { AllAppsViewMode.valueOf(it) }.getOrNull() } ?: d.allAppsViewMode,
            stayInAllAppsOnPin = p[K_STAY_ON_PIN] ?: d.stayInAllAppsOnPin,
            autoFocusAllAppsSearch = p[K_AUTO_SEARCH] ?: d.autoFocusAllAppsSearch,
            homeButtonAction = p[K_HOME_ACTION]?.let { runCatching { HomeButtonAction.valueOf(it) }.getOrNull() } ?: d.homeButtonAction,
            openHubFirst = p[K_OPEN_HUB_FIRST] ?: d.openHubFirst,
            hubDirectKindsCsv = p[K_HUB_DIRECT_CSV] ?: d.hubDirectKindsCsv,
            wallpaperPaletteCsv = p[K_WALLPAPER_PALETTE] ?: d.wallpaperPaletteCsv,
        )
    }

    private fun encode(m: MutablePreferences, next: PhonePrefs) {
        m[K_ACCENT] = next.accentArgb
        m[K_DYN_ACCENT] = next.dynamicSystemAccent
        m[K_LIGHT] = next.lightTheme
        m[K_ERA] = next.headerEra.name
        m[K_WALLPAPER_STYLE] = next.wallpaperStyle.name
        m[K_TRANSITION] = next.launchTransition.name
        m[K_HAS_WALLPAPER] = next.hasWallpaper
        m[K_WALLPAPER_VER] = next.wallpaperVersion
        m[K_WALLPAPER_ZOOM] = next.wallpaperZoom
        m[K_WALLPAPER_PAN_X] = next.wallpaperPanX
        m[K_WALLPAPER_PAN_Y] = next.wallpaperPanY
        m[K_SEP_FOLD_WALLPAPERS] = next.separateFoldedUnfoldedWallpapers
        m[K_HAS_INNER_WALLPAPER] = next.hasInnerWallpaper
        m[K_INNER_WALLPAPER_VER] = next.innerWallpaperVersion
        m[K_INNER_WALLPAPER_ZOOM] = next.innerWallpaperZoom
        m[K_INNER_WALLPAPER_PAN_X] = next.innerWallpaperPanX
        m[K_INNER_WALLPAPER_PAN_Y] = next.innerWallpaperPanY
        m[K_WALLPAPER_DIM] = next.wallpaperDim
        m[K_TILE_ALPHA] = next.tileAlpha
        m[K_TILE_GAP] = next.tileGapDp
        m[K_COVER_COLS] = next.coverColumns
        m[K_INNER_COLS] = next.innerColumns
        m[K_UNFOLDED_MODE] = next.unfoldedMode.name
        m[K_ALLOW_LARGE] = next.allowLargeTiles
        m[K_BOTTOM_SEARCH] = next.bottomSearchBar
        m[K_SOUNDS] = next.soundsOn
        m[K_HAPTICS] = next.hapticTilt
        m[K_LIVE_NOTIF] = next.liveTileNotifications
        m[K_HIDE_NOTIF_BODY] = next.hideNotificationBody
        m[K_SWIPE_SHADE] = next.swipeDownNotifications
        m[K_DOUBLE_TAP] = next.doubleTapAction.name
        m[K_ICON_PACK] = next.iconPackPackage
        m[K_FOCUS] = next.focusProfile.name
        m[K_FOCUS_SCHED] = next.focusScheduleEnabled
        m[K_WORK_START] = next.workStartHour
        m[K_WORK_END] = next.workEndHour
        m[K_QUIET_START] = next.quietStartHour
        m[K_QUIET_END] = next.quietEndHour
        m[K_AI_MASTER] = next.aiFeaturesEnabled
        m[K_AI_BRIEFING] = next.aiDailyBriefing
        m[K_AI_NEXT_UP] = next.aiNextUpTile
        m[K_AI_ARCHITECT] = next.aiStartArchitect
        m[K_AI_ASSISTANT] = next.aiAssistantHandoff
        m[K_CLONE_GHOSTS] = next.keepClonePlaceholders
        m[K_ONBOARDING_DONE] = next.onboardingCompleted
        m[K_WEATHER_CITY] = next.weatherCity
        m[K_WEATHER_LAT] = next.weatherLat
        m[K_WEATHER_LON] = next.weatherLon
        m[K_SAVED_CITIES] = next.savedCitiesRaw
        m[K_CELSIUS] = next.useCelsius
        m[K_PREF_WEATHER_APP] = next.preferredWeatherAppKey
        m[K_PREF_CAL_APP] = next.preferredCalendarAppKey
        m[K_PREF_PEOPLE_APP] = next.preferredPeopleAppKey
        m[K_PREF_MUSIC_APP] = next.preferredMusicAppKey
        m[K_CAL_DAYS] = next.calendarLookaheadDays
        m[K_MUSIC_ART] = next.musicShowAlbumArt
        m[K_MUSIC_MARQUEE] = next.musicMarqueeEnabled
        m[K_PEOPLE_PHOTOS] = next.peopleShowPhotos
        m[K_TILE_RADIUS] = next.tileCornerRadiusDp
        m[K_START_SIDE_PAD] = next.startSidePaddingDp
        m[K_TILE_LABEL_MODE] = next.tileLabelMode.name
        m[K_TILE_TEXT_COLOR] = next.tileTextColor.name
        m[K_ICON_SCALE] = next.iconScalePct
        m[K_BADGE_STYLE] = next.badgeStyle.name
        m[K_LIVE_CADENCE] = next.liveTileCadence.name
        m[K_SWIPE_DOWN_GESTURE] = next.swipeDownGesture.name
        m[K_ALL_APPS_VIEW] = next.allAppsViewMode.name
        m[K_STAY_ON_PIN] = next.stayInAllAppsOnPin
        m[K_AUTO_SEARCH] = next.autoFocusAllAppsSearch
        m[K_HOME_ACTION] = next.homeButtonAction.name
        m[K_OPEN_HUB_FIRST] = next.openHubFirst
        m[K_HUB_DIRECT_CSV] = next.hubDirectKindsCsv
        m[K_WALLPAPER_PALETTE] = next.wallpaperPaletteCsv
    }

    private companion object {
        val K_ACCENT = intPreferencesKey("accent_argb")
        val K_DYN_ACCENT = booleanPreferencesKey("dynamic_system_accent")
        val K_LIGHT = booleanPreferencesKey("light_theme")
        val K_ERA = stringPreferencesKey("header_era")
        val K_WALLPAPER_STYLE = stringPreferencesKey("wallpaper_style")
        val K_TRANSITION = stringPreferencesKey("launch_transition")
        val K_HAS_WALLPAPER = booleanPreferencesKey("has_wallpaper")
        val K_WALLPAPER_VER = intPreferencesKey("wallpaper_ver")
        val K_WALLPAPER_ZOOM = floatPreferencesKey("wallpaper_zoom")
        val K_WALLPAPER_PAN_X = floatPreferencesKey("wallpaper_pan_x")
        val K_WALLPAPER_PAN_Y = floatPreferencesKey("wallpaper_pan_y")
        val K_SEP_FOLD_WALLPAPERS = booleanPreferencesKey("sep_fold_wallpapers")
        val K_HAS_INNER_WALLPAPER = booleanPreferencesKey("has_inner_wallpaper")
        val K_INNER_WALLPAPER_VER = intPreferencesKey("inner_wallpaper_ver")
        val K_INNER_WALLPAPER_ZOOM = floatPreferencesKey("inner_wallpaper_zoom")
        val K_INNER_WALLPAPER_PAN_X = floatPreferencesKey("inner_wallpaper_pan_x")
        val K_INNER_WALLPAPER_PAN_Y = floatPreferencesKey("inner_wallpaper_pan_y")
        val K_WALLPAPER_DIM = floatPreferencesKey("wallpaper_dim")
        val K_TILE_ALPHA = floatPreferencesKey("tile_alpha")
        val K_TILE_GAP = intPreferencesKey("tile_gap_dp")
        val K_COVER_COLS = intPreferencesKey("cover_cols")
        val K_INNER_COLS = intPreferencesKey("inner_cols")
        val K_UNFOLDED_MODE = stringPreferencesKey("unfolded_mode")
        val K_ALLOW_LARGE = booleanPreferencesKey("allow_large")
        val K_BOTTOM_SEARCH = booleanPreferencesKey("bottom_search")
        val K_SOUNDS = booleanPreferencesKey("sounds_on")
        val K_HAPTICS = booleanPreferencesKey("haptic_tilt")
        val K_LIVE_NOTIF = booleanPreferencesKey("live_notif")
        val K_HIDE_NOTIF_BODY = booleanPreferencesKey("hide_notif_body")
        val K_SWIPE_SHADE = booleanPreferencesKey("swipe_down_shade")
        val K_DOUBLE_TAP = stringPreferencesKey("double_tap_action")
        val K_ICON_PACK = stringPreferencesKey("icon_pack_pkg")
        val K_FOCUS = stringPreferencesKey("focus_profile")
        val K_FOCUS_SCHED = booleanPreferencesKey("focus_sched")
        val K_WORK_START = intPreferencesKey("work_start_h")
        val K_WORK_END = intPreferencesKey("work_end_h")
        val K_QUIET_START = intPreferencesKey("quiet_start_h")
        val K_QUIET_END = intPreferencesKey("quiet_end_h")
        val K_AI_MASTER = booleanPreferencesKey("ai_master_enabled")
        val K_AI_BRIEFING = booleanPreferencesKey("ai_daily_briefing")
        val K_AI_NEXT_UP = booleanPreferencesKey("ai_next_up")
        val K_AI_ARCHITECT = booleanPreferencesKey("ai_architect")
        val K_AI_ASSISTANT = booleanPreferencesKey("ai_assistant")
        val K_CLONE_GHOSTS = booleanPreferencesKey("clone_ghosts")
        val K_ONBOARDING_DONE = booleanPreferencesKey("onboarding_completed")
        val K_WEATHER_CITY = stringPreferencesKey("weather_city")
        val K_WEATHER_LAT = doublePreferencesKey("weather_lat")
        val K_WEATHER_LON = doublePreferencesKey("weather_lon")
        val K_SAVED_CITIES = stringPreferencesKey("saved_cities_raw")
        val K_CELSIUS = booleanPreferencesKey("use_celsius")
        val K_PREF_WEATHER_APP = stringPreferencesKey("pref_weather_app")
        val K_PREF_CAL_APP = stringPreferencesKey("pref_calendar_app")
        val K_PREF_PEOPLE_APP = stringPreferencesKey("pref_people_app")
        val K_PREF_MUSIC_APP = stringPreferencesKey("pref_music_app")
        val K_CAL_DAYS = intPreferencesKey("cal_lookahead_days")
        val K_MUSIC_ART = booleanPreferencesKey("music_show_art")
        val K_MUSIC_MARQUEE = booleanPreferencesKey("music_marquee")
        val K_PEOPLE_PHOTOS = booleanPreferencesKey("people_show_photos")
        val K_TILE_RADIUS = intPreferencesKey("tile_corner_radius_dp")
        val K_START_SIDE_PAD = intPreferencesKey("start_side_padding_dp")
        val K_TILE_LABEL_MODE = stringPreferencesKey("tile_label_mode")
        val K_TILE_TEXT_COLOR = stringPreferencesKey("tile_text_color")
        val K_ICON_SCALE = intPreferencesKey("icon_scale_pct")
        val K_BADGE_STYLE = stringPreferencesKey("badge_style")
        val K_LIVE_CADENCE = stringPreferencesKey("live_cadence")
        val K_SWIPE_DOWN_GESTURE = stringPreferencesKey("swipe_down_gesture")
        val K_ALL_APPS_VIEW = stringPreferencesKey("all_apps_view_mode")
        val K_STAY_ON_PIN = booleanPreferencesKey("stay_in_all_apps_on_pin")
        val K_AUTO_SEARCH = booleanPreferencesKey("auto_focus_all_apps_search")
        val K_HOME_ACTION = stringPreferencesKey("home_button_action")
        val K_OPEN_HUB_FIRST = booleanPreferencesKey("open_hub_first")
        val K_HUB_DIRECT_CSV = stringPreferencesKey("hub_direct_kinds_csv")
        val K_WALLPAPER_PALETTE = stringPreferencesKey("wallpaper_palette_csv")
    }
}
