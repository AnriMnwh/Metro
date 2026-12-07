package app.metro.phone.ui.screens

import android.Manifest
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.metro.phone.ui.components.MetroHairlineDivider
import app.metro.phone.ui.components.MetroSegmentedControl
import app.metro.phone.ui.components.MetroSettingsCard
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.metro.core.model.UiSound
import app.metro.core.system.CoreMediaStore
import app.metro.core.system.CoreMediaStore.hasVisualMediaAccess
import app.metro.core.system.FoldablePostureClassifier
import app.metro.core.ui.MetroEasings
import app.metro.core.ui.MetroPalette
import app.metro.core.ui.contentOnSurface
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.data.AiAvailabilityState
import app.metro.phone.data.OnDeviceAiRuntime
import app.metro.phone.data.Tier2ModelSpec
import app.metro.phone.model.PhonePrefs
import app.metro.phone.ui.theme.HeaderEra
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.PhoneType
import app.metro.phone.ui.theme.UnfoldedLayoutMode
import app.metro.phone.ui.theme.WallpaperStyle
import app.metro.phone.ui.theme.eraCase
import kotlinx.coroutines.launch

/**
 * First-run Setup Guide (`welcome` → `look & colors` → `grid & fold` →
 * `ai + updated features` → `permissions` → `all set`).
 */
@Composable
fun SetupWizardScreen(
    prefs: PhonePrefs,
    onPickWallpaper: () -> Unit,
    onRequestPermission: (String) -> Unit,
    onRequestPhotoPermissions: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()

    val statusTop = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var step by remember { mutableIntStateOf(0) }
    val totalSteps = 6

    // Pressing Back on Steps 1..5 cleanly steps backward instead of dismissing the entire Setup Guide!
    BackHandler(enabled = step > 0) {
        graph.sounds.play(UiSound.BACK)
        step--
    }

    // Re-read permission & default home badges whenever user returns from a system prompt
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumeTick++
        graph.refreshLiveSources()
    }

    val stepTitle = when (step) {
        0 -> "welcome"
        1 -> "look & colors"
        2 -> "grid & fold"
        3 -> "ai + updated features"
        4 -> "permissions"
        else -> "all set"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(top = statusTop + 2.dp),
    ) {
        // Sharp top step progress bar + skip button
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = "METRO START SETUP · ${step + 1} / $totalSteps",
                style = PhoneType.SectionLabel.copy(color = scheme.accent),
            )
            if (step < totalSteps - 1) {
                BasicText(
                    text = "skip setup",
                    style = PhoneType.Caption.copy(color = scheme.textMuted),
                    modifier = Modifier.clickable {
                        graph.sounds.play(UiSound.SELECT)
                        onFinish()
                    }.padding(4.dp),
                )
            }
        }

        // Flat segmented progress indicator
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (i in 0 until totalSteps) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(3.dp)
                        .background(if (i <= step) scheme.accent else scheme.surfaceSubtle),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        BasicText(
            text = stepTitle.eraCase(prefs.headerEra),
            style = PhoneType.PanoramaTitle.copy(color = scheme.textPrimary),
            modifier = Modifier.padding(horizontal = 18.dp),
        )

        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val forward = targetState > initialState
                val enter = slideInHorizontally(tween(240, easing = MetroEasings.TurnstileIn)) { if (forward) it / 3 else -it / 3 } + fadeIn(tween(200))
                val exit = slideOutHorizontally(tween(180, easing = MetroEasings.TurnstileOut)) { if (forward) -it / 4 else it / 4 } + fadeOut(tween(160))
                enter togetherWith exit
            },
            label = "setupStep",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { activeStep ->
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (activeStep) {
                    0 -> WizardWelcomeStep(prefs)
                    1 -> WizardLookAndColorsStep(prefs, onPickWallpaper)
                    2 -> WizardGridAndFoldStep(prefs)
                    3 -> WizardAiChoiceStep(prefs)
                    4 -> WizardPermissionsStep(
                        prefs = prefs,
                        activity = context as? Activity,
                        resumeTick = resumeTick,
                        onRequestPermission = onRequestPermission,
                        onRequestPhotoPermissions = onRequestPhotoPermissions,
                    )
                    else -> WizardAllSetStep(prefs)
                }
            }
        }

        // Classic WP Flat Bottom Command Bar
        Row(
            Modifier
                .fillMaxWidth()
                .background(scheme.surface)
                .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = navBottom + 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (step > 0) {
                MetroOutlineChip("← back", selected = false, onClick = {
                    graph.sounds.play(UiSound.BACK)
                    step--
                })
            } else {
                Spacer(Modifier.width(1.dp))
            }

            if (step < totalSteps - 1) {
                MetroOutlineChip("next →", selected = true, onClick = {
                    graph.sounds.play(UiSound.SELECT)
                    step++
                })
            } else {
                MetroOutlineChip("open metro start →", selected = true, onClick = {
                    graph.sounds.play(UiSound.LAUNCH)
                    onFinish()
                })
            }
        }
    }
}

