package app.metro.launcher.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.metro.core.ui.MetroFonts
import app.metro.core.ui.MetroPalette
import app.metro.core.ui.TileTextColor

/**
 * Design tokens for the late-2014/2015 dashboard. Every dp/sp is a 1080p design pixel because [MetroTheme] scales
 * LocalDensity to windowHeightPx / 1080 (one design px is one device px on the RP6).
 *
 * Text placement: Selawik's line box is 1.2 em with the box centre 0.6 em from its top, so text whose visual centre
 * the spec gives at y is placed with its top at y − 0.6 × size.
 */
object Metro {
    object Colors {
        val Background = Color(0xFF000000)
        val TextPrimary = Color(0xFFFFFFFF)

        /** 80 % white: list sub-lines, secondary text. */
        val TextSecondary = Color(0xCCFFFFFF)

        /** 70 % white: section headers. */
        val TextTertiary = Color(0xB3FFFFFF)

        /** 35 % white: inactive pivot titles. */
        val PivotInactive = Color(0x59FFFFFF)
        val DefaultAccent = Color(0xFF0063B1)

        /** The fixed accent choices; the default is cobalt, `0xFF0063B1`. */
        val Palette: List<Color> = MetroPalette.Console

        /** Art tile fill while its art loads (black in OLED mode). */
        val ArtPlaceholder = Color(0xFF1E1E1E)

        /** List row fill: white 10 %. */
        val RowFill = Color(0x1AFFFFFF)

        /** Hero caption box and media captions: black 60 %. */
        val CaptionBox = Color(0x99000000)

        val MenuPanel = Color(0xF51F1F1F)
        val MenuRow = Color(0xFF333333)
        val MenuScrim = Color(0xBF000000)

        val NotificationsPanel = Color(0xF71A1A1A)
        val NotificationCard = Color(0xFF2B2B2B)
        val NotificationButton = Color(0xFF2B2B2B)

        val CollectionPage = Color(0xFF101010)

        /** The 3 px focus frame. */
        val FocusFrame = Color(0xFFFFFFFF)

        /** Behind the pivot row over a backdrop: 55 % black at x=0 fading to 0 at [Dimens.PivotGradientWidth]. */
        val PivotGradientStart = Color(0x8C000000)

        /** Score chip and the user's own row: accent × 0.6 at 85 %. */
        fun accentDark(accent: Color): Color =
            Color(red = accent.red * 0.6f, green = accent.green * 0.6f, blue = accent.blue * 0.6f, alpha = 0.85f)
    }

    val Selawik: FontFamily = MetroFonts.Selawik

    object Type {
        private val Semilight = FontWeight(350)

        private fun style(size: Int, weight: FontWeight, color: Color = Colors.TextPrimary) =
            TextStyle(fontFamily = Selawik, fontWeight = weight, fontSize = size.sp, color = color)

        /** Pivot, page and panel titles. */
        val Title = style(50, FontWeight.Light)
        val Pivot = Title
        val CollectionTitle = Title

        /** Big numerals (playtime, score). */
        val Numeral = style(60, FontWeight.Light)

        /** Hero caption and feature-tile titles. */
        val HeroCaption = style(42, FontWeight.Light)

        /** Context-menu title (callers tint it 70 %). */
        val MenuTitle = style(30, Semilight)
        val Clock = style(30, Semilight)

        /** List titles and the score chip. */
        val ListTitle = style(24, FontWeight.SemiBold)

        /** Menu rows and category labels. */
        val MenuLabel = style(24, FontWeight.Normal)

        /** Tile labels, up to two lines. */
        val TileLabel = style(24, FontWeight.Normal)
        val ListSubLine = style(24, FontWeight.Normal, Colors.TextSecondary)

        /** Callers (or [app.metro.launcher.ui.components.SectionHeader]) upper-case the text. */
        val SectionHeader = style(20, FontWeight.SemiBold, Colors.TextTertiary).copy(letterSpacing = 0.1.em)
    }

    object Dimens {
        val DesignWidth = 1920.dp
        val DesignHeight = 1080.dp

        // --- Grid -------------------------------------------------------------------------------------------------
        val TileUnit = 210.dp

