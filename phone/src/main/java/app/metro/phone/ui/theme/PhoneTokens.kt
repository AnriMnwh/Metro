package app.metro.phone.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.metro.core.ui.MetroFonts
import app.metro.core.ui.MetroPalette

enum class HeaderEra { WP81_LOWERCASE, W10M_CRISP }
enum class WallpaperStyle {
    WP81_CUTOUT_PARALLAX,
    FLUENT_ACRYLIC_CUTOUT,
    W10M_FULL_TRANSLUCENT,
    SYSTEM_LIVE_WALLPAPER,
    SOLID_CANVAS,
}
enum class LaunchTransitionStyle { WP81_TURNSTILE_FEATHER, W10M_CONTINUUM_ZOOM }
enum class FocusProfile(val label: String) { DEFAULT("Default"), WORK("Work"), QUIET_NIGHT("Quiet") }
enum class TileFocusTag(val code: String, val label: String) {
    ALWAYS("always", "always"),
    PERSONAL("personal", "personal"),
    WORK("work", "work");

    fun next(): TileFocusTag = when (this) {
        ALWAYS -> PERSONAL
        PERSONAL -> WORK
        WORK -> ALWAYS
    }

    companion object {
        fun fromCode(code: String): TileFocusTag = entries.firstOrNull { it.code == code } ?: ALWAYS
    }
}
enum class EmptySpaceDoubleTap(val label: String) {
    TOGGLE_QUIET("Quiet mode"),
    EXPAND_SHADE("Notification shade"),
    OPEN_SEARCH("Search apps"),
    OPEN_SETTINGS("Open settings"),
    OFF("Off"),
}

enum class SwipeDownGesture(val label: String) {
    EXPAND_SHADE("Notification shade"),
    QUICK_SETTINGS("Quick settings"),
    OPEN_SEARCH("Search apps"),
    OPEN_BRIEFING("Daily summary"),
    OFF("Off"),
}

enum class TileLabelMode(val label: String) {
    ALL_EXCEPT_SMALL("Hide on small tiles"),
    ALWAYS_SHOW("Always show names"),
    ALWAYS_HIDE("Hide all names"),
}

enum class NotificationBadgeStyle(val label: String) {
    COUNT_AND_FLIP("Count + live flip"),
    COUNT_ONLY("Count only"),
    DOT_ONLY("Small dot"),
    OFF("Off"),
}

enum class LiveTileCadence(val label: String, val intervalMs: Long) {
    OFF("Off", 0L),
    SLOW("Slow", 11_000L),
    NORMAL("Normal", 6_200L),
    LIVELY("Fast", 3_500L),
}

enum class AllAppsViewMode(val label: String) {
    LIST("Alphabetical list"),
    GRID("Compact grid"),
}

enum class HomeButtonAction(val label: String) {
    SCROLL_TO_TOP("Scroll to top"),
    OPEN_SEARCH("Search apps"),
    OPEN_BRIEFING("Daily summary"),
}
enum class UnfoldedLayoutMode {
    /** Option 1: Two 6-unit Start columns flanking a fold-safe 14dp gutter. */
    DUAL_6_PLUS_6,
    /** Option 2: Unified 12-unit edge-to-edge tile wall across the entire unfolded display. */
    SEAMLESS_12_COL_WALL,
    /** Option 3: Full-height 6-unit Start column on the left + live Glance, Music & Inbox sidebar on the right. */
    START_PLUS_PANORAMA_HUB,
}