@Composable
private fun WizardWelcomeStep(prefs: PhonePrefs) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    var showCloneInput by remember { mutableStateOf(false) }
    var cloneLink by remember { mutableStateOf("") }
    var cloneResult by remember { mutableStateOf<String?>(null) }

    BasicText(
        text = "A clean, fast live-tile home screen built for phones and foldables.",
        style = PhoneType.Body.copy(color = scheme.textSecondary),
    )

    SettingsSection("GESTURES")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GuideCard("Swipe left", "Open All Apps and search.")
        GuideCard("Hold any tile", "Drag to move, resize, or customize.")
        GuideCard("Tap ⌃ on a tile", "Open quick shortcuts, alerts, and reply.")
        val isFoldable = androidx.compose.ui.platform.LocalContext.current.packageManager
            .hasSystemFeature(android.content.pm.PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        if (isFoldable) {
            GuideCard("Unfold anytime", "Separate folded and unfolded layouts.")
        }
    }

    SettingsSection("MIGRATING FROM ANOTHER PHONE?")
    if (!showCloneInput) {
        MetroOutlineChip("Copy setup from another phone (Wi-Fi QR)", selected = false, onClick = { showCloneInput = true })
    } else {
        Box(
            Modifier
                .fillMaxWidth()
                .border(1.5.dp, scheme.searchBorder)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (cloneLink.isEmpty()) {
                BasicText("Paste http://192.168.x.x:port/token or metrostart://clone...", style = PhoneType.Caption.copy(color = scheme.textMuted))
            }
            BasicTextField(
                value = cloneLink,
                onValueChange = { cloneLink = it },
                singleLine = true,
                textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                cursorBrush = SolidColor(scheme.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        MetroOutlineChip("fetch & import over Wi-Fi", selected = true, onClick = {
            scope.launch {
                cloneResult = "Connecting to local peer..."
                cloneResult = graph.importFromLanPeer(cloneLink)
            }
        })
        if (cloneResult != null) {
            BasicText(cloneResult!!, style = PhoneType.Caption.copy(color = scheme.accent))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WizardLookAndColorsStep(prefs: PhonePrefs, onPickWallpaper: () -> Unit) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()

    // Live Mini Start Tile Preview so the user immediately sees their color + theme + wallpaper choice!
    val previewCanvas = if (prefs.lightTheme) Color(0xFFFFFFFF) else Color(0xFF000000)
    Column(
        Modifier
            .fillMaxWidth()
            .background(previewCanvas)
            .border(1.5.dp, scheme.divider)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val fillAlpha = when (prefs.wallpaperStyle) {
            WallpaperStyle.W10M_FULL_TRANSLUCENT, WallpaperStyle.SYSTEM_LIVE_WALLPAPER -> 0.72f
            WallpaperStyle.FLUENT_ACRYLIC_CUTOUT -> 0.84f
            else -> 1f
        }
        val fg = contentOnSurface(scheme.accent, fillAlpha, backdrop = previewCanvas)
        val tileBg = scheme.accent.copy(alpha = fillAlpha)
        Row(Modifier.fillMaxWidth().height(54.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.weight(2f).fillMaxHeight().background(tileBg).padding(8.dp)) {
                BasicText("Calendar".eraCase(prefs.headerEra), style = PhoneType.TileLabel.copy(color = fg), modifier = Modifier.align(Alignment.BottomStart))
                BasicText("12", style = PhoneType.FolderTitle.copy(color = fg), modifier = Modifier.align(Alignment.TopEnd))
            }
            Box(Modifier.weight(1f).fillMaxHeight().background(tileBg).padding(8.dp)) {
                BasicText("72°", style = PhoneType.BodyBold.copy(color = fg), modifier = Modifier.align(Alignment.Center))
            }
        }
        Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().background(tileBg).padding(6.dp)) {
                BasicText("People".eraCase(prefs.headerEra), style = PhoneType.Caption.copy(color = fg), modifier = Modifier.align(Alignment.BottomStart))
            }
            Box(Modifier.weight(2f).fillMaxHeight().background(tileBg).padding(6.dp)) {
                BasicText("Music · Now Playing".eraCase(prefs.headerEra), style = PhoneType.Caption.copy(color = fg), modifier = Modifier.align(Alignment.BottomStart))
            }
        }
    }

    SettingsSection("BACKGROUND")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MetroOutlineChip("Dark (Black)", selected = !prefs.lightTheme, onClick = {
            graph.sounds.play(UiSound.SELECT)
            scope.launch { graph.settings.update { it.copy(lightTheme = false) } }
        })
        MetroOutlineChip("Light (White)", selected = prefs.lightTheme, onClick = {
            graph.sounds.play(UiSound.SELECT)
            scope.launch { graph.settings.update { it.copy(lightTheme = true) } }
        })
    }

    SettingsSection("TILE COLOR")
    MetroOutlineChip(
        text = if (prefs.dynamicSystemAccent) "✓ Match phone wallpaper colors" else "Match phone wallpaper colors",
        selected = prefs.dynamicSystemAccent,
        onClick = { scope.launch { graph.settings.update { it.copy(dynamicSystemAccent = !it.dynamicSystemAccent) } } },
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (swatch in MetroPalette.StartAccents) {
            val argb = swatch.color.toArgb()
            val selected = !prefs.dynamicSystemAccent && prefs.accentArgb == argb
            Box(
                Modifier
                    .size(36.dp)
                    .background(swatch.color)
                    .then(if (selected) Modifier.border(3.dp, scheme.textPrimary) else Modifier)
                    .clickable {
                        graph.sounds.play(UiSound.SELECT)
                        scope.launch { graph.settings.update { it.copy(accentArgb = argb, dynamicSystemAccent = false) } }
                    },
            )
        }
    }

    SettingsSection("WALLPAPER STYLE")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MetroOutlineChip("Photo inside tiles", selected = prefs.wallpaperStyle == WallpaperStyle.WP81_CUTOUT_PARALLAX, onClick = {
            scope.launch { graph.settings.update { it.copy(wallpaperStyle = WallpaperStyle.WP81_CUTOUT_PARALLAX) } }
        })
        MetroOutlineChip("Frosted glass", selected = prefs.wallpaperStyle == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT, onClick = {
            scope.launch { graph.settings.update { it.copy(wallpaperStyle = WallpaperStyle.FLUENT_ACRYLIC_CUTOUT) } }
        })
        MetroOutlineChip("See-through tiles", selected = prefs.wallpaperStyle == WallpaperStyle.W10M_FULL_TRANSLUCENT, onClick = {
            scope.launch { graph.settings.update { it.copy(wallpaperStyle = WallpaperStyle.W10M_FULL_TRANSLUCENT) } }
        })
        MetroOutlineChip("Phone's live wallpaper", selected = prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER, onClick = {
            scope.launch { graph.settings.update { it.copy(wallpaperStyle = WallpaperStyle.SYSTEM_LIVE_WALLPAPER) } }
        })
        MetroOutlineChip("Solid color", selected = prefs.wallpaperStyle == WallpaperStyle.SOLID_CANVAS, onClick = {
            scope.launch { graph.settings.update { it.copy(wallpaperStyle = WallpaperStyle.SOLID_CANVAS) } }
        })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MetroOutlineChip("choose photo", selected = false, onClick = onPickWallpaper)
        MetroOutlineChip(if (prefs.headerEra == HeaderEra.WP81_LOWERCASE) "titles: lowercase" else "titles: Capitalized", selected = false, onClick = {
            val next = if (prefs.headerEra == HeaderEra.WP81_LOWERCASE) HeaderEra.W10M_CRISP else HeaderEra.WP81_LOWERCASE
            scope.launch { graph.settings.update { it.copy(headerEra = next) } }
        })
    }
}

