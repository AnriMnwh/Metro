package app.metro.phone.ui.screens

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.metro.core.lan.QrMatrix
import app.metro.core.model.AppKey
import app.metro.core.model.UiSound
import app.metro.core.system.CoreMediaStore.hasVisualMediaAccess
import app.metro.core.system.FoldablePostureClassifier
import app.metro.core.ui.MetroPalette
import app.metro.core.ui.TileTextColor
import app.metro.core.ui.contentOnSurface
import app.metro.core.ui.resolveTileContentColor
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.data.AiAvailabilityState
import app.metro.phone.data.AiLayoutArchitect
import app.metro.phone.data.LayoutDiffPreview
import app.metro.phone.data.OnDeviceAiRuntime
import app.metro.phone.data.StartLayoutStore
import app.metro.phone.data.Tier2ModelSpec
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.QuickActionType
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.system.InstalledWidgetCandidate
import app.metro.phone.ui.components.FullStartWallpaperLayer
import app.metro.phone.ui.components.LocalCutoutWallpaper
import app.metro.phone.ui.components.MetroActionButton
import app.metro.phone.ui.components.MetroGlyph
import app.metro.phone.ui.components.MetroGlyphIcon
import app.metro.phone.ui.components.MetroHairlineDivider
import app.metro.phone.ui.components.MetroRadioOptionRow
import app.metro.phone.ui.components.MetroSegmentedControl
import app.metro.phone.ui.components.MetroSettingsCard
import app.metro.phone.ui.components.MetroSliderRow
import app.metro.phone.ui.components.MetroToggleSwitch
import app.metro.phone.ui.components.wpCutoutTileBackground
import app.metro.phone.ui.theme.AllAppsViewMode
import app.metro.phone.ui.theme.EmptySpaceDoubleTap
import app.metro.phone.ui.theme.FocusProfile
import app.metro.phone.ui.theme.HeaderEra
import app.metro.phone.ui.theme.HomeButtonAction
import app.metro.phone.ui.theme.LaunchTransitionStyle
import app.metro.phone.ui.theme.LiveTileCadence
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.NotificationBadgeStyle
import app.metro.phone.ui.theme.PhoneType
import app.metro.phone.ui.theme.SwipeDownGesture
import app.metro.phone.ui.theme.TileLabelMode
import app.metro.phone.ui.theme.UnfoldedLayoutMode
import app.metro.phone.ui.theme.WallpaperStyle
import app.metro.phone.ui.theme.eraCase
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// --- 1. Consolidated 3-Tab Metro Settings (Plain English + Collapsible Advanced Options) ---------------------------