@Immutable
data class PhoneColorScheme(
    val isLight: Boolean,
    val accent: Color,
    val canvas: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val divider: Color,
    val searchBorder: Color,
    val scrim: Color,
) {
    companion object {
        fun from(lightTheme: Boolean, accent: Color): PhoneColorScheme = if (lightTheme) {
            PhoneColorScheme(
                isLight = true,
                accent = accent,
                canvas = Color(0xFFFFFFFF),
                surface = Color(0xFFF2F2F2),
                surfaceSubtle = Color(0xFFE6E6E6),
                textPrimary = Color(0xFF000000),
                textSecondary = Color(0xB8000000),
                textMuted = Color(0x99000000),
                divider = Color(0x22000000),
                searchBorder = Color(0xCC000000),
                scrim = Color(0xCCFFFFFF),
            )
        } else {
            PhoneColorScheme(
                isLight = false,
                accent = accent,
                canvas = Color(0xFF000000),
                surface = Color(0xFF1A1A1A),
                surfaceSubtle = Color(0xFF262626),
                textPrimary = Color(0xFFFFFFFF),
                textSecondary = Color(0xCCFFFFFF),
                textMuted = Color(0x99FFFFFF),
                divider = Color(0x26FFFFFF),
                searchBorder = Color(0xD9FFFFFF),
                scrim = Color(0xD9000000),
            )
        }
    }
}

/**
 * Metro Start typography tokens built on shared `Selawik` (`:core`).
 * `includeFontPadding = false` keeps giant Light numerals and display headers razor-aligned to tile edges.
 */
object PhoneType {
    private val TightPlatform = PlatformTextStyle(includeFontPadding = false)

    private fun s(
        sizeSp: Int,
        weight: FontWeight,
        letterEm: Float = 0f,
        lineHeightSp: Int? = null,
    ): TextStyle = TextStyle(
        fontFamily = MetroFonts.Selawik,
        fontWeight = weight,
        fontSize = sizeSp.sp,
        letterSpacing = letterEm.em,
        lineHeight = (lineHeightSp ?: (sizeSp * 1.15f).toInt()).sp,
        platformStyle = TightPlatform,
    )

    /** Giant Swiss Panorama / Settings title (`settings`, `add live tile`). */
    val PanoramaTitle = s(52, FontWeight.Light, letterEm = -0.025f, lineHeightSp = 54)

    /** WP 8.1 Pivot item title (`theme`, `start`, `foldable`). */
    val Pivot81 = s(38, FontWeight.Light, letterEm = -0.02f, lineHeightSp = 42)

    /** W10M crisp Pivot item title. */
    val Pivot10 = s(22, MetroFonts.SemilightWeight, letterEm = 0f, lineHeightSp = 28)

    /** Section overline (`ACCENT COLOR`, `WALLPAPER MODE`). */
    val SectionLabel = s(14, MetroFonts.SemilightWeight, letterEm = 0.02f, lineHeightSp = 18)

    /** All Apps row label (`20sp Regular`). */
    val AppListRow = s(20, FontWeight.Normal, lineHeightSp = 24)

    /** Accent-bordered alphabet jump square (`a`, `b`, `#`) in All Apps. */
    val JumpHeader = s(24, MetroFonts.SemilightWeight, lineHeightSp = 26)

    /** Semantic Zoom `4x7` Alphabet Jump Grid cell. */
    val JumpGridCell = s(30, MetroFonts.SemilightWeight, lineHeightSp = 32)

    /** Inline folder header title inside Start. */
    val FolderTitle = s(32, FontWeight.Light, letterEm = -0.015f, lineHeightSp = 36)

    /** Bottom-left label on `2x2`, `4x2`, and `4x4` tiles (hidden on `1x1` Small). */
    val TileLabel = s(13, FontWeight.Normal, lineHeightSp = 15)

    /** Compact unread count on `1x1` Small tiles. */
    val TileBadgeSmall = s(18, MetroFonts.SemilightWeight, lineHeightSp = 18)

    /** Crisp unread count on `2x2` / `4x2` / `4x4` tiles. */
    val TileBadgeLarge = s(32, FontWeight.Light, letterEm = -0.02f, lineHeightSp = 32)