@Composable
private fun WizardGridAndFoldStep(prefs: PhonePrefs) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val isFoldable = remember(context) { FoldablePostureClassifier.hasHingeSensor(context) }

    BasicText(
        text = if (isFoldable) {
            "Pick your grid size and unfolded layout."
        } else {
            "Pick your tile grid size."
        },
        style = PhoneType.Body.copy(color = scheme.textSecondary),
    )

    SettingsSection("COLUMNS")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((cols, desc) in listOf(4 to "4 (Large)", 6 to "6 (Standard)", 8 to "8 (Compact)")) {
            MetroOutlineChip(desc, selected = prefs.coverColumns == cols, onClick = {
                graph.sounds.play(UiSound.SELECT)
                scope.launch { graph.settings.update { it.copy(coverColumns = cols) } }
            })
        }
    }

    if (isFoldable) {
        SettingsSection("UNFOLDED LAYOUT")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FoldModeChoiceCard(
                title = "Split 6 + 6",
                description = "Two side-by-side columns with space at the fold.",
                selected = prefs.unfoldedMode == UnfoldedLayoutMode.DUAL_6_PLUS_6,
                onClick = { scope.launch { graph.settings.update { it.copy(unfoldedMode = UnfoldedLayoutMode.DUAL_6_PLUS_6) } } },
            )
            FoldModeChoiceCard(
                title = "Full 12-column wall",
                description = "One continuous grid across the screen.",
                selected = prefs.unfoldedMode == UnfoldedLayoutMode.SEAMLESS_12_COL_WALL,
                onClick = { scope.launch { graph.settings.update { it.copy(unfoldedMode = UnfoldedLayoutMode.SEAMLESS_12_COL_WALL) } } },
            )
            FoldModeChoiceCard(
                title = "Tiles + Today sidebar",
                description = "Tiles on the left, Glance, Music & Inbox on the right.",
                selected = prefs.unfoldedMode == UnfoldedLayoutMode.START_PLUS_PANORAMA_HUB,
                onClick = { scope.launch { graph.settings.update { it.copy(unfoldedMode = UnfoldedLayoutMode.START_PLUS_PANORAMA_HUB) } } },
            )
        }
    }

    SettingsSection("OPTIONS")
    SettingsToggleRow("Allow 4×4 large tiles", prefs.allowLargeTiles) {
        scope.launch { graph.settings.update { it.copy(allowLargeTiles = !it.allowLargeTiles) } }
    }
    SettingsToggleRow("Bottom search bar in All Apps", prefs.bottomSearchBar) {
        scope.launch { graph.settings.update { it.copy(bottomSearchBar = !it.bottomSearchBar) } }
    }
}