private enum class SettingsSubPage { NONE, HIDDEN_APPS, LOCKED_VAULT, BACKUP_SYNC }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneSettingsScreen(
    prefs: PhonePrefs,
    posture: ScreenPosture,
    initialPivot: Int = 0,
    onClose: () -> Unit,
    onPickWallpaper: (ScreenPosture) -> Unit,
    onAdjustWallpaper: (ScreenPosture) -> Unit,
    onExportJsonBackup: () -> Unit,
    onImportJsonBackup: () -> Unit,
    onRequestPermission: (String) -> Unit,
    onRequestPhotoPermissions: () -> Unit,
    onLaunchSetupGuide: () -> Unit,
    onImportLocalAiModel: (() -> Unit)? = null,
    onOpenExperienceMode: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()

    val topInset = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val bottomImeOrNav = WindowInsets.ime.union(WindowInsets.navigationBars)

    val pivots = listOf("Look", "Layout", "System")
    val pivotHints = listOf(
        "Colors, wallpaper & tile style",
        "Home screen size, hubs & gestures",
        "Default home, live tiles, smart features & backup",
    )
    val pagerState = rememberPagerState(initialPage = initialPivot.coerceIn(0, 2), pageCount = { pivots.size })
    var subPage by remember { mutableStateOf(SettingsSubPage.NONE) }
    val subPageScroll = rememberScrollState()

    BackHandler(enabled = subPage != SettingsSubPage.NONE) {
        graph.sounds.play(UiSound.BACK)
        subPage = SettingsSubPage.NONE
    }

    LaunchedEffect(subPage) {
        subPageScroll.scrollTo(0)
        if (subPage != SettingsSubPage.BACKUP_SYNC) graph.lanClone.stop()
    }
    DisposableEffect(Unit) {
        onDispose { graph.lanClone.stop() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(bottomImeOrNav)
            .padding(top = topInset + 2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val headerTitle = when (subPage) {
                SettingsSubPage.NONE -> "Settings"
                SettingsSubPage.HIDDEN_APPS -> "Hidden apps"
                SettingsSubPage.LOCKED_VAULT -> "Locked tiles"
                SettingsSubPage.BACKUP_SYNC -> "Backup & transfer"
            }
            BasicText(
                text = headerTitle.eraCase(prefs.headerEra),
                style = PhoneType.PanoramaTitle.copy(color = scheme.textPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .size(48.dp)
                    .clickable {
                        graph.sounds.play(UiSound.BACK)
                        if (subPage != SettingsSubPage.NONE) subPage = SettingsSubPage.NONE else onClose()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .border(1.5.dp, scheme.textSecondary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    MetroGlyphIcon(MetroGlyph.CLOSE, tint = scheme.textPrimary, modifier = Modifier.size(16.dp))
                }
            }
        }

        if (subPage == SettingsSubPage.NONE) {
            // Swipeable Metro Pivot headers
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                pivots.forEachIndexed { idx, title ->
                    val active = pagerState.currentPage == idx
                    Column(
                        modifier = Modifier
                            .clickable {
                                graph.sounds.play(UiSound.PANE)
                                scope.launch { pagerState.animateScrollToPage(idx) }
                            }
                            .padding(bottom = 2.dp),
                    ) {
                        BasicText(
                            text = title.eraCase(prefs.headerEra),
                            style = (if (prefs.headerEra == HeaderEra.WP81_LOWERCASE) PhoneType.Pivot81 else PhoneType.Pivot10).copy(
                                color = if (active) scheme.textPrimary else scheme.textMuted,
                            ),
                        )
                        Box(
                            Modifier
                                .padding(top = 6.dp)
                                .size(width = if (active) 38.dp else 0.dp, height = 3.dp)
                                .background(scheme.accent),
                        )
                    }
                }
            }
            BasicText(
                text = pivotHints[pagerState.currentPage.coerceIn(0, pivotHints.lastIndex)],
                style = PhoneType.Caption.copy(color = scheme.textSecondary),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 10.dp),
            )
            MetroHairlineDivider()
        } else {
            BasicText(
                text = "← Back to settings",
                style = PhoneType.BodyBold.copy(color = scheme.accent),
                modifier = Modifier
                    .padding(horizontal = 22.dp, vertical = 8.dp)
                    .clickable {
                        graph.sounds.play(UiSound.BACK)
                        subPage = SettingsSubPage.NONE
                    }
                    .padding(vertical = 4.dp),
            )
            MetroHairlineDivider()
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                userScrollEnabled = subPage == SettingsSubPage.NONE,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    when (page) {
                        0 -> LookSettingsBody(prefs, posture, onPickWallpaper, onAdjustWallpaper)
                        1 -> LayoutSettingsBody(prefs, posture, onImportLocalAiModel = onImportLocalAiModel)
                        else -> SystemSettingsBody(
                            prefs = prefs,
                            posture = posture,
                            activity = context as? Activity,
                            onOpenHiddenApps = { subPage = SettingsSubPage.HIDDEN_APPS },
                            onOpenLockedVault = { subPage = SettingsSubPage.LOCKED_VAULT },
                            onOpenBackupSync = { subPage = SettingsSubPage.BACKUP_SYNC },
                            onRequestPermission = onRequestPermission,
                            onRequestPhotoPermissions = onRequestPhotoPermissions,
                            onLaunchSetupGuide = onLaunchSetupGuide,
                            onImportLocalAiModel = onImportLocalAiModel,
                            onOpenExperienceMode = onOpenExperienceMode,
                        )
                    }
                }
            }
            if (subPage != SettingsSubPage.NONE) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(scheme.canvas)
                        .verticalScroll(subPageScroll)
                        .padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    when (subPage) {
                        SettingsSubPage.HIDDEN_APPS -> HiddenAppsManagerSubPage()
                        SettingsSubPage.LOCKED_VAULT -> LockedVaultSubPage()
                        SettingsSubPage.BACKUP_SYNC -> SyncClonePivotBody(prefs, onExportJsonBackup, onImportJsonBackup)
                        SettingsSubPage.NONE -> Unit
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookSettingsBody(
    prefs: PhonePrefs,
    posture: ScreenPosture,
    onPickWallpaper: (ScreenPosture) -> Unit,
    onAdjustWallpaper: (ScreenPosture) -> Unit,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val isFoldableDevice = remember(context, posture, prefs.separateFoldedUnfoldedWallpapers) {
        FoldablePostureClassifier.hasHingeSensor(context) ||
            posture == ScreenPosture.UNFOLDED_INNER ||
            prefs.separateFoldedUnfoldedWallpapers
    }
    var showAdvancedStyle by remember { mutableStateOf(false) }
    val installedPacks by produceState(initialValue = emptyList<app.metro.core.apps.InstalledIconPack>(), showAdvancedStyle) {
        if (showAdvancedStyle) {
            value = withContext(Dispatchers.IO) { graph.icons.listInstalledIconPacks() }
        }
    }
    var hexInput by remember { mutableStateOf("") }

    // 1. Real Live Interactive Preview (decoupled from Start scroll/pager parallax, accurate contrast!)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("LIVE PREVIEW")
        val wp = LocalCutoutWallpaper.current
        val previewWp = remember(wp) {
            wp.copy(scrollOffsetPx = { 0f }, pagerFraction = { 0f })
        }
        val previewShape = RoundedCornerShape(prefs.tileCornerRadiusDp.dp)
        val isCutoutPreview = prefs.wallpaperStyle == WallpaperStyle.WP81_CUTOUT_PARALLAX ||
            prefs.wallpaperStyle == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT
        val isFullBgPreview = prefs.wallpaperStyle == WallpaperStyle.W10M_FULL_TRANSLUCENT
        val hasFullBgArt = (isFullBgPreview && previewWp.bitmap != null) ||
            prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER
        val previewFill = scheme.accent.copy(
            alpha = if (isFullBgPreview || prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER) prefs.tileAlpha else 1f,
        )
        val previewBackdrop = if (hasFullBgArt) Color(0xFF1A1A1A) else scheme.canvas
        val autoPreviewFg = if (isCutoutPreview && previewWp.bitmap != null) {
            Color.White
        } else {
            contentOnSurface(scheme.accent, previewFill.alpha, backdrop = previewBackdrop)
        }
        val previewFg = resolveTileContentColor(prefs.tileTextColor, autoPreviewFg)
        val previewIconDp = (38f * (prefs.iconScalePct / 100f)).dp
        val previewCanvasBg = if (prefs.lightTheme) Color(0xFFFFFFFF) else Color(0xFF000000)

        CompositionLocalProvider(LocalCutoutWallpaper provides previewWp) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(126.dp)
                    .background(previewCanvasBg)
                    .border(1.dp, scheme.divider),
            ) {
                if (isFullBgPreview && previewWp.bitmap != null) {
                    FullStartWallpaperLayer(previewWp, Modifier.fillMaxSize())
                } else if (prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                androidx.compose.ui.graphics.Brush.linearGradient(
                                    listOf(scheme.accent.copy(alpha = 0.55f), Color(0xFF1A2230)),
                                ),
                            ),
                    )
                }
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(prefs.tileGapDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(90.dp)
                            .clip(previewShape)
                            .wpCutoutTileBackground(enabled = isCutoutPreview, fallbackColor = previewFill)
                            .padding(8.dp),
                    ) {
                        MetroGlyphIcon(MetroGlyph.PEOPLE, tint = previewFg, modifier = Modifier.align(Alignment.Center).size(previewIconDp))
                        if (prefs.badgeStyle != NotificationBadgeStyle.OFF) {
                            if (prefs.badgeStyle == NotificationBadgeStyle.DOT_ONLY) {
                                Box(Modifier.align(Alignment.TopEnd).size(9.dp).clip(CircleShape).background(previewFg))
                            } else {
                                BasicText("3", style = PhoneType.BodyBold.copy(color = previewFg), modifier = Modifier.align(Alignment.TopEnd))
                            }
                        }
                        if (prefs.tileLabelMode != TileLabelMode.ALWAYS_HIDE) {
                            BasicText("Messages", style = PhoneType.TileLabel.copy(color = previewFg), modifier = Modifier.align(Alignment.BottomStart))
                        }
                    }
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(previewShape)
                            .wpCutoutTileBackground(enabled = isCutoutPreview, fallbackColor = previewFill)
                            .padding(4.dp),
                    ) {
                        MetroGlyphIcon(MetroGlyph.MUSIC, tint = previewFg, modifier = Modifier.align(Alignment.Center).size((22f * (prefs.iconScalePct / 100f)).dp))
                        if (prefs.tileLabelMode == TileLabelMode.ALWAYS_SHOW) {
                            BasicText("M", style = PhoneType.Caption.copy(color = previewFg), modifier = Modifier.align(Alignment.BottomStart))
                        }
                    }
                    val textOnPreview = if (hasFullBgArt) Color.White else scheme.textPrimary
                    val subOnPreview = if (hasFullBgArt) Color.White.copy(alpha = 0.85f) else scheme.textSecondary
                    Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val styleName = when (prefs.wallpaperStyle) {
                            WallpaperStyle.WP81_CUTOUT_PARALLAX -> "Photo inside tiles"
                            WallpaperStyle.FLUENT_ACRYLIC_CUTOUT -> "Frosted glass"
                            WallpaperStyle.W10M_FULL_TRANSLUCENT -> "See-through tiles"
                            WallpaperStyle.SYSTEM_LIVE_WALLPAPER -> "Phone's live wallpaper"
                            WallpaperStyle.SOLID_CANVAS -> "Solid color"
                        }
                        BasicText(styleName, style = PhoneType.BodyBold.copy(color = textOnPreview))
                        BasicText(
                            if (prefs.lightTheme) "Light canvas" else "Dark canvas",
                            style = PhoneType.Caption.copy(color = subOnPreview),
                        )
                        BasicText("Badges: ${prefs.badgeStyle.label}", style = PhoneType.Caption.copy(color = subOnPreview.copy(alpha = 0.8f)))
                    }
                }
            }
        }
    }

    // 2. Background Theme (Clean Segmented Control)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("BACKGROUND")
        MetroSegmentedControl(
            options = listOf(false to "Dark (Black)", true to "Light (White)"),
            selected = prefs.lightTheme,
            onSelect = { isLight ->
                graph.sounds.play(UiSound.SELECT)
                scope.launch { graph.settings.update { it.copy(lightTheme = isLight) } }
            },
        )
    }

    // 3. Tile Color (Wallpaper-Extracted Lumia Palette + Classic Lumia Swatches)
    val extractedPalette = remember(prefs.wallpaperPaletteCsv) { prefs.wallpaperPalette() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("TILE COLOR")
        MetroSettingsCard {
            SettingsToggleRow(
                label = "Match my phone's wallpaper colors",
                subtitle = "Automatically adapts tile accents to your wallpaper",
                checked = prefs.dynamicSystemAccent,
            ) {
                graph.sounds.play(UiSound.SELECT)
                scope.launch { graph.settings.update { it.copy(dynamicSystemAccent = !it.dynamicSystemAccent) } }
            }
            if (extractedPalette.isNotEmpty()) {
                MetroHairlineDivider()
                Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicText("FROM YOUR WALLPAPER", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for (argb in extractedPalette) {
                            val selected = !prefs.dynamicSystemAccent && prefs.accentArgb == argb
                            Box(
                                Modifier
                                    .size(40.dp)
                                    .background(Color(argb))
                                    .then(if (selected) Modifier.border(3.dp, scheme.textPrimary) else Modifier)
                                    .clickable {
                                        graph.sounds.play(UiSound.SELECT)
                                        scope.launch { graph.settings.update { it.copy(accentArgb = argb, dynamicSystemAccent = false) } }
                                    },
                            )
                        }
                    }
                }
            }
            MetroHairlineDivider()
            FlowRow(
                modifier = Modifier.padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (swatch in MetroPalette.StartAccents) {
                    val argb = swatch.color.toArgb()
                    val selected = !prefs.dynamicSystemAccent && prefs.accentArgb == argb
                    Box(
                        Modifier
                            .size(40.dp)
                            .background(swatch.color)
                            .then(if (selected) Modifier.border(3.dp, scheme.textPrimary) else Modifier)
                            .clickable {
                                graph.sounds.play(UiSound.SELECT)
                                scope.launch { graph.settings.update { it.copy(accentArgb = argb, dynamicSystemAccent = false) } }
                            },
                    )
                }
            }
        }
    }

    // 3b. Tile Text Color (Uniform Auto / White / Black inside tiles)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("TILE TEXT COLOR")
        MetroSegmentedControl(
            options = TileTextColor.entries.map { it to it.label },
            selected = prefs.tileTextColor,
            onSelect = { mode ->
                graph.sounds.play(UiSound.SELECT)
                scope.launch { graph.settings.update { it.copy(tileTextColor = mode) } }
            },
        )
    }

    // 4. Wallpaper Style (Structured Radio Option Card + Photo Actions + Real Sliders!)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("WALLPAPER STYLE")
        val styles = listOf(
            Triple(WallpaperStyle.WP81_CUTOUT_PARALLAX, "Photo inside tiles", "Your photo shows through tiles with subtle 3D depth"),
            Triple(WallpaperStyle.FLUENT_ACRYLIC_CUTOUT, "Frosted glass", "Soft blurred glass tiles tinted with your color"),
            Triple(WallpaperStyle.W10M_FULL_TRANSLUCENT, "See-through tiles", "Full photo behind semi-transparent tiles"),
            Triple(WallpaperStyle.SYSTEM_LIVE_WALLPAPER, "Phone's live wallpaper", "Shows your Android live or static wallpaper behind tiles"),
            Triple(WallpaperStyle.SOLID_CANVAS, "Solid color", "Clean solid tiles on a plain background"),
        )
        MetroSettingsCard {
            styles.forEachIndexed { index, (st, title, desc) ->
                if (index > 0) MetroHairlineDivider()
                MetroRadioOptionRow(
                    title = title,
                    subtitle = desc,
                    selected = prefs.wallpaperStyle == st,
                    onClick = {
                        graph.sounds.play(UiSound.SELECT)
                        scope.launch { graph.settings.update { it.copy(wallpaperStyle = st) } }
                    },
                )
            }
        }

        if (prefs.wallpaperStyle != WallpaperStyle.SOLID_CANVAS && prefs.wallpaperStyle != WallpaperStyle.SYSTEM_LIVE_WALLPAPER) {
            MetroSettingsCard {
                if (isFoldableDevice) {
                    SettingsToggleRow(
                        label = "Different photo when unfolded",
                        subtitle = "Set one wallpaper on the front screen and another inside",
                        checked = prefs.separateFoldedUnfoldedWallpapers,
                    ) {
                        scope.launch {
                            graph.settings.update { it.copy(separateFoldedUnfoldedWallpapers = !it.separateFoldedUnfoldedWallpapers) }
                        }
                    }
                    MetroHairlineDivider()
                }
                if (!prefs.separateFoldedUnfoldedWallpapers) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MetroActionButton(
                            text = "Choose photo",
                            primary = true,
                            onClick = { onPickWallpaper(ScreenPosture.COVER_OR_PHONE) },
                            modifier = Modifier.weight(1f),
                        )
                        MetroActionButton(
                            text = "Adjust crop",
                            onClick = { onAdjustWallpaper(ScreenPosture.COVER_OR_PHONE) },
                            modifier = Modifier.weight(1f),
                        )
                        if (prefs.hasWallpaper) {
                            MetroActionButton(
                                text = "Reset",
                                onClick = { scope.launch { graph.settings.clearWallpaper(ScreenPosture.COVER_OR_PHONE) } },
                            )
                        }
                    }
                } else {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        BasicText(
                            text = "Front / folded photo" + if (prefs.hasWallpaper) " · ${(prefs.wallpaperZoom * 100).roundToInt()}% zoom" else " · default",
                            style = PhoneType.Caption.copy(color = scheme.textSecondary),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetroActionButton("Choose", primary = true, onClick = { onPickWallpaper(ScreenPosture.COVER_OR_PHONE) }, modifier = Modifier.weight(1f))
                            MetroActionButton("Adjust", onClick = { onAdjustWallpaper(ScreenPosture.COVER_OR_PHONE) }, modifier = Modifier.weight(1f))
                            if (prefs.hasWallpaper) {
                                MetroActionButton("Reset", onClick = { scope.launch { graph.settings.clearWallpaper(ScreenPosture.COVER_OR_PHONE) } })
                            }
                        }
                        MetroHairlineDivider()
                        BasicText(
                            text = "Unfolded inner photo" + if (prefs.hasInnerWallpaper) " · ${(prefs.innerWallpaperZoom * 100).roundToInt()}% zoom" else " · uses folded",
                            style = PhoneType.Caption.copy(color = scheme.textSecondary),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetroActionButton("Choose", primary = true, onClick = { onPickWallpaper(ScreenPosture.UNFOLDED_INNER) }, modifier = Modifier.weight(1f))
                            MetroActionButton("Adjust", onClick = { onAdjustWallpaper(ScreenPosture.UNFOLDED_INNER) }, modifier = Modifier.weight(1f))
                            if (prefs.hasInnerWallpaper) {
                                MetroActionButton("Reset", onClick = { scope.launch { graph.settings.clearWallpaper(ScreenPosture.UNFOLDED_INNER) } })
                            }
                        }
                    }
                }
            }
        }

        if (prefs.wallpaperStyle != WallpaperStyle.SOLID_CANVAS) {
            MetroSettingsCard {
                if (prefs.wallpaperStyle == WallpaperStyle.W10M_FULL_TRANSLUCENT || prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER) {
                    MetroSliderRow(
                        label = "Tile solidness",
                        valueText = "${(prefs.tileAlpha * 100).roundToInt()}%",
                        fraction = ((prefs.tileAlpha - 0.15f) / 0.85f).coerceIn(0f, 1f),
                        onFractionChange = { f ->
                            val next = (0.15f + f * 0.85f).coerceIn(0.15f, 1f)
                            val snapped = (next * 20).roundToInt() / 20f
                            scope.launch { graph.settings.update { it.copy(tileAlpha = snapped) } }
                        },
                    )
                    MetroHairlineDivider()
                }
                MetroSliderRow(
                    label = "Darken wallpaper",
                    subtitle = "Makes white tile text easier to read over bright photos",
                    valueText = "${(prefs.wallpaperDim * 100).roundToInt()}%",
                    fraction = (prefs.wallpaperDim / 0.80f).coerceIn(0f, 1f),
                    onFractionChange = { f ->
                        val next = (f * 0.80f).coerceIn(0f, 0.80f)
                        val snapped = (next * 25).roundToInt() / 25f
                        scope.launch { graph.settings.update { it.copy(wallpaperDim = snapped) } }
                    },
                )
            }
        }
    }

    // 5. Collapsible Power-User Style Options
    SettingsExpandableCard(
        title = "More style options",
        subtitle = "Spacing, icon size, corners, badges, flip speed & icon packs",
        expanded = showAdvancedStyle,
        onToggle = {
            graph.sounds.play(UiSound.PANE)
            showAdvancedStyle = !showAdvancedStyle
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("CUSTOM HEX COLOR")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .background(scheme.surface)
                        .border(1.dp, scheme.divider)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (hexInput.isEmpty()) {
                        BasicText("Custom #RRGGBB (e.g. #00B294)", style = PhoneType.Caption.copy(color = scheme.textMuted))
                    }
                    BasicTextField(
                        value = hexInput,
                        onValueChange = { hexInput = it.take(9) },
                        singleLine = true,
                        textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                        cursorBrush = SolidColor(scheme.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                MetroActionButton("Apply", primary = hexInput.length >= 6, onClick = {
                    parseHexColorOrNull(hexInput)?.let { parsed ->
                        graph.sounds.play(UiSound.SELECT)
                        scope.launch { graph.settings.update { it.copy(accentArgb = parsed, dynamicSystemAccent = false) } }
                        hexInput = ""
                    }
                })
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("SPACING, ICON SIZE & CORNERS")
            MetroSettingsCard {
                MetroSliderRow(
                    label = "Space between tiles",
                    valueText = "${prefs.tileGapDp}dp",
                    fraction = (prefs.tileGapDp / 10f).coerceIn(0f, 1f),
                    onFractionChange = { f ->
                        val next = (f * 10f).roundToInt().coerceIn(0, 10)
                        scope.launch { graph.settings.update { it.copy(tileGapDp = next) } }
                    },
                )
                MetroHairlineDivider()
                MetroSliderRow(
                    label = "Side edge margins",
                    valueText = "${prefs.startSidePaddingDp}dp",
                    fraction = (prefs.startSidePaddingDp / 16f).coerceIn(0f, 1f),
                    onFractionChange = { f ->
                        val next = ((f * 8f).roundToInt() * 2).coerceIn(0, 16)
                        scope.launch { graph.settings.update { it.copy(startSidePaddingDp = next) } }
                    },
                )
                MetroHairlineDivider()
                MetroSliderRow(
                    label = "Icon size inside tiles",
                    valueText = "${prefs.iconScalePct}%",
                    fraction = ((prefs.iconScalePct - 75) / 55f).coerceIn(0f, 1f),
                    onFractionChange = { f ->
                        val next = (75 + ((f * 11f).roundToInt() * 5)).coerceIn(75, 130)
                        scope.launch { graph.settings.update { it.copy(iconScalePct = next) } }
                    },
                )
            }
            MetroSegmentedControl(
                options = listOf(0 to "Sharp", 2 to "Subtle", 4 to "Rounded", 8 to "Soft"),
                selected = prefs.tileCornerRadiusDp,
                onSelect = { rad -> scope.launch { graph.settings.update { it.copy(tileCornerRadiusDp = rad) } } },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("APP NAMES, BADGES & LIVE FLIP SPEED")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (lm in TileLabelMode.entries) {
                    MetroOutlineChip(lm.label, selected = prefs.tileLabelMode == lm, onClick = {
                        scope.launch { graph.settings.update { it.copy(tileLabelMode = lm) } }
                    })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (bs in NotificationBadgeStyle.entries) {
                    MetroOutlineChip(bs.label, selected = prefs.badgeStyle == bs, onClick = {
                        scope.launch { graph.settings.update { it.copy(badgeStyle = bs) } }
                    })
                }
            }
            MetroSegmentedControl(
                options = LiveTileCadence.entries.map { it to it.label },
                selected = prefs.liveTileCadence,
                onSelect = { cad -> scope.launch { graph.settings.update { it.copy(liveTileCadence = cad) } } },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("HEADINGS & APP OPEN ANIMATION")
            MetroSegmentedControl(
                options = listOf(HeaderEra.WP81_LOWERCASE to "Lowercase", HeaderEra.W10M_CRISP to "Capitalized"),
                selected = prefs.headerEra,
                onSelect = { era -> scope.launch { graph.settings.update { it.copy(headerEra = era) } } },
            )
            MetroSegmentedControl(
                options = listOf(
                    LaunchTransitionStyle.WP81_TURNSTILE_FEATHER to "Classic flip",
                    LaunchTransitionStyle.W10M_CONTINUUM_ZOOM to "Zoom",
                ),
                selected = prefs.launchTransition,
                onSelect = { tr -> scope.launch { graph.settings.update { it.copy(launchTransition = tr) } } },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("ICON PACK")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MetroOutlineChip("Default icons", selected = prefs.iconPackPackage.isEmpty(), onClick = {
                    scope.launch { graph.settings.update { it.copy(iconPackPackage = "") } }
                })
                for (pack in installedPacks) {
                    MetroOutlineChip(pack.label, selected = prefs.iconPackPackage == pack.packageName, onClick = {
                        scope.launch { graph.settings.update { it.copy(iconPackPackage = pack.packageName) } }
                    })
                }
            }
            if (installedPacks.isEmpty()) {
                BasicText("Any icon pack installed from the Play Store will appear here.", style = PhoneType.Caption.copy(color = scheme.textMuted))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LayoutSettingsBody(
    prefs: PhonePrefs,
    posture: ScreenPosture,
    onImportLocalAiModel: (() -> Unit)? = null,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val apps by graph.catalog.apps.collectAsState()
    val currentTiles by graph.layouts.tilesFor(posture).collectAsState()
    val hasLocked by graph.lockedAppKeys.collectAsState()
    val lockedPackages by graph.lockedPackages.collectAsState()
    val hiddenApps by graph.layouts.hiddenApps.collectAsState()
    val aiState by graph.aiRuntime.state.collectAsState()
    val canUndoArchitect by graph.layouts.canUndoArchitect.collectAsState()
    val isFoldableDevice = remember(context, posture) {
        FoldablePostureClassifier.hasHingeSensor(context) || posture == ScreenPosture.UNFOLDED_INNER
    }
    var showMoreLayout by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var architectPrompt by remember { mutableStateOf("") }
    var architectBusy by remember { mutableStateOf(false) }
    var architectPreview by remember { mutableStateOf<LayoutDiffPreview?>(null) }
    var architectFeedback by remember { mutableStateOf<String?>(null) }
    var architectJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var architectSeq by remember { mutableIntStateOf(0) }

    // Never allow an in-flight or stale preview to overwrite a different posture or mutated tile list
    LaunchedEffect(posture, currentTiles) {
        architectSeq++
        architectJob?.cancel()
        architectJob = null
        architectBusy = false
        architectPreview = null
    }

    fun guardLayoutOverwrite(title: String, block: () -> Unit) {
        if (graph.hasAnyLockedTile.value) {
            graph.biometrics.authenticate(context, title, onSuccess = block)
        } else {
            block()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("HOME SCREEN TILE SIZE")
        MetroSegmentedControl(
            options = listOf(4 to "Large (4)", 6 to "Balanced (6)", 8 to "Compact (8)"),
            selected = prefs.coverColumns,
            onSelect = { cols ->
                graph.sounds.play(UiSound.SELECT)
                scope.launch { graph.settings.update { it.copy(coverColumns = cols) } }
            },
        )
        BasicText(
            text = "Choose bigger tiles for easier reading, or more tiles on screen at once.",
            style = PhoneType.Caption.copy(color = scheme.textSecondary),
        )
    }

    if (isFoldableDevice) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("UNFOLDED FOLDABLE SCREEN")
            val foldChoices = listOf(
                Triple(UnfoldedLayoutMode.DUAL_6_PLUS_6, "Two side-by-side pages", "Two balanced tile columns with comfortable fold spacing"),
                Triple(UnfoldedLayoutMode.SEAMLESS_12_COL_WALL, "One wide tile wall", "One continuous grid across the entire unfolded screen"),
                Triple(UnfoldedLayoutMode.START_PLUS_PANORAMA_HUB, "Tiles + Today sidebar", "Your tiles on the left with calendar, music, and inbox on the right"),
            )
            MetroSettingsCard {
                foldChoices.forEachIndexed { idx, (mode, title, desc) ->
                    if (idx > 0) MetroHairlineDivider()
                    MetroRadioOptionRow(
                        title = title,
                        subtitle = desc,
                        selected = prefs.unfoldedMode == mode,
                        onClick = {
                            graph.sounds.play(UiSound.SELECT)
                            scope.launch { graph.settings.update { it.copy(unfoldedMode = mode) } }
                        },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetroActionButton(
                    text = "Copy folded → unfolded",
                    onClick = {
                        guardLayoutOverwrite("Copy folded layout over unfolded") {
                            graph.sounds.play(UiSound.SELECT)
                            scope.launch { graph.layouts.copyCoverToInner() }
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                MetroActionButton(
                    text = "Copy unfolded → folded",
                    onClick = {
                        guardLayoutOverwrite("Copy unfolded layout over folded") {
                            graph.sounds.play(UiSound.SELECT)
                            scope.launch { graph.layouts.copyInnerToCover() }
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("APPS LIST & FEEDBACK")
        MetroSegmentedControl(
            options = AllAppsViewMode.entries.map { it to it.label },
            selected = prefs.allAppsViewMode,
            onSelect = { vm ->
                graph.sounds.play(UiSound.SELECT)
                scope.launch { graph.settings.update { it.copy(allAppsViewMode = vm) } }
            },
        )
        MetroSettingsCard {
            SettingsToggleRow(
                label = "Sounds when tapping tiles",
                checked = prefs.soundsOn,
            ) {
                scope.launch { graph.settings.update { it.copy(soundsOn = !it.soundsOn) } }
            }
            MetroHairlineDivider()
            SettingsToggleRow(
                label = "Gentle vibration feedback",
                subtitle = "Soft tap feel and subtle tile tilt when pressing",
                checked = prefs.hapticTilt,
            ) {
                scope.launch { graph.settings.update { it.copy(hapticTilt = !it.hapticTilt) } }
            }
            MetroHairlineDivider()
            SettingsToggleRow(
                label = "Preview Live Tiles in Metro Hub first",
                subtitle = "Tap People, Weather, Calendar or Music for a quick hub view before opening the full app",
                checked = prefs.openHubFirst,
            ) {
                graph.sounds.play(UiSound.SELECT)
                scope.launch { graph.settings.update { it.copy(openHubFirst = !it.openHubFirst) } }
            }
            MetroHairlineDivider()
            SettingsToggleRow(
                label = "Allow extra-large 4×4 tiles",
                checked = prefs.allowLargeTiles,
            ) {
                scope.launch { graph.settings.update { it.copy(allowLargeTiles = !it.allowLargeTiles) } }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSection("GESTURES & SHORTCUTS")
        MetroSettingsCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText("Swipe down on home screen", style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (gest in SwipeDownGesture.entries) {
                        MetroOutlineChip(gest.label, selected = prefs.swipeDownGesture == gest, onClick = {
                            scope.launch {
                                graph.settings.update {
                                    it.copy(
                                        swipeDownGesture = gest,
                                        swipeDownNotifications = gest != SwipeDownGesture.OFF,
                                    )
                                }
                            }
                        })
                    }
                }
            }
            MetroHairlineDivider()
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText("Double-tap empty space", style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (act in EmptySpaceDoubleTap.entries) {
                        MetroOutlineChip(act.label, selected = prefs.doubleTapAction == act, onClick = {
                            scope.launch { graph.settings.update { it.copy(doubleTapAction = act) } }
                        })
                    }
                }
            }
            MetroHairlineDivider()
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText("Pressing Home while already on Start", style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (ha in HomeButtonAction.entries) {
                        MetroOutlineChip(ha.label, selected = prefs.homeButtonAction == ha, onClick = {
                            scope.launch { graph.settings.update { it.copy(homeButtonAction = ha) } }
                        })
                    }
                }
            }
        }
    }

    // Real On-Device AI Layout Helper (lives in Settings → Layout, non-destructive with Diff Preview!)
    if (prefs.aiFeaturesEnabled && prefs.aiStartArchitect) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("AI LAYOUT HELPER")
            if (!aiState.isInferenceReady) {
                OnDeviceAiTierPanel(
                    prefs = prefs,
                    aiState = aiState,
                    onImportLocalModel = onImportLocalAiModel,
                )
            } else {
                BasicText(
                    text = "Describe a layout change to preview before applying.",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(scheme.surface)
                        .border(1.dp, scheme.divider)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (architectPrompt.isEmpty()) {
                        BasicText("e.g. Move Camera to top, make Music wide, group social apps...", style = PhoneType.Caption.copy(color = scheme.textMuted))
                    }
                    BasicTextField(
                        value = architectPrompt,
                        onValueChange = { architectPrompt = it },
                        singleLine = false,
                        maxLines = 3,
                        textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                        cursorBrush = SolidColor(scheme.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (sample in listOf(
                        "Move Camera & Messages to top",
                        "Make Music & Calendar wide",
                        "Style Weather & Photos as frosted glass",
                        "Group banking apps into a locked vault folder",
                    )) {
                        MetroOutlineChip(sample, selected = architectPrompt == sample, onClick = { architectPrompt = sample })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetroActionButton(
                        text = if (architectBusy) "Thinking locally..." else "Preview changes",
                        primary = true,
                        onClick = {
                            if (architectBusy) return@MetroActionButton
                            val reqSeq = ++architectSeq
                            val reqPosture = posture
                            val reqTiles = currentTiles
                            architectJob?.cancel()
                            architectBusy = true
                            architectPreview = null
                            architectFeedback = null
                            architectJob = scope.launch {
                                val res = AiLayoutArchitect.proposeChanges(
                                    runtime = graph.aiRuntime,
                                    posture = reqPosture,
                                    userRequest = architectPrompt,
                                    currentTiles = reqTiles,
                                    installedApps = apps,
                                    lockedKeys = hasLocked,
                                    lockedPackages = lockedPackages,
                                    hiddenApps = hiddenApps,
                                    themeAccentArgb = scheme.accent.toArgb(),
                                    allowLarge = prefs.allowLargeTiles,
                                    includeAiTiles = prefs.aiDailyBriefing || prefs.aiNextUpTile,
                                )
                                if (reqSeq != architectSeq || posture != reqPosture || currentTiles != reqTiles) return@launch
                                architectBusy = false
                                res.onSuccess { diff ->
                                    architectPreview = diff
                                }.onFailure { err ->
                                    architectFeedback = err.message ?: "Could not generate layout changes."
                                }
                            }
                        },
                    )
                    if (canUndoArchitect) {
                        MetroActionButton("Undo last", onClick = {
                            guardLayoutOverwrite("Undo AI layout changes") {
                                scope.launch {
                                    if (graph.layouts.undoArchitectLayout(expectedPosture = posture)) {
                                        graph.sounds.play(UiSound.BACK)
                                        architectFeedback = "Restored your previous layout."
                                        architectPreview = null
                                    }
                                }
                            }
                        })
                    }
                }
                architectPreview?.takeIf { it.posture == posture }?.let { diff ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(scheme.surface)
                            .border(1.5.dp, scheme.accent)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BasicText("PREVIEW · ${diff.summary.uppercase()}", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                        for (line in diff.diffLines) {
                            BasicText("• $line", style = PhoneType.Body.copy(color = scheme.textPrimary))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetroActionButton(
                                text = "Apply changes ✓",
                                primary = true,
                                onClick = {
                                    val apply = {
                                        scope.launch {
                                            graph.layouts.applyArchitectLayout(posture, diff.resultingTiles) { wid -> graph.widgets.deleteId(wid) }
                                            graph.sounds.play(UiSound.SELECT)
                                            architectFeedback = "Applied: ${diff.summary}"
                                            architectPreview = null
                                        }
                                        Unit
                                    }
                                    if (diff.touchesLockedTiles || graph.hasAnyLockedTile.value) {
                                        graph.biometrics.authenticate(context, "Apply AI layout changes", onSuccess = { apply() })
                                    } else {
                                        apply()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            MetroActionButton(
                                text = "Discard",
                                onClick = { architectPreview = null },
                            )
                        }
                    }
                }
                if (architectFeedback != null) {
                    BasicText(architectFeedback!!, style = PhoneType.Caption.copy(color = scheme.accent))
                }
            }
        }
    }

    SettingsExpandableCard(
        title = "More layout options",
        subtitle = "Search bar placement, pinning behavior & reset home screen",
        expanded = showMoreLayout,
        onToggle = {
            graph.sounds.play(UiSound.PANE)
            showMoreLayout = !showMoreLayout
            if (!showMoreLayout) confirmReset = false
        },
    ) {
        MetroSettingsCard {
            SettingsToggleRow("Search bar at bottom of Apps list", prefs.bottomSearchBar) {
                scope.launch { graph.settings.update { it.copy(bottomSearchBar = !it.bottomSearchBar) } }
            }
            MetroHairlineDivider()
            SettingsToggleRow("Stay in Apps list after pinning an app", prefs.stayInAllAppsOnPin) {
                scope.launch { graph.settings.update { it.copy(stayInAllAppsOnPin = !it.stayInAllAppsOnPin) } }
            }
            MetroHairlineDivider()
            SettingsToggleRow("Open keyboard automatically on Apps swipe", prefs.autoFocusAllAppsSearch) {
                scope.launch { graph.settings.update { it.copy(autoFocusAllAppsSearch = !it.autoFocusAllAppsSearch) } }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("RESET THIS HOME SCREEN")
            val screenLabel = if (posture == ScreenPosture.UNFOLDED_INNER) "unfolded inner screen" else "home screen"
            if (!confirmReset) {
                MetroActionButton("Reset $screenLabel to defaults", onClick = { confirmReset = true })
            } else {
                BasicText(
                    text = "This will replace your current tiles on the $screenLabel with the default starter layout.",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetroActionButton("Cancel", onClick = { confirmReset = false }, modifier = Modifier.weight(1f))
                    MetroActionButton("Yes, reset now", primary = true, onClick = {
                        confirmReset = false
                        guardLayoutOverwrite("Reset Start screen with locked tiles") {
                            scope.launch {
                                graph.layouts.resetToDefaultStartLayout(posture, apps) { wid -> graph.widgets.deleteId(wid) }
                            }
                        }
                    }, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemSettingsBody(
    prefs: PhonePrefs,
    posture: ScreenPosture,
    activity: Activity?,
    onOpenHiddenApps: () -> Unit,
    onOpenLockedVault: () -> Unit,
    onOpenBackupSync: () -> Unit,
    onRequestPermission: (String) -> Unit,
    onRequestPhotoPermissions: () -> Unit,
    onLaunchSetupGuide: () -> Unit,
    onImportLocalAiModel: (() -> Unit)? = null,
    onOpenExperienceMode: (() -> Unit)? = null,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val profileState by graph.catalog.profileState.collectAsState()
    val hiddenApps by graph.layouts.hiddenApps.collectAsState()
    val coverTiles by graph.layouts.coverTiles.collectAsState()
    val innerTiles by graph.layouts.innerTiles.collectAsState()
    val aiState by graph.aiRuntime.state.collectAsState()
    val cities = remember(prefs.savedCitiesRaw, prefs.weatherCity) { prefs.savedCities() }
    val lockedCount = remember(coverTiles, innerTiles) {
        coverTiles.count { it.biometricLocked } + innerTiles.count { it.biometricLocked }
    }
    var resumeTick by remember { mutableIntStateOf(0) }
    var showSmartDetails by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumeTick++
        graph.refreshLiveSources()
    }

    // 1. Default Home App
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("DEFAULT HOME SCREEN")
        val isHome = remember(resumeTick) { graph.actions.isDefaultHome() }
        MetroSettingsCard(
            modifier = Modifier.border(1.5.dp, if (isHome) scheme.divider else scheme.accent),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { if (activity != null) graph.actions.requestDefaultHome(activity) else graph.actions.openHomeSettings() }
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BasicText(
                    text = if (isHome) "✓ Metro is your default home screen" else "Make Metro your default home screen →",
                    style = PhoneType.BodyBold.copy(color = if (isHome) scheme.accent else scheme.textPrimary),
                )
                BasicText(
                    text = if (isHome) "Pressing Home always returns here. Tap to change anytime." else "Tap here and select Metro so the Home button brings you right back.",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
            }
        }
    }

    // 2. Weather & Live Tiles
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("WEATHER & LIVE TILES")
        MetroSettingsCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (city in cities) {
                        MetroOutlineChip(city.name, selected = city.name == prefs.weatherCity, onClick = {
                            graph.sounds.play(UiSound.SELECT)
                            scope.launch {
                                graph.settings.update { it.copy(weatherCity = city.name, weatherLat = city.lat, weatherLon = city.lon) }
                                graph.weather.loadCachedOrFetch(city.name, city.lat, city.lon, prefs.useCelsius, force = true)
                            }
                        })
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetroActionButton(
                        text = if (prefs.useCelsius) "Celsius (°C)" else "Fahrenheit (°F)",
                        onClick = {
                            scope.launch {
                                val nextC = !prefs.useCelsius
                                graph.settings.update { it.copy(useCelsius = nextC) }
                                graph.refreshLiveSources(forceWeather = true)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    MetroActionButton(
                        text = "Refresh now",
                        primary = true,
                        onClick = {
                            graph.sounds.play(UiSound.SELECT)
                            graph.refreshLiveSources(forceWeather = true, forceContacts = true)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            MetroHairlineDivider()
            SettingsToggleRow(
                label = "Show live notifications & flips on tiles",
                checked = prefs.liveTileNotifications,
            ) {
                scope.launch { graph.settings.update { it.copy(liveTileNotifications = !it.liveTileNotifications) } }
            }
        }

        BasicText(
            text = "Optional permissions for live tiles (everything stays private on your phone):",
            style = PhoneType.Caption.copy(color = scheme.textSecondary),
        )
        MetroSettingsCard {
            PermissionStatusRow("Notifications", "Unread counts & tile previews", graph.hasNotificationAccess) {
                graph.openNotificationAccessSettings()
            }
            MetroHairlineDivider()
            PermissionStatusRow("Calendar", "Upcoming events on Calendar tile", graph.calendar.hasPermission) {
                onRequestPermission(android.Manifest.permission.READ_CALENDAR)
            }
            MetroHairlineDivider()
            PermissionStatusRow("Contacts", "Photos on your People tile", graph.people.hasPermission) {
                onRequestPermission(android.Manifest.permission.READ_CONTACTS)
            }
            MetroHairlineDivider()
            PermissionStatusRow("Photos", "Slideshow on your Photos tile", context.hasVisualMediaAccess(includeVideo = false)) {
                onRequestPhotoPermissions()
            }
            MetroHairlineDivider()
            PermissionStatusRow("Screen Time", "Daily app usage tile", graph.screenTime.hasAccess) {
                graph.screenTime.openUsageAccessSettings()
            }
        }
    }

    // 3. Privacy & Focus
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("PRIVACY & FOCUS")
        MetroSettingsCard {
            SettingsDrillDownRow(
                title = "Hidden apps",
                subtitle = if (hiddenApps.isEmpty()) "No apps hidden" else "${hiddenApps.size} hidden app${if (hiddenApps.size == 1) "" else "s"} — tap to manage",
                onClick = onOpenHiddenApps,
            )
            MetroHairlineDivider()
            SettingsDrillDownRow(
                title = "Locked private tiles",
                subtitle = if (lockedCount == 0) "Protect any tile with fingerprint or PIN" else "$lockedCount locked tile${if (lockedCount == 1) "" else "s"}",
                onClick = onOpenLockedVault,
            )
            MetroHairlineDivider()
            SettingsToggleRow(
                label = "Hide message previews on tiles",
                subtitle = "Show unread count without displaying message text",
                checked = prefs.hideNotificationBody,
            ) {
                scope.launch { graph.settings.update { it.copy(hideNotificationBody = !it.hideNotificationBody) } }
            }
            if (profileState.workProfilePresent) {
                MetroHairlineDivider()
                SettingsToggleRow("Pause Work Profile apps", profileState.workQuietMode) {
                    graph.catalog.setSecondaryProfileQuiet(targetPrivateSpace = false, enableQuiet = !profileState.workQuietMode)
                }
            }
            if (profileState.privateSpacePresent) {
                MetroHairlineDivider()
                SettingsToggleRow("Lock Private Space", profileState.privateSpaceLocked) {
                    graph.catalog.setSecondaryProfileQuiet(targetPrivateSpace = true, enableQuiet = !profileState.privateSpaceLocked)
                }
            }
        }

        MetroSegmentedControl(
            options = FocusProfile.entries.map { it to it.label },
            selected = prefs.focusProfile,
            onSelect = { fp ->
                graph.sounds.play(UiSound.SELECT)
                scope.launch { graph.settings.update { it.copy(focusProfile = fp) } }
            },
        )
        MetroSettingsCard {
            SettingsToggleRow(
                label = "Auto-schedule Work & Quiet hours",
                subtitle = "Work 9am–5pm · Quiet (pure black, no flips) 10pm–7am",
                checked = prefs.focusScheduleEnabled,
            ) {
                scope.launch { graph.settings.update { it.copy(focusScheduleEnabled = !it.focusScheduleEnabled) } }
            }
        }
    }

    // 4. AI + Updated Features
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("AI + UPDATED FEATURES")
        MetroSettingsCard {
            SettingsToggleRow(
                label = "AI + Updated features",
                subtitle = if (prefs.aiFeaturesEnabled) {
                    "Runs locally on your phone"
                } else {
                    "Off — classic tile Start screen"
                },
                checked = prefs.aiFeaturesEnabled,
            ) {
                graph.sounds.play(UiSound.SELECT)
                scope.launch {
                    if (prefs.aiFeaturesEnabled) {
                        graph.aiRuntime.declineTier2AndDisableAi()
                    } else {
                        graph.settings.update { it.copy(aiFeaturesEnabled = true) }
                    }
                }
            }
        }

        OnDeviceAiTierPanel(
            prefs = prefs,
            aiState = aiState,
            onImportLocalModel = onImportLocalAiModel,
        )

        if (prefs.aiFeaturesEnabled && aiState.isInferenceReady) {
            SettingsExpandableCard(
                title = "AI features",
                subtitle = "Briefing, Next Up, Layout helper & Assistant",
                expanded = showSmartDetails,
                onToggle = {
                    graph.sounds.play(UiSound.PANE)
                    showSmartDetails = !showSmartDetails
                },
            ) {
                MetroSettingsCard {
                    SettingsToggleRow("Daily Briefing", prefs.aiDailyBriefing) {
                        scope.launch { graph.settings.update { it.copy(aiDailyBriefing = !it.aiDailyBriefing) } }
                    }
                    MetroHairlineDivider()
                    SettingsToggleRow("Next Up suggestions", prefs.aiNextUpTile) {
                        scope.launch { graph.settings.update { it.copy(aiNextUpTile = !it.aiNextUpTile) } }
                    }
                    MetroHairlineDivider()
                    SettingsToggleRow("Voice Assistant shortcut", prefs.aiAssistantHandoff) {
                        scope.launch { graph.settings.update { it.copy(aiAssistantHandoff = !it.aiAssistantHandoff) } }
                    }
                    MetroHairlineDivider()
                    SettingsToggleRow("AI Layout Helper", prefs.aiStartArchitect) {
                        scope.launch { graph.settings.update { it.copy(aiStartArchitect = !it.aiStartArchitect) } }
                    }
                }
            }
        }
    }

    // 5. Backup, Transfer & Setup
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("BACKUP, TRANSFER & SETUP")
        MetroSettingsCard {
            SettingsDrillDownRow(
                title = "Backup & transfer to a new phone",
                subtitle = "Save layout presets, copy over Wi-Fi QR, or save a backup file",
                onClick = onOpenBackupSync,
            )
            MetroHairlineDivider()
            SettingsDrillDownRow(
                title = "Run Setup Guide again",
                subtitle = "Walk through colors, permissions, and basic gestures",
                onClick = onLaunchSetupGuide,
            )
            if (onOpenExperienceMode != null) {
                MetroHairlineDivider()
                SettingsDrillDownRow(
                    title = "Phone / Handheld mode",
                    subtitle = "Choose Phone Start, Handheld Dashboard, or auto-switch",
                    onClick = onOpenExperienceMode,
                )
            }
        }
    }
}

@Composable
private fun SyncClonePivotBody(
    prefs: PhonePrefs,
    onExportJsonBackup: () -> Unit,
    onImportJsonBackup: () -> Unit,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val cloneSession by graph.lanClone.session.collectAsState()
    val snapshots by graph.layouts.snapshots.collectAsState()
    var snapshotName by remember { mutableStateOf("") }
    var snapshotStatus by remember { mutableStateOf<String?>(null) }
    var importUrl by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("SAVED HOME SCREEN PRESETS")
        BasicText(
            text = "Save your current layout (for example, Everyday or Work) so you can switch back to it anytime.",
            style = PhoneType.Caption.copy(color = scheme.textSecondary),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .weight(1f)
                    .background(scheme.surface)
                    .border(1.dp, scheme.divider)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                if (snapshotName.isEmpty()) {
                    BasicText("Name this preset (e.g. Everyday)", style = PhoneType.Caption.copy(color = scheme.textMuted))
                }
                BasicTextField(
                    value = snapshotName,
                    onValueChange = { snapshotName = it.take(40) },
                    singleLine = true,
                    textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                    cursorBrush = SolidColor(scheme.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            MetroActionButton("Save", primary = true, onClick = {
                scope.launch {
                    val saved = graph.layouts.saveSnapshot(snapshotName, graph.settings.exportPrefsJson())
                    graph.sounds.play(UiSound.SELECT)
                    snapshotName = ""
                    snapshotStatus = "Saved '${saved.name}'."
                }
            })
        }
        if (snapshotStatus != null) {
            BasicText(snapshotStatus!!, style = PhoneType.Caption.copy(color = scheme.accent))
        }
        if (snapshots.isNotEmpty()) {
            MetroSettingsCard {
                snapshots.forEachIndexed { idx, snap ->
                    if (idx > 0) MetroHairlineDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            BasicText(snap.name, style = PhoneType.BodyBold.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText("${snap.coverCount} tiles saved", style = PhoneType.Caption.copy(color = scheme.textMuted))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetroActionButton("Use", primary = true, onClick = {
                                val doRestore = {
                                    scope.launch {
                                        val ok = graph.layouts.restoreSnapshot(
                                            snapshotId = snap.id,
                                            onWidgetRemoved = { wid -> graph.widgets.deleteId(wid) },
                                            onRestorePrefs = { pj -> graph.settings.applyPrefsJson(pj) },
                                        )
                                        if (ok) {
                                            graph.sounds.play(UiSound.SELECT)
                                            snapshotStatus = "Loaded '${snap.name}'."
                                        }
                                    }
                                }
                                if (graph.hasAnyLockedTile.value) {
                                    graph.biometrics.authenticate(context, "Restore layout preset", onSuccess = { doRestore() })
                                } else {
                                    doRestore()
                                }
                            })
                            MetroActionButton("Remove", onClick = {
                                scope.launch { graph.layouts.deleteSnapshot(snap.id) }
                            })
                        }
                    }
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("COPY TO A NEW PHONE OVER WI-FI")
        BasicText(
            text = "Move your tiles, colors, and wallpaper to another phone on the same Wi-Fi network.",
            style = PhoneType.Caption.copy(color = scheme.textSecondary),
        )

        if (cloneSession == null) {
            MetroActionButton("Show QR code to share from this phone", primary = true, modifier = Modifier.fillMaxWidth(), onClick = {
                graph.sounds.play(UiSound.SELECT)
                if (!graph.lanClone.start()) {
                    statusText = "Connect to Wi-Fi first to share your layout."
                }
            })
        } else {
            val sess = cloneSession!!
            MetroSettingsCard {
                Column(
                    Modifier.fillMaxWidth().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (sess.qrMatrix != null) {
                        QrMatrixView(sess.qrMatrix, modifier = Modifier.size(188.dp))
                    }
                    BasicText(sess.shareUrl, style = PhoneType.Caption.copy(color = scheme.accent))
                    BasicText("Scan with your other phone · stops automatically in 5 min", style = PhoneType.Caption.copy(color = scheme.textMuted))
                    MetroActionButton("Stop sharing", onClick = { graph.lanClone.stop() })
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("RECEIVE FROM ANOTHER PHONE")
        MetroSettingsCard {
            SettingsToggleRow(
                label = "Show install shortcuts for missing apps",
                subtitle = "Keep a tap-to-install tile for apps not yet on this phone",
                checked = prefs.keepClonePlaceholders,
            ) {
                scope.launch { graph.settings.update { it.copy(keepClonePlaceholders = !it.keepClonePlaceholders) } }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .background(scheme.surface)
                .border(1.dp, scheme.divider)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            if (importUrl.isEmpty()) {
                BasicText("Paste the link shown on your old phone...", style = PhoneType.Caption.copy(color = scheme.textMuted))
            }
            BasicTextField(
                value = importUrl,
                onValueChange = { importUrl = it },
                singleLine = true,
                textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                cursorBrush = SolidColor(scheme.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        MetroActionButton("Copy from old phone", primary = true, modifier = Modifier.fillMaxWidth(), onClick = {
            val doCopy = {
                scope.launch {
                    statusText = "Copying layout..."
                    statusText = graph.importFromLanPeer(importUrl)
                }
                Unit
            }
            if (graph.hasAnyLockedTile.value) {
                graph.biometrics.authenticate(context, "Overwrite locked layout from old phone", onSuccess = { doCopy() })
            } else {
                doCopy()
            }
        })
        if (statusText != null) {
            BasicText(statusText!!, style = PhoneType.Caption.copy(color = scheme.accent))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("BACKUP FILE")
        BasicText(
            text = "Save a backup file to your phone or cloud drive, or restore one you saved earlier.",
            style = PhoneType.Caption.copy(color = scheme.textSecondary),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetroActionButton("Save backup file", primary = false, onClick = onExportJsonBackup, modifier = Modifier.weight(1f))
            MetroActionButton("Restore backup file", primary = false, onClick = onImportJsonBackup, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun QrMatrixView(matrix: QrMatrix, modifier: Modifier = Modifier) {
    Canvas(modifier.background(Color.White).padding(10.dp)) {
        val cell = size.width / matrix.size.toFloat()
        for (r in 0 until matrix.size) {
            for (c in 0 until matrix.size) {
                if (matrix.dark[r * matrix.size + c]) {
                    drawRect(Color.Black, topLeft = Offset(c * cell, r * cell), size = Size(cell + 0.5f, cell + 0.5f))
                }
            }
        }
    }
}

@Composable
internal fun OnDeviceAiTierPanel(
    prefs: PhonePrefs,
    aiState: AiAvailabilityState,
    onImportLocalModel: (() -> Unit)?,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()

    when (aiState) {
        AiAvailabilityState.Checking -> {
            BasicText(
                text = "Checking device AI support...",
                style = PhoneType.Caption.copy(color = scheme.textSecondary),
            )
        }

        is AiAvailabilityState.Tier1Ready -> {
            Column(
                Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BasicText("READY · ${aiState.modelName.uppercase()}", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                BasicText(
                    text = "Built-in on-device AI. Private and ready.",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
            }
        }

        AiAvailabilityState.Tier1Downloadable -> {
            Column(
                Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText("BUILT-IN AI AVAILABLE", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                BasicText(
                    text = "Download built-in on-device AI, or keep AI turned off.",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetroActionButton("Download AI", primary = true, onClick = {
                        graph.sounds.play(UiSound.SELECT)
                        graph.aiRuntime.startTier1Download()
                    }, modifier = Modifier.weight(1f))
                    MetroActionButton("Turn off", onClick = {
                        graph.sounds.play(UiSound.BACK)
                        scope.launch { graph.aiRuntime.declineTier2AndDisableAi() }
                    })
                }
            }
        }

        is AiAvailabilityState.Tier1Downloading -> {
            Column(
                Modifier.fillMaxWidth().background(scheme.surface).border(1.dp, scheme.accent).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText("DOWNLOADING AI MODEL", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                val pct = if (aiState.totalBytes > 0L) ((aiState.bytesDownloaded * 100L) / aiState.totalBytes).toInt().coerceIn(0, 100) else 0
                BasicText(
                    text = if (aiState.totalBytes > 0L) "${OnDeviceAiRuntime.formatMegabytes(aiState.bytesDownloaded)} / ${OnDeviceAiRuntime.formatMegabytes(aiState.totalBytes)} ($pct%)" else "Downloading...",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
                Box(Modifier.fillMaxWidth().height(4.dp).background(scheme.divider)) {
                    Box(Modifier.fillMaxWidth((pct / 100f).coerceIn(0.05f, 1f)).height(4.dp).background(scheme.accent))
                }
                if (aiState.canCancel) {
                    MetroActionButton("Cancel", onClick = { graph.aiRuntime.cancelActiveDownload() })
                }
            }
        }

        is AiAvailabilityState.Tier2Ready -> {
            Column(
                Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText("ACTIVE · ${aiState.modelName.uppercase()}", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                BasicText(
                    text = "Saved on device (${aiState.sizeMb} MB). Runs offline.",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (onImportLocalModel != null) {
                        MetroActionButton("Change model", onClick = onImportLocalModel, modifier = Modifier.weight(1f))
                    }
                    MetroActionButton("Remove model", onClick = {
                        graph.sounds.play(UiSound.BACK)
                        scope.launch { graph.aiRuntime.deleteTier2Model() }
                    })
                }
            }
        }

        AiAvailabilityState.Tier2OfferRequired, is AiAvailabilityState.Error -> {
            val errState = aiState as? AiAvailabilityState.Error
            val heading = if (errState?.canRetryTier1 == true) {
                "AI DOWNLOAD ISSUE"
            } else {
                "DOWNLOAD OFFLINE AI MODEL?"
            }
            Column(
                Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText(heading, style = PhoneType.SectionLabel.copy(color = scheme.accent))
                BasicText(
                    text = errState?.message ?: "Built-in AI isn't available on this device. Download an offline model or keep AI off.",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
                if (errState?.canRetryTier1 == true) {
                    MetroActionButton(
                        text = "Retry built-in AI",
                        primary = true,
                        onClick = {
                            graph.sounds.play(UiSound.SELECT)
                            graph.aiRuntime.startTier1Download()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (errState == null || errState.canOfferTier2) {
                    for (spec in Tier2ModelSpec.entries) {
                        val sizeText = if (spec.approxSizeMb >= 1024) {
                            String.format(java.util.Locale.US, "%.2f GB", spec.approxSizeMb / 1024.0)
                        } else {
                            "${spec.approxSizeMb} MB"
                        }
                        val shortName = spec.displayName.substringBefore(" (")
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MetroActionButton(
                                text = "Download $shortName · $sizeText",
                                primary = errState?.canRetryTier1 != true && spec == Tier2ModelSpec.QWEN3_0_6B,
                                onClick = {
                                    graph.sounds.play(UiSound.SELECT)
                                    graph.aiRuntime.downloadTier2Model(spec)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            BasicText(spec.subtitle, style = PhoneType.Caption.copy(color = scheme.textMuted))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (onImportLocalModel != null && (errState == null || errState.canOfferTier2)) {
                        MetroActionButton("Import model", onClick = onImportLocalModel, modifier = Modifier.weight(1f))
                    }
                    MetroActionButton("Keep AI off", onClick = {
                        graph.sounds.play(UiSound.BACK)
                        scope.launch { graph.aiRuntime.declineTier2AndDisableAi() }
                    }, modifier = Modifier.weight(1f))
                }
            }
        }

        is AiAvailabilityState.Tier2Downloading -> {
            val frac = if (aiState.totalBytes > 0L) (aiState.downloadedBytes.toFloat() / aiState.totalBytes.toFloat()).coerceIn(0.02f, 1f) else 0.1f
            val pct = (frac * 100f).roundToInt()
            Column(
                Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText("DOWNLOADING ${aiState.modelName.uppercase()}", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                BasicText(
                    text = "${OnDeviceAiRuntime.formatMegabytes(aiState.downloadedBytes)} / ${OnDeviceAiRuntime.formatMegabytes(aiState.totalBytes)} ($pct%)",
                    style = PhoneType.Caption.copy(color = scheme.textSecondary),
                )
                Box(Modifier.fillMaxWidth().height(4.dp).background(scheme.divider)) {
                    Box(Modifier.fillMaxWidth(frac).height(4.dp).background(scheme.accent))
                }
                MetroActionButton("Cancel", onClick = {
                    graph.sounds.play(UiSound.BACK)
                    graph.aiRuntime.cancelActiveDownload()
                })
            }
        }

        AiAvailabilityState.DisabledByUser -> {
            Column(
                Modifier.fillMaxWidth().background(scheme.surface).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText("AI OFF · CLASSIC MODE", style = PhoneType.SectionLabel.copy(color = scheme.textSecondary))
                BasicText(
                    text = "AI tiles and layout tools are turned off.",
                    style = PhoneType.Caption.copy(color = scheme.textMuted),
                )
                if (!prefs.aiFeaturesEnabled) {
                    MetroActionButton("Turn on AI", onClick = {
                        graph.sounds.play(UiSound.SELECT)
                        scope.launch {
                            graph.settings.update { it.copy(aiFeaturesEnabled = true) }
                        }
                    })
                }
            }
        }
    }
}

@Composable
internal fun SettingsSection(title: String) {
    val scheme = LocalPhoneColors.current
    BasicText(text = title, style = PhoneType.SectionLabel.copy(color = scheme.accent))
}

@Composable
internal fun SettingsToggleRow(
    label: String,
    checked: Boolean,
    subtitle: String? = null,
    onToggle: () -> Unit,
) {
    val scheme = LocalPhoneColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                text = label,
                style = PhoneType.Body.copy(color = scheme.textPrimary),
            )
            if (subtitle != null) {
                BasicText(
                    text = subtitle,
                    style = PhoneType.Caption.copy(color = scheme.textMuted),
                )
            }
        }
        MetroToggleSwitch(checked = checked)
    }
}

@Composable
private fun SettingsExpandableCard(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scheme = LocalPhoneColors.current
    Column(Modifier.fillMaxWidth()) {
        MetroHairlineDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(title, style = PhoneType.BodyBold.copy(color = if (expanded) scheme.accent else scheme.textPrimary))
                BasicText(subtitle, style = PhoneType.Caption.copy(color = scheme.textMuted))
            }
            BasicText(
                text = if (expanded) "▴" else "▾",
                style = PhoneType.BodyBold.copy(color = scheme.accent),
            )
        }
        if (expanded) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun PermissionStatusRow(
    label: String,
    granted: Boolean,
    onGrant: () -> Unit,
) {
    PermissionStatusRow(label = label, subtitle = "", granted = granted, onGrant = onGrant)
}

@Composable
internal fun PermissionStatusRow(
    label: String,
    subtitle: String,
    granted: Boolean,
    onGrant: () -> Unit,
) {
    val scheme = LocalPhoneColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !granted, onClick = onGrant)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(label, style = PhoneType.Body.copy(color = scheme.textPrimary))
            if (subtitle.isNotEmpty()) {
                BasicText(subtitle, style = PhoneType.Caption.copy(color = scheme.textMuted))
            }
        }
        BasicText(
            text = if (granted) "✓ Ready" else "Allow →",
            style = PhoneType.BodyBold.copy(color = if (granted) scheme.accent else scheme.textSecondary),
        )
    }
}

@Composable
internal fun SettingsDrillDownRow(title: String, subtitle: String, onClick: () -> Unit) {
    val scheme = LocalPhoneColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(title, style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
            BasicText(subtitle, style = PhoneType.Caption.copy(color = scheme.textMuted))
        }
        BasicText("→", style = PhoneType.BodyBold.copy(color = scheme.accent))
    }
}

@Composable
private fun HiddenAppsManagerSubPage() {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val allApps by graph.catalog.apps.collectAsState()
    val hiddenKeys by graph.layouts.hiddenApps.collectAsState()
    var query by remember { mutableStateOf("") }

    val hiddenEntries = remember(allApps, hiddenKeys, query) {
        val q = query.trim()
        allApps.filter { it.key in hiddenKeys && (q.isEmpty() || it.label.contains(q, ignoreCase = true)) }
    }
    val visibleEntries = remember(allApps, hiddenKeys, query) {
        val q = query.trim()
        if (q.isEmpty()) emptyList() else allApps.filter { it.key !in hiddenKeys && it.label.contains(q, ignoreCase = true) }.take(15)
    }

    Box(
        Modifier
            .fillMaxWidth()
            .background(scheme.surface)
            .border(1.dp, scheme.divider)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (query.isEmpty()) {
            BasicText("Search hidden apps or type to hide any app...", style = PhoneType.Caption.copy(color = scheme.textMuted))
        }
        BasicTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
            cursorBrush = SolidColor(scheme.accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("CURRENTLY HIDDEN (${hiddenKeys.size})")
        if (hiddenEntries.isEmpty()) {
            BasicText("No hidden apps match.", style = PhoneType.Body.copy(color = scheme.textSecondary))
        } else {
            MetroActionButton("Restore all ${hiddenKeys.size} hidden apps", onClick = {
                scope.launch {
                    for (k in hiddenKeys) graph.layouts.setAppHidden(k, false)
                }
            })
            MetroSettingsCard {
                hiddenEntries.forEachIndexed { idx, app ->
                    if (idx > 0) MetroHairlineDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(app.label, style = PhoneType.Body.copy(color = scheme.textPrimary), modifier = Modifier.weight(1f))
                        MetroActionButton("Restore", primary = true, onClick = {
                            scope.launch {
                                graph.layouts.setAppHidden(app.key, false)
                                graph.sounds.play(UiSound.SELECT)
                            }
                        })
                    }
                }
            }
        }
    }

    if (visibleEntries.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection("HIDE AN APP FROM ALL APPS")
            MetroSettingsCard {
                visibleEntries.forEachIndexed { idx, app ->
                    if (idx > 0) MetroHairlineDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(app.label, style = PhoneType.Body.copy(color = scheme.textPrimary), modifier = Modifier.weight(1f))
                        MetroActionButton("Hide", onClick = {
                            scope.launch {
                                graph.layouts.setAppHidden(app.key, true)
                                graph.sounds.play(UiSound.SELECT)
                            }
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun LockedVaultSubPage() {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val apps by graph.catalog.apps.collectAsState()
    val appsByKey = remember(apps) { apps.associateBy { it.key } }
    val coverTiles by graph.layouts.coverTiles.collectAsState()
    val innerTiles by graph.layouts.innerTiles.collectAsState()

    val lockedPairs = remember(coverTiles, innerTiles) {
        coverTiles.filter { it.biometricLocked }.map { ScreenPosture.COVER_OR_PHONE to it } +
            innerTiles.filter { it.biometricLocked }.map { ScreenPosture.UNFOLDED_INNER to it }
    }

    BasicText(
        text = "Locked tiles hide previews and require fingerprint or PIN to open or edit.",
        style = PhoneType.Caption.copy(color = scheme.textSecondary),
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSection("LOCKED TILES & FOLDERS (${lockedPairs.size})")
        if (lockedPairs.isEmpty()) {
            BasicText(
                text = "No locked tiles yet. Hold any tile on Start, tap •••, and turn on Lock tile with fingerprint / PIN.",
                style = PhoneType.Body.copy(color = scheme.textSecondary),
            )
        } else {
            MetroSettingsCard {
                lockedPairs.forEachIndexed { idx, (tilePosture, tile) ->
                    if (idx > 0) MetroHairlineDivider()
                    val label = tile.customLabel ?: when (val k = tile.kind) {
                        is TileKind.App -> appsByKey[k.appKey]?.label ?: k.appKey.value
                        is TileKind.LiveFolder -> "Folder: ${k.name} (${k.children.size} apps)"
                        is TileKind.AppPair -> k.label
                        else -> k::class.simpleName ?: "Tile"
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            BasicText(label, style = PhoneType.BodyBold.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText(
                                text = if (tilePosture == ScreenPosture.UNFOLDED_INNER) "Unfolded screen · locked" else "Main screen · locked",
                                style = PhoneType.Caption.copy(color = scheme.textMuted),
                            )
                        }
                        MetroActionButton("Unlock", onClick = {
                            graph.biometrics.authenticate(context, "Remove lock from $label", onSuccess = {
                                scope.launch { graph.layouts.toggleBiometricLock(tilePosture, tile.id) }
                            })
                        })
                    }
                }
            }
        }
    }
}

// --- 2. Deep 4-Tab Add Apps / Live Tiles / Shortcuts & Folders / Searchable Widgets Sheet -------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddTileAndWidgetSheet(
    prefs: PhonePrefs,
    posture: ScreenPosture,
    onClose: () -> Unit,
    onPinNativeTile: (TileKind, TileSpan) -> Unit,
    onPickWidgetCandidate: (InstalledWidgetCandidate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val topInset = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val bottomImeOrNav = WindowInsets.ime.union(WindowInsets.navigationBars)

    val allApps by graph.catalog.apps.collectAsState()
    val currentTiles by graph.layouts.tilesFor(posture).collectAsState()
    val lockedAppKeys by graph.lockedAppKeys.collectAsState()
    val contacts by graph.people.contacts.collectAsState()
    val aiState by graph.aiRuntime.state.collectAsState()
    val aiReady = prefs.aiFeaturesEnabled && aiState.isInferenceReady
    var tab by remember { mutableIntStateOf(0) } // 0 = Apps, 1 = Live Tiles, 2 = Shortcuts & Folders, 3 = Widgets
    val widgets by produceState(initialValue = emptyList<InstalledWidgetCandidate>(), key1 = tab == 3) {
        if (tab == 3 && value.isEmpty()) {
            value = withContext(Dispatchers.IO) { graph.widgets.listInstalledWidgets() }
        }
    }

    val pinnedAppKeys = remember(currentTiles) {
        currentTiles.mapNotNull { (it.kind as? TileKind.App)?.appKey }.toHashSet()
    }
    val pinnedKindClasses = remember(currentTiles) {
        currentTiles.map { it.kind::class }.toHashSet()
    }

    var appQuery by remember { mutableStateOf("") }
    var widgetQuery by remember { mutableStateOf("") }
    var selectedSpan by remember { mutableStateOf(TileSpan.MEDIUM) }
    var selectedAppKeys by remember { mutableStateOf(setOf<AppKey>()) }

    // Shortcut creator states
    var folderNameDraft by remember { mutableStateOf("") }
    var sectionTitleDraft by remember { mutableStateOf("") }
    var bookmarkTitleDraft by remember { mutableStateOf("") }
    var bookmarkUrlDraft by remember { mutableStateOf("") }
    var contactNameDraft by remember { mutableStateOf("") }
    var contactPhoneDraft by remember { mutableStateOf("") }
    var creatorFeedback by remember { mutableStateOf<String?>(null) }

    val addScroll = rememberScrollState()
    LaunchedEffect(tab) { addScroll.scrollTo(0) }

    val filteredApps = remember(allApps, appQuery) {
        val q = appQuery.trim()
        if (q.isEmpty()) allApps else allApps.filter { it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
    }
    val filteredWidgets = remember(widgets, widgetQuery) {
        val q = widgetQuery.trim()
        if (q.isEmpty()) widgets else widgets.filter {
            it.label.contains(q, ignoreCase = true) || it.provider.flattenToShortString().contains(q, ignoreCase = true)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(bottomImeOrNav)
            .padding(top = topInset + 2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText("Add to Start".eraCase(prefs.headerEra), style = PhoneType.PanoramaTitle.copy(color = scheme.textPrimary))
            Box(
                Modifier
                    .size(48.dp)
                    .clickable {
                        graph.sounds.play(UiSound.BACK)
                        onClose()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .border(1.5.dp, scheme.textSecondary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    MetroGlyphIcon(MetroGlyph.CLOSE, tint = scheme.textPrimary, modifier = Modifier.size(16.dp))
                }
            }
        }

        // 4 Clean Tabs with accent underline indicator
        val tabs = listOf("Apps", "Live tiles", "Shortcuts", "Widgets")
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            tabs.forEachIndexed { idx, title ->
                val isSelected = tab == idx
                Column(
                    Modifier
                        .clickable {
                            graph.sounds.play(UiSound.PANE)
                            tab = idx
                        }
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BasicText(
                        text = title.eraCase(prefs.headerEra),
                        style = PhoneType.Pivot10.copy(color = if (isSelected) scheme.textPrimary else scheme.textMuted),
                    )
                    Box(
                        Modifier
                            .width(26.dp)
                            .height(2.5.dp)
                            .background(if (isSelected) scheme.accent else Color.Transparent),
                    )
                }
            }
        }
        MetroHairlineDivider()

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(addScroll)
                .padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (tab) {
                0 -> {
                    // Instant search + segmented tile size selector + grouped app list
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(scheme.surface)
                            .border(1.dp, scheme.divider)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        if (appQuery.isEmpty()) {
                            BasicText("Search installed apps (${allApps.size})...", style = PhoneType.Body.copy(color = scheme.textMuted))
                        }
                        BasicTextField(
                            value = appQuery,
                            onValueChange = { appQuery = it },
                            singleLine = true,
                            textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                            cursorBrush = SolidColor(scheme.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettingsSection("PINNED TILE SIZE")
                        val spans = if (prefs.allowLargeTiles) TileSpan.entries else listOf(TileSpan.SMALL, TileSpan.MEDIUM, TileSpan.WIDE)
                        MetroSegmentedControl(
                            options = spans.map { it to it.code },
                            selected = selectedSpan,
                            onSelect = { selectedSpan = it },
                        )
                    }
                    BasicText(
                        text = "Tap apps to select multiple, then pin them all at once or group them into a folder.",
                        style = PhoneType.Caption.copy(color = scheme.textSecondary),
                    )
                    MetroSettingsCard {
                        filteredApps.forEachIndexed { idx, app ->
                            if (idx > 0) MetroHairlineDivider()
                            val isSel = app.key in selectedAppKeys
                            val alreadyOnStart = app.key in pinnedAppKeys
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(if (isSel) scheme.accent.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable {
                                        graph.sounds.play(UiSound.FOCUS)
                                        selectedAppKeys = if (isSel) selectedAppKeys - app.key else selectedAppKeys + app.key
                                    }
                                    .padding(horizontal = 16.dp, vertical = 13.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    BasicText(app.label, style = PhoneType.BodyBold.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (alreadyOnStart) {
                                        BasicText("Already on Start", style = PhoneType.Caption.copy(color = scheme.accent))
                                    }
                                }
                                BasicText(
                                    text = if (isSel) "✓ Selected" else "+ Select",
                                    style = PhoneType.BodyBold.copy(color = if (isSel) scheme.accent else scheme.textSecondary),
                                )
                            }
                        }
                    }
                }

                1 -> {
                    SettingsSection("LIVE TILES")
                    val builtIns = buildList {
                        add(Triple("People", TileKind.PeopleHub, TileSpan.MEDIUM))
                        add(Triple("Photos", TileKind.Photos, TileSpan.MEDIUM))
                        add(Triple("Music", TileKind.Music, TileSpan.WIDE))
                        add(Triple("Calendar", TileKind.Calendar, TileSpan.WIDE))
                        add(Triple("Weather", TileKind.Weather, TileSpan.MEDIUM))
                        add(Triple("Clock & Battery", TileKind.ClockBattery, TileSpan.MEDIUM))
                        add(Triple("Screen Time", TileKind.ScreenTime, TileSpan.WIDE))
                        add(Triple("Focus Mode", TileKind.FocusToggle, TileSpan.MEDIUM))
                        add(Triple("Live Activity", TileKind.LiveActivity, TileSpan.WIDE))
                        add(Triple("Handheld Mode", TileKind.SwitchToHandheld, TileSpan.MEDIUM))
                        if (aiReady && prefs.aiDailyBriefing) {
                            add(Triple("Daily Briefing", TileKind.DailyBriefing, TileSpan.WIDE))
                        }
                        if (aiReady && prefs.aiNextUpTile) {
                            add(Triple("Next Up", TileKind.ContextualNextUp, TileSpan.MEDIUM))
                        }
                    }
                    MetroSettingsCard {
                        builtIns.forEachIndexed { idx, (name, kind, span) ->
                            if (idx > 0) MetroHairlineDivider()
                            val pinned = kind::class in pinnedKindClasses
                            AddPickerRow(
                                title = name,
                                subtitle = if (pinned) "Already pinned · ${span.code}" else "${span.code} live tile",
                                actionLabel = if (pinned) "✓ Pinned" else "+ Pin",
                            ) {
                                if (!pinned) {
                                    graph.sounds.play(UiSound.SELECT)
                                    onPinNativeTile(kind, span)
                                    onClose()
                                }
                            }
                        }
                    }
                }

                2 -> {
                    if (creatorFeedback != null) {
                        BasicText(creatorFeedback!!, style = PhoneType.Caption.copy(color = scheme.accent))
                    }

                    SettingsSection("CREATE LIVE FOLDER")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .weight(1f)
                                .background(scheme.surface)
                                .border(1.dp, scheme.divider)
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            if (folderNameDraft.isEmpty()) {
                                BasicText("Folder name (e.g. Social, Work)", style = PhoneType.Caption.copy(color = scheme.textMuted))
                            }
                            BasicTextField(
                                value = folderNameDraft,
                                onValueChange = { folderNameDraft = it.take(36) },
                                singleLine = true,
                                textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                                cursorBrush = SolidColor(scheme.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        MetroActionButton("Create", primary = true, onClick = {
                            scope.launch {
                                graph.layouts.createFolderWithApps(posture, folderNameDraft.ifBlank { "folder" }, emptyList())
                                graph.sounds.play(UiSound.SELECT)
                                onClose()
                            }
                        })
                    }

                    SettingsSection("SECTION HEADER")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .weight(1f)
                                .background(scheme.surface)
                                .border(1.dp, scheme.divider)
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            if (sectionTitleDraft.isEmpty()) {
                                BasicText("Divider title (e.g. communication, media)", style = PhoneType.Caption.copy(color = scheme.textMuted))
                            }
                            BasicTextField(
                                value = sectionTitleDraft,
                                onValueChange = { sectionTitleDraft = it.take(36) },
                                singleLine = true,
                                textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                                cursorBrush = SolidColor(scheme.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        MetroActionButton("Pin", primary = true, onClick = {
                            val title = sectionTitleDraft.trim().ifEmpty { "section" }
                            graph.sounds.play(UiSound.SELECT)
                            onPinNativeTile(TileKind.SectionHeader(title), TileSpan.WIDE)
                            onClose()
                        })
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (preset in listOf("communication", "media", "work", "utilities", "games")) {
                            MetroOutlineChip(preset, selected = sectionTitleDraft == preset, onClick = { sectionTitleDraft = preset })
                        }
                    }

                    SettingsSection("PIN WEB BOOKMARK TILE")
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(scheme.surface)
                            .border(1.dp, scheme.divider)
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    ) {
                        if (bookmarkTitleDraft.isEmpty()) {
                            BasicText("Bookmark title (e.g. News, Docs)", style = PhoneType.Caption.copy(color = scheme.textMuted))
                        }
                        BasicTextField(
                            value = bookmarkTitleDraft,
                            onValueChange = { bookmarkTitleDraft = it.take(40) },
                            singleLine = true,
                            textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                            cursorBrush = SolidColor(scheme.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .weight(1f)
                                .background(scheme.surface)
                                .border(1.dp, scheme.divider)
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            if (bookmarkUrlDraft.isEmpty()) {
                                BasicText("https://example.com", style = PhoneType.Caption.copy(color = scheme.textMuted))
                            }
                            BasicTextField(
                                value = bookmarkUrlDraft,
                                onValueChange = { bookmarkUrlDraft = it.take(256) },
                                singleLine = true,
                                textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                                cursorBrush = SolidColor(scheme.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        MetroActionButton("Pin web", primary = true, onClick = {
                            val normalized = StartLayoutStore.normalizeBookmarkUrl(bookmarkUrlDraft, autoPrefixHttps = true)
                            if (normalized == null) {
                                creatorFeedback = "Enter a valid http/https website URL (e.g. https://wikipedia.org)."
                            } else {
                                val title = bookmarkTitleDraft.trim().ifEmpty { normalized.removePrefix("https://").removePrefix("http://").substringBefore('/') }
                                graph.sounds.play(UiSound.SELECT)
                                onPinNativeTile(TileKind.WebBookmark(title, normalized), TileSpan.MEDIUM)
                                onClose()
                            }
                        })
                    }

                    SettingsSection("PIN DIRECT CONTACT TILE")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier
                                .weight(1f)
                                .background(scheme.surface)
                                .border(1.dp, scheme.divider)
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            if (contactNameDraft.isEmpty()) {
                                BasicText("Contact name", style = PhoneType.Caption.copy(color = scheme.textMuted))
                            }
                            BasicTextField(
                                value = contactNameDraft,
                                onValueChange = { contactNameDraft = it.take(40) },
                                singleLine = true,
                                textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                                cursorBrush = SolidColor(scheme.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Box(
                            Modifier
                                .weight(1f)
                                .background(scheme.surface)
                                .border(1.dp, scheme.divider)
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            if (contactPhoneDraft.isEmpty()) {
                                BasicText("Phone number", style = PhoneType.Caption.copy(color = scheme.textMuted))
                            }
                            BasicTextField(
                                value = contactPhoneDraft,
                                onValueChange = { contactPhoneDraft = it.take(24) },
                                singleLine = true,
                                textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                                cursorBrush = SolidColor(scheme.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    MetroActionButton("Pin direct dial tile", primary = contactPhoneDraft.isNotBlank(), onClick = {
                        val digits = contactPhoneDraft.filter { it.isDigit() || it in setOf('+', '-', ' ', '(', ')') }.trim()
                        if (digits.isEmpty()) {
                            creatorFeedback = "Enter a phone number to pin a direct dial tile."
                        } else {
                            graph.sounds.play(UiSound.SELECT)
                            onPinNativeTile(TileKind.DirectContact(contactNameDraft.trim().ifEmpty { digits }, digits), TileSpan.MEDIUM)
                            onClose()
                        }
                    })
                    if (contacts.isNotEmpty()) {
                        BasicText("Or pick from People Hub:", style = PhoneType.Caption.copy(color = scheme.textMuted))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (c in contacts.take(8)) {
                                MetroOutlineChip(c.displayName, selected = false, onClick = {
                                    contactNameDraft = c.displayName
                                    if (c.phoneNumber.isNotEmpty()) contactPhoneDraft = c.phoneNumber
                                })
                            }
                        }
                    }

                    SettingsSection("QUICK ACTION TILES")
                    val visibleQuickActions = QuickActionType.entries.filterNot {
                        it == QuickActionType.AI_ASSISTANT && (!aiReady || !prefs.aiAssistantHandoff)
                    }
                    MetroSettingsCard {
                        visibleQuickActions.forEachIndexed { idx, qa ->
                            if (idx > 0) MetroHairlineDivider()
                            AddPickerRow(qa.label, "1x1 quick tile") {
                                graph.sounds.play(UiSound.SELECT)
                                onPinNativeTile(TileKind.QuickAction(qa), TileSpan.SMALL)
                                onClose()
                            }
                        }
                    }
                }

                else -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(scheme.surface)
                            .border(1.dp, scheme.divider)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        if (widgetQuery.isEmpty()) {
                            BasicText("Search Android widgets (${widgets.size})...", style = PhoneType.Body.copy(color = scheme.textMuted))
                        }
                        BasicTextField(
                            value = widgetQuery,
                            onValueChange = { widgetQuery = it },
                            singleLine = true,
                            textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                            cursorBrush = SolidColor(scheme.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SettingsSection("ANDROID WIDGETS (${filteredWidgets.size})")
                    if (filteredWidgets.isEmpty()) {
                        BasicText("No matching widgets found.", style = PhoneType.Body.copy(color = scheme.textSecondary))
                    } else {
                        MetroSettingsCard {
                            filteredWidgets.forEachIndexed { idx, cand ->
                                if (idx > 0) MetroHairlineDivider()
                                AddPickerRow(cand.label, "${cand.minWidthDp}×${cand.minHeightDp}dp") {
                                    graph.sounds.play(UiSound.SELECT)
                                    onPickWidgetCandidate(cand)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Sticky Batch Action Footer on Apps Tab!
        if (tab == 0 && selectedAppKeys.isNotEmpty()) {
            MetroHairlineDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(scheme.surface)
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetroActionButton(
                    text = "Pin ${selectedAppKeys.size} (${selectedSpan.code})",
                    primary = true,
                    onClick = {
                        val keys = selectedAppKeys.toList()
                        val hasLocked = keys.any { it in lockedAppKeys }
                        val doPin = {
                            scope.launch {
                                graph.layouts.pinMultipleApps(posture, keys, selectedSpan)
                                graph.sounds.play(UiSound.SELECT)
                                onClose()
                            }
                        }
                        if (hasLocked) graph.biometrics.authenticate(context, "Pin locked apps", onSuccess = { doPin() }) else doPin()
                    },
                )
                MetroActionButton(
                    text = "Make folder",
                    onClick = {
                        val keys = selectedAppKeys.toList()
                        val hasLocked = keys.any { it in lockedAppKeys }
                        val doCreate = {
                            scope.launch {
                                val fid = graph.layouts.createFolderWithApps(posture, "folder", keys)
                                if (hasLocked) graph.layouts.toggleBiometricLock(posture, fid)
                                graph.sounds.play(UiSound.SELECT)
                                onClose()
                            }
                        }
                        if (hasLocked) graph.biometrics.authenticate(context, "Create folder with locked apps", onSuccess = { doCreate() }) else doCreate()
                    },
                )
                MetroActionButton("Clear", onClick = { selectedAppKeys = emptySet() })
            }
        }
    }
}

@Composable
private fun AddPickerRow(title: String, subtitle: String, actionLabel: String = "+ Pin", onClick: () -> Unit) {
    val scheme = LocalPhoneColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(title, style = PhoneType.BodyBold.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(subtitle, style = PhoneType.Caption.copy(color = scheme.textMuted), maxLines = 1)
        }
        BasicText(actionLabel, style = PhoneType.BodyBold.copy(color = scheme.accent))
    }
}