        /** Gutter between tiles; the focus frame exactly fills it. */
        val TileGap = 6.dp

        /** Tile pitch: unit plus gutter. */
        val Pitch = 216.dp
        val LeftMargin = 99.dp

        /** Between sections inside a pane, and between panes on the strip. */
        val SectionGap = 60.dp

        /** Between a list column and the section beside it (2015 Friends, What's on and Store panes: 42). */
        val ListGap = 42.dp

        /** Tile rows start at 291, 507 and 723; the grid ends at 933. */
        val GridTop = 291.dp
        const val GridRows = 3

        /** Wide tile (Home pins). */
        val WideTileWidth = 372.dp
        val HeroWidth = 858.dp
        val HeroHeight = 426.dp

        /** List rows: four 156-high or six 102-high, gap [TileGap]; both stacks total the 642 of three tile rows. */
        val ListRowTall = 156.dp
        val ListRowShort = 102.dp

        /** Large media tile, with two [MediaSmallWidth] x [TileUnit] tiles below. */
        val LargeMediaWidth = 758.dp
        val LargeMediaHeight = 426.dp
        val MediaSmallWidth = 376.dp

        /** Right edge of on-screen content kept in view by the in-pane scroll (1920 − 60). */
        val KeepInViewRightInset = 60.dp

        // --- Chrome -----------------------------------------------------------------------------------------------
        val ChromeSquare = 54.dp
        val ChromeTop = 63.dp
        val ChromeGap = 6.dp
        val ScoreChipPadding = 15.dp

        /** The mark: a split-hinge live-tile glyph in a [MarkDiameter] box centred at ([MarkCenterX], [MarkCenterY]). */
        val MarkDiameter = 60.dp
        val MarkCenterX = 1791.dp
        val MarkCenterY = 90.dp

        /** Pivot: 50 Light, text centre y=198 → box top 168; titles 54 apart from x=[LeftMargin]. */
        val PivotTop = 168.dp
        val PivotGap = 54.dp
        val PivotGradientWidth = 600.dp

        /** Section header: 20 Semibold with its cap centre at y=252 → box top 241. */
        val SectionHeaderTop = 241.dp

        /** Clock: 30 Semilight, right edge 1824, centre y=1014 → box top 996. Battery sits 18 left of it. */
        val ClockRight = 1824.dp
        val ClockTop = 996.dp
        val ClockBatteryGap = 18.dp

        /** The 2015 backdrop band; black above and below. */
        val BackdropTop = 129.dp
        val BackdropBottom = 951.dp

        // --- Tiles ------------------------------------------------------------------------------------------------
        /** Focus frame: a 3 px white stroke whose inner edge is [FocusFrameOffset] outside the tile (inside for rows). */
        val FocusFrame = 3.dp
        val FocusFrameOffset = 3.dp

        val TileLabelStart = 18.dp
        val TileLabelBottom = 15.dp

        /** Bottom band of a 210 tile kept clear for one label line plus [TileLabelBottom]. */
        val TileLabelBand = 44.dp

        /** Hero caption: a text-hugging box, 80 high, at the hero's bottom-left. */
        val HeroCaptionHeight = 80.dp
        val HeroCaptionInset = 24.dp

        /** Glyph on accent icon tiles. */
        val TileGlyph = 64.dp

        // --- Panes (pane-local x) ---------------------------------------------------------------------------------
        /** Home: Quick settings / Games & apps column. */
        val HomeColumnX = 864.dp
        val HomePinsX = 1134.dp

        val StoreFeature = 642.dp
        val StoreCategoriesX = StoreFeature + ListGap
        val StoreCategoriesWidth = 420.dp
        val CategoryIcon = 48.dp

        val ActivityProfileWidth = 426.dp
        val ActivityTopGamesWidth = 606.dp
        val ActivityPlaytimeWidth = 606.dp
        val ActivityPlaytimeHead = 210.dp

        val NowPlayingStrip = 102.dp
        val WhatsOnNotificationsWidth = 606.dp
        val RecordingWidth = 426.dp
        val RecordingHeight = 318.dp