@Composable
private fun WizardAiChoiceStep(prefs: PhonePrefs) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val aiState by graph.aiRuntime.state.collectAsState()

    LaunchedEffect(Unit) {
        if (prefs.aiFeaturesEnabled && aiState is AiAvailabilityState.Checking) {
            graph.aiRuntime.probeAvailability()
        }
    }

    BasicText(
        text = "Optional on-device AI for briefings, suggestions, and layout help. Everything stays on your phone—or turn it off for a classic Start screen.",
        style = PhoneType.Body.copy(color = scheme.textSecondary),
    )

    OnDeviceAiTierPanel(
        prefs = prefs,
        aiState = aiState,
        onImportLocalModel = null,
    )

    if (prefs.aiFeaturesEnabled && aiState.isInferenceReady) {
        SettingsSection("AI FEATURES")
        SettingsToggleRow("Daily Briefing", prefs.aiDailyBriefing) {
            scope.launch { graph.settings.update { it.copy(aiDailyBriefing = !it.aiDailyBriefing) } }
        }
        SettingsToggleRow("Next Up suggestions", prefs.aiNextUpTile) {
            scope.launch { graph.settings.update { it.copy(aiNextUpTile = !it.aiNextUpTile) } }
        }
        SettingsToggleRow("AI Layout Helper", prefs.aiStartArchitect) {
            scope.launch { graph.settings.update { it.copy(aiStartArchitect = !it.aiStartArchitect) } }
        }
        SettingsToggleRow("Voice Assistant shortcut", prefs.aiAssistantHandoff) {
            scope.launch { graph.settings.update { it.copy(aiAssistantHandoff = !it.aiAssistantHandoff) } }
        }
        BasicText(
            text = "Locked tiles, finance apps, and verification codes are always excluded.",
            style = PhoneType.Caption.copy(color = scheme.textMuted),
        )
    }
}

