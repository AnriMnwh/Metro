package app.metro.phone.model

import app.metro.core.model.AppKey
import app.metro.core.ui.TileTextColor
import app.metro.phone.ui.theme.AllAppsViewMode
import app.metro.phone.ui.theme.EmptySpaceDoubleTap
import app.metro.phone.ui.theme.FocusProfile
import app.metro.phone.ui.theme.HeaderEra
import app.metro.phone.ui.theme.HomeButtonAction
import app.metro.phone.ui.theme.LaunchTransitionStyle
import app.metro.phone.ui.theme.LiveTileCadence
import app.metro.phone.ui.theme.NotificationBadgeStyle
import app.metro.phone.ui.theme.SwipeDownGesture
import app.metro.phone.ui.theme.TileFocusTag
import app.metro.phone.ui.theme.TileLabelMode
import app.metro.phone.ui.theme.UnfoldedLayoutMode
import app.metro.phone.ui.theme.WallpaperStyle

enum class TileSpan(val cols: Int, val rows: Int, val code: String, val displayName: String) {
    SMALL(1, 1, "1x1", "small"),
    MEDIUM(2, 2, "2x2", "medium"),
    WIDE(4, 2, "4x2", "wide"),
    LARGE(4, 4, "4x4", "large");

    fun nextCycle(allowLarge: Boolean = true, isWidget: Boolean = false): TileSpan {
        if (isWidget) {
            return if (this == WIDE && allowLarge) LARGE else WIDE
        }
        return when (this) {
            SMALL -> MEDIUM
            MEDIUM -> WIDE
            WIDE -> if (allowLarge) LARGE else SMALL
            LARGE -> SMALL
        }
    }

    companion object {
        fun fromCode(code: String): TileSpan = entries.firstOrNull { it.code == code } ?: MEDIUM
    }
}

enum class TileIconStyle(val code: String) {
    AUTO_GLYPH("glyph"),
    FULL_ICON("full");

    fun next(): TileIconStyle = if (this == AUTO_GLYPH) FULL_ICON else AUTO_GLYPH

    companion object {
        fun fromCode(code: String): TileIconStyle = entries.firstOrNull { it.code == code } ?: AUTO_GLYPH
    }
}

enum class QuickActionType(val id: String, val label: String) {
    WIFI("wifi", "Wi-Fi"),
    BLUETOOTH("bluetooth", "Bluetooth"),
    TORCH("torch", "Flashlight"),
    RINGER("ringer", "Sound"),
    AI_ASSISTANT("assistant", "Assistant"),
    BRIGHTNESS("brightness", "Brightness"),
    NOTIFICATIONS("notifications", "Action Center"),
    SETTINGS("settings", "Settings");

    companion object {
        fun fromId(id: String): QuickActionType = entries.firstOrNull { it.id == id } ?: WIFI
    }
}

data class FolderChild(
    val id: String,
    val appKey: AppKey,
    val span: TileSpan = TileSpan.MEDIUM,
    val iconStyle: TileIconStyle = TileIconStyle.AUTO_GLYPH,
)

sealed interface TileKind {
    data class App(val appKey: AppKey) : TileKind
    data class AppPair(val primaryKey: AppKey, val secondaryKey: AppKey, val label: String) : TileKind
    data class LiveFolder(val name: String, val children: List<FolderChild>) : TileKind
    data object PeopleHub : TileKind
    data object Photos : TileKind
    data object Music : TileKind
    data object Calendar : TileKind
    data object Weather : TileKind
    data object ClockBattery : TileKind
    data object ScreenTime : TileKind
    data object FocusToggle : TileKind
    /** On-device 2-line Notification & Agenda Digest tile; completely hidden when `aiFeaturesEnabled == false`. */
    data object DailyBriefing : TileKind
    /** On-device contextual morphing tile; completely hidden when `aiFeaturesEnabled == false`. */
    data object ContextualNextUp : TileKind
    data class QuickAction(val action: QuickActionType) : TileKind
    data class Widget(val appWidgetId: Int, val providerComponent: String, val label: String) : TileKind
    /** Play Store install placeholder created during LAN QR Cross-Phone Clone when a third-party app is missing. */
    data class InstallPlaceholder(val packageName: String, val label: String) : TileKind
    /** Direct HTTPS/HTTP web bookmark tile on Start. */
    data class WebBookmark(val title: String, val url: String) : TileKind
    /** 1-tap direct contact dial / SMS tile on Start. */
    data class DirectContact(val name: String, val phoneNumber: String) : TileKind
    /** Pinned Android dynamic/manifest App Shortcut as a standalone Metro tile. */
    data class AppShortcut(val packageName: String, val shortcutId: String, val label: String) : TileKind
    /** Full-width editorial Metro typography section header / divider row on Start. */
    data class SectionHeader(val title: String) : TileKind
    /** Dedicated 1-tap tile to jump from Phone Start into the Handheld Dashboard. */
    data object SwitchToHandheld : TileKind
    /** Dynamic 2026 Live Activity tile elevating active rideshares, deliveries, timers, and downloads. */
    data object LiveActivity : TileKind
}