        // --- Context menu ------------------------------------------------------------------------------------------
        val MenuWidth = 534.dp
        val MenuTitleHeight = 126.dp
        val MenuInset = 33.dp
        val MenuRowHeight = 96.dp
        val MenuRowGap = 3.dp
        val MenuIcon = 30.dp
        val MenuLabelX = 87.dp
        val MenuAccentGap = 9.dp
        val MenuAccentPitch = 100.dp

        // --- Notifications panel ----------------------------------------------------------------------------------
        /** Title "Notifications" (50 Light) centred at y=189 → box top 159. */
        val PanelTitleTop = 159.dp
        val NotificationCard = 426.dp
        val NotificationCardHeader = 102.dp
        val NotificationCardIcon = 66.dp
        val NotificationCardFooter = 102.dp
        val PanelButtonWidth = 240.dp
        val PanelButtonHeight = 87.dp
        val PanelButtonsTop = 813.dp
        val PanelSecondButtonX = 351.dp

        // --- Collection -------------------------------------------------------------------------------------------
        /** Title (50 Light) at x=[LeftMargin], centre y=189 → box top 159. */
        val CollectionTitleTop = 159.dp
        val RailRowWidth = 318.dp
        val RailRowHeight = 99.dp
        val RailPitch = 105.dp
        val CollectionGridX = 501.dp
        val StorageMeterTop = 843.dp
        val StorageMeterBottom = 933.dp

        // --- Tile art (IconTileArtLoader) -------------------------------------------------------------------------
        /** Legacy (non-adaptive) icon size on its average-colour tile. */
        val LegacyIcon = 96.dp

        /** Adaptive-icon layer size on square tiles, as a multiple of the tile height above its label band. */
        const val AdaptiveForegroundScale = 0.9f

        /**
         * Adaptive-icon layer size as a multiple of tile height on wide tiles (hero, Home pins): 0.75 of the hero's
         * height above its caption box, so the centred layer stays clear of the caption.
         */
        val WideForegroundScale = 0.75f * ((HeroHeight - HeroCaptionHeight) / HeroHeight)

        /** Width-to-height ratio from which a tile counts as wide. */
        const val WideTileAspect = 1.25f
    }

    object Motion {
        val Standard: Easing = CubicBezierEasing(0.1f, 0.9f, 0.2f, 1f)
        const val PaneSlideMs = 350

        /** Keeping a focused item in view inside a wide pane. */
        const val InPaneScrollMs = 250
        const val FocusFadeMs = 83
        const val PressScale = 0.97f
        const val PressMs = 80

        /** Context menu: scale 0.9 → 1 plus fade. */
        const val MenuInMs = 200
        const val MenuOutMs = 133
        const val MenuScaleFrom = 0.9f

        /** Notifications panel: fade plus a 40 px rise. */
        const val PanelMs = 250
        val PanelRise: Dp = 40.dp
        const val BackdropFadeMs = 250

        const val FlyoutInMs = 250
        const val FlyoutOutMs = 167
        const val ScreenFadeMs = 167
        const val ScreenSlideMs = 350
        val ScreenSlide: Dp = 40.dp
        const val StaggerPerColumnMs = 33
        val EntranceSlide: Dp = 60.dp
        const val LaunchZoomMs = 250
    }
}

val LocalAccent: ProvidableCompositionLocal<Color> = compositionLocalOf { Metro.Colors.DefaultAccent }

/**
 * Multiplier for see-through tile background alpha, from [app.metro.launcher.core.LauncherPrefs.tileAlpha] (1 in OLED
 * mode). Dynamic, so dragging the opacity slider recomposes only the tiles that read it.
 */
val LocalTileAlpha: ProvidableCompositionLocal<Float> = compositionLocalOf { 1f }

/** OLED black mode: pure black page and art placeholders, no backdrop. Provided by the activity; default off. */
val LocalOled: ProvidableCompositionLocal<Boolean> = compositionLocalOf { false }

/** Uniform tile text color override (`Auto`, `White`, or `Black`). Provided by [app.metro.launcher.MetroHost]. */
val LocalTileTextColor: ProvidableCompositionLocal<TileTextColor> = compositionLocalOf { TileTextColor.AUTO }