@Composable
private fun WizardPermissionsStep(
    prefs: PhonePrefs,
    activity: Activity?,
    resumeTick: Int,
    onRequestPermission: (String) -> Unit,
    onRequestPhotoPermissions: () -> Unit,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()

    // Depend on resumeTick so badges refresh immediately when returning from Android Settings!
    val isHome = remember(resumeTick) { graph.actions.isDefaultHome() }
    val hasNotif = remember(resumeTick) { graph.hasNotificationAccess }
    val hasCal = remember(resumeTick) { graph.calendar.hasPermission }
    val hasContacts = remember(resumeTick) { graph.people.hasPermission }
    val hasPhotos = remember(resumeTick) { context.hasVisualMediaAccess(includeVideo = false) }
    val hasUsage = remember(resumeTick) { graph.screenTime.hasAccess }

    BasicText(
        text = "Set Metro as your home app to begin. Live tile permissions are optional.",
        style = PhoneType.Body.copy(color = scheme.textSecondary),
    )

    SettingsSection("RECOMMENDED")
    MetroSettingsCard {
        PermissionStatusRow("Default Home app", "Use Metro as your home screen", isHome) {
            if (activity != null) graph.actions.requestDefaultHome(activity) else graph.actions.openHomeSettings()
        }
        MetroHairlineDivider()
        PermissionStatusRow("Notifications", "Badges, music controls & quick codes", hasNotif) {
            graph.openNotificationAccessSettings()
        }
    }

    SettingsSection("OPTIONAL LIVE TILES")
    MetroSettingsCard {
        PermissionStatusRow("Calendar", "Upcoming events", hasCal) {
            onRequestPermission(Manifest.permission.READ_CALENDAR)
        }
        MetroHairlineDivider()
        PermissionStatusRow("Contacts", "People tile photos", hasContacts) {
            onRequestPermission(Manifest.permission.READ_CONTACTS)
        }
        MetroHairlineDivider()
        PermissionStatusRow("Photos", "Photos tile slideshow", hasPhotos) {
            onRequestPhotoPermissions()
        }
        MetroHairlineDivider()
        PermissionStatusRow("Usage Access", "Screen Time tile", hasUsage) {
            graph.screenTime.openUsageAccessSettings()
        }
    }

    SettingsSection("WEATHER UNIT")
    MetroSegmentedControl(
        options = listOf(false to "Fahrenheit (°F)", true to "Celsius (°C)"),
        selected = prefs.useCelsius,
        onSelect = { celsius ->
            scope.launch { graph.settings.update { it.copy(useCelsius = celsius) } }
        },
    )
}