data class StartTile(
    val id: String,
    val kind: TileKind,
    val span: TileSpan = TileSpan.MEDIUM,
    val iconStyle: TileIconStyle = TileIconStyle.AUTO_GLYPH,
    val customAccentArgb: Int? = null,
    val liveEnabled: Boolean = true,
    val preferredCol: Int = -1,
    val foldGroup: Int = 0,
    val biometricLocked: Boolean = false,
    val focusTag: TileFocusTag = TileFocusTag.ALWAYS,
    val widgetMonochrome: Boolean = false,
    val customLabel: String? = null,
    val showLabel: Boolean = true,
    val customAlpha: Float? = null,
    /** Non-zero version counter whenever a custom local photo (`phone/tile_art/<id>.jpg`) is set on this tile. */
    val customImageVersion: Int = 0,
) {
    companion object {
        const val BRAND_COLOR_SENTINEL = -1
        const val TRANSPARENT_GLASS_SENTINEL = -2
        const val SURFACE_COLOR_SENTINEL = -3
    }
}

data class LayoutSnapshot(
    val id: String,
    val name: String,
    val savedAtMs: Long,
    val coverCount: Int,
    val innerCount: Int,
    val coverJson: String,
    val innerJson: String,
    val prefsJson: String = "",
    val hiddenApps: List<String> = emptyList(),
)

enum class ScreenPosture {
    COVER_OR_PHONE,
    UNFOLDED_INNER,
}

data class SavedWeatherCity(
    val name: String,
    val lat: Double,
    val lon: Double,
)