    /** Big hero numeral (Calendar day-of-month, Weather temp, Clock). */
    val TileHeroNumeral = s(50, FontWeight.Light, letterEm = -0.03f, lineHeightSp = 50)

    /** Giant Music tile background drifting artist typography. */
    val MusicMarquee = s(56, FontWeight.Light, letterEm = -0.03f, lineHeightSp = 56)

    /** Live Tile back-face sender / event / headline. */
    val TileLiveTitle = s(15, FontWeight.SemiBold, lineHeightSp = 18)

    /** Live Tile back-face message snippet / agenda subline. */
    val TileLiveBody = s(13, FontWeight.Normal, lineHeightSp = 16)

    /** Settings & context menu control labels. */
    val Body = s(16, FontWeight.Normal, lineHeightSp = 21)
    val BodyBold = s(16, FontWeight.SemiBold, lineHeightSp = 21)
    val Caption = s(13, FontWeight.Normal, lineHeightSp = 17)
}

object PhoneDimens {
    /** WP 8.1 tight gutter (`4dp` default; `2dp` W10M ultra-tight option; `6dp` classic). */
    val DefaultTileGap: Dp = 5.dp
    val StartHorizontalPadding: Dp = 12.dp
    val AllAppsIconBox: Dp = 42.dp
    val JumpSquareSize: Dp = 42.dp
    val JumpBorderWidth: Dp = 2.dp
    val SearchBoxHeight: Dp = 42.dp
    val SearchBorderWidth: Dp = 2.dp
    val EditPinDiameter: Dp = 28.dp
}

object PhoneMotion {
    /** Maximum 3D `PlaneProjection` tilt in degrees on a `1x1` / `2x2` tile (`TiltEffect.cs` ~0.25 rad). */
    const val TiltMaxDegrees = 13.5f
    const val TiltPressScale = 0.968f
    const val TiltReleaseMs = 180

    /** TurnstileFeather launch peel & return timings (around screen left hinge `x = 0`). */
    const val TurnstileOutMs = 250
    const val TurnstileInMs = 310
    const val TurnstileOutDeg = 74f
    const val TurnstileInFromDeg = -68f
    const val TurnstileRowStaggerMs = 18
    const val TurnstileColStaggerMs = 10
    const val TurnstileTappedHoldMs = 65

    /** W10M Continuum zoom alternative. */
    const val ContinuumZoomMs = 220

    /** Semantic Zoom `SwivelTransition` half-flip around X-axis. */
    const val SwivelHalfMs = 140
    const val SwivelRowStaggerMs = 12

    /** Live Tile `FlipTile` (X-axis 3D flip) & `PeekTile` (vertical slide) timings. */
    const val LiveFlipHalfMs = 270
    const val LivePeekSlideMs = 580

    /** Inline WP 8.1 Live Folder push-down duration. */
    const val FolderExpandMs = 260

    /** Parallax ratios from WP 8.1 Start Cutout & Panorama specs (`~0.28..0.35`). */
    const val CutoutVerticalParallax = 0.26f
    const val CutoutHorizontalParallax = 0.32f
}

val LocalPhoneColors = staticCompositionLocalOf {
    PhoneColorScheme.from(lightTheme = false, accent = MetroPalette.DefaultCyan)
}

val LocalHeaderEra = staticCompositionLocalOf { HeaderEra.WP81_LOWERCASE }

@Composable
fun MetroPhoneTheme(
    lightTheme: Boolean,
    accent: Color,
    headerEra: HeaderEra,
    content: @Composable () -> Unit,
) {
    val scheme = PhoneColorScheme.from(lightTheme = lightTheme, accent = accent)
    CompositionLocalProvider(
        LocalPhoneColors provides scheme,
        LocalHeaderEra provides headerEra,
        content = content,
    )
}

fun String.eraCase(era: HeaderEra): String = when (era) {
    HeaderEra.WP81_LOWERCASE -> lowercase()
    HeaderEra.W10M_CRISP -> this
}