@Composable
private fun WizardAllSetStep(prefs: PhonePrefs) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val aiState by graph.aiRuntime.state.collectAsState()
    val aiSummary = when (val st = aiState) {
        is AiAvailabilityState.Tier1Ready -> st.modelName
        is AiAvailabilityState.Tier2Ready -> st.modelName
        AiAvailabilityState.Tier1Downloadable -> "Ready to download"
        AiAvailabilityState.Tier2OfferRequired -> "Not downloaded"
        is AiAvailabilityState.Tier1Downloading, is AiAvailabilityState.Tier2Downloading -> "Downloading..."
        else -> "Off (Classic)"
    }
    val wpSummary = when (prefs.wallpaperStyle) {
        WallpaperStyle.WP81_CUTOUT_PARALLAX -> "Photo inside tiles"
        WallpaperStyle.FLUENT_ACRYLIC_CUTOUT -> "Frosted glass"
        WallpaperStyle.W10M_FULL_TRANSLUCENT -> "See-through tiles"
        WallpaperStyle.SYSTEM_LIVE_WALLPAPER -> "Live wallpaper"
        WallpaperStyle.SOLID_CANVAS -> "Solid color"
    }
    BasicText(
        text = "You're all set. Change anything anytime in Settings.",
        style = PhoneType.Body.copy(color = scheme.textSecondary),
    )

    Column(
        Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicText("SUMMARY", style = PhoneType.SectionLabel.copy(color = scheme.accent))
        SummaryRow("Theme", if (prefs.lightTheme) "Light" else "Dark")
        SummaryRow("Wallpaper", wpSummary)
        val isFoldable = androidx.compose.ui.platform.LocalContext.current.packageManager
            .hasSystemFeature(android.content.pm.PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        SummaryRow(if (isFoldable) "Cover Grid" else "Grid", "${prefs.coverColumns} columns")
        if (isFoldable) {
            SummaryRow("Unfolded", when (prefs.unfoldedMode) {
                UnfoldedLayoutMode.DUAL_6_PLUS_6 -> "Split 6 + 6"
                UnfoldedLayoutMode.SEAMLESS_12_COL_WALL -> "12-column wall"
                UnfoldedLayoutMode.START_PLUS_PANORAMA_HUB -> "Tiles + Today sidebar"
            })
        }
        SummaryRow("AI + Updated", aiSummary)
    }

    BasicText(
        text = "You can reopen this guide from Settings → System.",
        style = PhoneType.Caption.copy(color = scheme.textMuted),
    )
}

@Composable
private fun GuideCard(title: String, body: String) {
    val scheme = LocalPhoneColors.current
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(scheme.surface).padding(12.dp)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(scheme.accent))
        Spacer(Modifier.width(12.dp))
        Column {
            BasicText(title, style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
            BasicText(body, style = PhoneType.Caption.copy(color = scheme.textSecondary))
        }
    }
}

@Composable
private fun FoldModeChoiceCard(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = LocalPhoneColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (selected) scheme.accent else scheme.surface)
            .border(1.5.dp, if (selected) scheme.accent else scheme.divider)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val fg = if (selected) contentOnSurface(scheme.accent) else scheme.textPrimary
        BasicText(title, style = PhoneType.BodyBold.copy(color = fg))
        BasicText(description, style = PhoneType.Caption.copy(color = fg.copy(alpha = 0.85f)))
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    val scheme = LocalPhoneColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        BasicText(label, style = PhoneType.Caption.copy(color = scheme.textMuted))
        BasicText(value, style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
    }
}