data class PhonePrefs(
    val accentArgb: Int = 0xFF1BA1E2.toInt(),
    val dynamicSystemAccent: Boolean = false,
    val lightTheme: Boolean = false,
    val headerEra: HeaderEra = HeaderEra.WP81_LOWERCASE,
    val wallpaperStyle: WallpaperStyle = WallpaperStyle.WP81_CUTOUT_PARALLAX,
    val launchTransition: LaunchTransitionStyle = LaunchTransitionStyle.WP81_TURNSTILE_FEATHER,
    val hasWallpaper: Boolean = false,
    val wallpaperVersion: Int = 0,
    val wallpaperZoom: Float = 1f,
    val wallpaperPanX: Float = 0.5f,
    val wallpaperPanY: Float = 0.5f,
    val separateFoldedUnfoldedWallpapers: Boolean = false,
    val hasInnerWallpaper: Boolean = false,
    val innerWallpaperVersion: Int = 0,
    val innerWallpaperZoom: Float = 1f,
    val innerWallpaperPanX: Float = 0.5f,
    val innerWallpaperPanY: Float = 0.5f,
    val wallpaperDim: Float = 0.22f,
    val tileAlpha: Float = 0.82f,
    val tileGapDp: Int = 5,
    val coverColumns: Int = 6,
    val innerColumns: Int = 12,
    val unfoldedMode: UnfoldedLayoutMode = UnfoldedLayoutMode.DUAL_6_PLUS_6,
    val allowLargeTiles: Boolean = true,
    val bottomSearchBar: Boolean = true,
    val soundsOn: Boolean = true,
    val hapticTilt: Boolean = true,
    val liveTileNotifications: Boolean = true,
    val hideNotificationBody: Boolean = false,
    val swipeDownNotifications: Boolean = true,
    val doubleTapAction: EmptySpaceDoubleTap = EmptySpaceDoubleTap.OFF,
    val iconPackPackage: String = "",
    // --- Focus Profiles & Optional Schedule ---
    val focusProfile: FocusProfile = FocusProfile.DEFAULT,
    val focusScheduleEnabled: Boolean = false,
    val workStartHour: Int = 9,
    val workEndHour: Int = 17,
    val quietStartHour: Int = 22,
    val quietEndHour: Int = 7,
    // --- Master Disableable 2026 On-Device AI / Intelligence Switches ---
    val aiFeaturesEnabled: Boolean = true,
    val aiDailyBriefing: Boolean = true,
    val aiNextUpTile: Boolean = true,
    val aiStartArchitect: Boolean = true,
    val aiAssistantHandoff: Boolean = true,
    // --- LAN Clone Options ---
    val keepClonePlaceholders: Boolean = true,
    // --- Onboarding Setup Guide ---
    val onboardingCompleted: Boolean = false,
    // --- Weather & Micro-App Customizations ---
    val weatherCity: String = "New York",
    val weatherLat: Double = 40.7128,
    val weatherLon: Double = -74.0060,
    val savedCitiesRaw: String = "New York|40.7128|-74.0060;Tokyo|35.6762|139.6503;London|51.5072|-0.1276",
    val useCelsius: Boolean = false,
    val preferredWeatherAppKey: String = "",
    val preferredCalendarAppKey: String = "",
    val preferredPeopleAppKey: String = "",
    val preferredMusicAppKey: String = "",
    val calendarLookaheadDays: Int = 3,
    val musicShowAlbumArt: Boolean = true,
    val musicMarqueeEnabled: Boolean = true,
    val peopleShowPhotos: Boolean = true,
    // --- Deep Launcher Customization & Power Controls ---
    val tileCornerRadiusDp: Int = 0,
    val startSidePaddingDp: Int = 6,
    val tileLabelMode: TileLabelMode = TileLabelMode.ALL_EXCEPT_SMALL,
    val tileTextColor: TileTextColor = TileTextColor.AUTO,
    val iconScalePct: Int = 100,
    val badgeStyle: NotificationBadgeStyle = NotificationBadgeStyle.COUNT_AND_FLIP,
    val liveTileCadence: LiveTileCadence = LiveTileCadence.NORMAL,
    val swipeDownGesture: SwipeDownGesture = SwipeDownGesture.EXPAND_SHADE,
    val allAppsViewMode: AllAppsViewMode = AllAppsViewMode.LIST,
    val stayInAllAppsOnPin: Boolean = false,
    val autoFocusAllAppsSearch: Boolean = false,
    val homeButtonAction: HomeButtonAction = HomeButtonAction.SCROLL_TO_TOP,
    // --- Hub-First & Wallpaper Palette ---
    val openHubFirst: Boolean = true,
    val hubDirectKindsCsv: String = "",
    val wallpaperPaletteCsv: String = "",
) {
    fun wallpaperPalette(): List<Int> = wallpaperPaletteCsv.split(',')
        .mapNotNull { token ->
            val clean = token.trim().removePrefix("#")
            if (clean.length != 8) null else clean.toLongOrNull(16)?.toInt()
        }
        .take(6)

    fun isHubDirectOverride(hubCode: String): Boolean =
        hubDirectKindsCsv.split(',').any { it.trim().equals(hubCode, ignoreCase = true) }

    fun shouldOpenHubFirst(hubCode: String): Boolean = openHubFirst && !isHubDirectOverride(hubCode)
    fun savedCities(): List<SavedWeatherCity> = savedCitiesRaw.split(';')
        .mapNotNull { entry ->
            val parts = entry.split('|')
            if (parts.size != 3) return@mapNotNull null
            val lat = parts[1].toDoubleOrNull() ?: return@mapNotNull null
            val lon = parts[2].toDoubleOrNull() ?: return@mapNotNull null
            SavedWeatherCity(parts[0].trim(), lat, lon)
        }
        .ifEmpty { listOf(SavedWeatherCity(weatherCity, weatherLat, weatherLon)) }

    fun effectiveFocusProfile(currentHour24: Int): FocusProfile {
        if (!focusScheduleEnabled || focusProfile != FocusProfile.DEFAULT) return focusProfile
        val inQuiet = if (quietStartHour <= quietEndHour) {
            currentHour24 in quietStartHour until quietEndHour
        } else {
            currentHour24 >= quietStartHour || currentHour24 < quietEndHour
        }
        if (inQuiet) return FocusProfile.QUIET_NIGHT
        if (currentHour24 in workStartHour until workEndHour) return FocusProfile.WORK
        return FocusProfile.DEFAULT
    }
}
