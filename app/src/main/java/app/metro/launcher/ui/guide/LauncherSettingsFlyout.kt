package app.metro.launcher.ui.guide

import android.view.KeyEvent as NativeKeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import app.metro.launcher.ui.LocalUiMemory
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.core.ui.MetroPalette
import app.metro.core.ui.TileTextColor
import app.metro.launcher.BuildConfig
import app.metro.launcher.core.BackdropStore
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.Feature
import app.metro.launcher.core.GuideTrigger
import app.metro.launcher.core.SwitcherTrigger
import app.metro.launcher.core.isOn
import app.metro.launcher.core.effectiveGuideTrigger
import app.metro.launcher.core.effectiveSwitcherTrigger
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.RomRoot
import app.metro.launcher.core.UiSound
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.components.FlyoutChoice
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.FlyoutSection
import app.metro.launcher.ui.components.FlyoutSlider
import app.metro.launcher.ui.components.FlyoutToggle
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.MetroFlyout
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.online.SourcesPage
import app.metro.launcher.ui.online.SourcesSubPage
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.unified.UnifiedPrefs
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MIN_TILE_ALPHA = 0.4f

/** Presses of A on the version row that unlock the Internal page. */
private const val UNLOCK_PRESSES = 7

/** Pages of the launcher settings flyout. B on any page returns to [MAIN]. */
internal enum class SettingsPage(val title: String) {
    MAIN("Launcher settings"),
    FEATURES("Features"),
    PROFILE("Profile"),
    INTERNAL("Internal"),
    ONLINE("Stores & feeds"),
    EMULATORS("Emulators"),
    LICENCES("Licenses"),
}

/**
 * Launcher preferences: accent, profile, features, background (OLED black, procedural backdrops, photo), sounds,
 * hidden apps, system permissions, the version row that unlocks Internal, and the licences.
 */
@Composable
fun LauncherSettingsFlyout(visible: Boolean = true, onEvent: (NavEvent) -> Unit) =
    LauncherSettingsFlyoutAt(SettingsPage.MAIN, visible, onEvent)

/**
 * [LauncherSettingsFlyout] opened on [start] ([Overlay.OnlineSettings], previews). A [start] page
 * hidden by its feature opens on [SettingsPage.MAIN]. B on a non-main [start] page closes the flyout, back to the
 * screen that opened it.
 */
@Composable
internal fun LauncherSettingsFlyoutAt(start: SettingsPage, visible: Boolean = true, onEvent: (NavEvent) -> Unit) {
    val graph = LocalAppGraph.current
    val scope = rememberCoroutineScope()
    val prefs by graph.settings.prefs.collectAsStateWithLifecycle(LauncherPrefs())
    // DEEP drops the composition while nav keeps this flyout open: the page lives in UiMemory (reset on a fresh open
    // by MetroRoot) instead of rememberSaveable, which a dispose without an instance-state save loses.
    val memory = LocalUiMemory.current.settings
    var chosen by remember { mutableStateOf(if (start == SettingsPage.MAIN) memory.page else start) }
    // A page whose feature was switched off falls back to MAIN.
    val page = if (chosen != SettingsPage.EMULATORS || prefs.isOn(Feature.ROMS)) chosen else SettingsPage.MAIN
    SideEffect { if (start == SettingsPage.MAIN) memory.page = page }
    val scrollState = remember(page) { ScrollState(memory.scrollByPage[page] ?: 0) }
    DisposableEffect(page, scrollState) {
        onDispose { memory.scrollByPage[page] = scrollState.value }
    }
    // The Features page's "turn off and delete?" confirmation; B there cancels it.
    var confirming by remember { mutableStateOf<Feature?>(null) }
    // The Online page's "remove this source?" confirmation and sub-pages; B steps back cleanly.
    var removing by remember { mutableStateOf<ContentSource?>(null) }
    var sourcesSubPage by remember { mutableStateOf(SourcesSubPage.MAIN) }
    // The Emulators page's "remove this folder?" confirmation; B there cancels it.
    var removingRoot by remember { mutableStateOf<RomRoot?>(null) }
    val openPage: (SettingsPage) -> Unit = { next -> chosen = next }
    // Leaving the Emulators / Online pages drops half-finished sub-states.
    LaunchedEffect(page) {
        if (page != SettingsPage.EMULATORS) removingRoot = null
        if (page != SettingsPage.ONLINE) {
            removing = null
            sourcesSubPage = SourcesSubPage.MAIN
        }
    }

    // "Set up from phone" is a full-screen layer above this flyout; B there comes back here.
    val openLan = { onEvent(NavEvent.Open(Overlay.LanSetup)) }

    val update: (transform: (LauncherPrefs) -> LauncherPrefs) -> Unit = { transform ->
        scope.launch { graph.settings.update(transform) }
    }

    // Moving between pages removes the focused row: focus the new page's first row, or on the way back the row
    // that opened the page.
    val pageFocus = remember { FocusRequester() }
    val entries = remember { SettingsPage.entries.associateWith { FocusRequester() } }
    val shown = remember { arrayOf(page) }
    LaunchedEffect(page) {
        val from = shown[0]
        shown[0] = page
        if (from == page) return@LaunchedEffect
        withFrameNanos { }
        FocusQuiet.hush()
        if (page == SettingsPage.MAIN) {
            if (runCatching { entries.getValue(from).requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return@LaunchedEffect
        }
        runCatching { pageFocus.requestFocus(FocusDirection.Enter) }
    }

    MetroFlyout(
        title = page.title,
        visible = visible,
        onDismiss = { onEvent(NavEvent.CloseOverlay) },
        scrollState = scrollState,
    ) {
        Column(
            Modifier
                .padInput { action ->
                    if (action == PadAction.BACK && page == SettingsPage.FEATURES && confirming != null) {
                        graph.sounds.play(UiSound.BACK)
                        confirming = null
                        true
                    } else if (action == PadAction.BACK && page == SettingsPage.ONLINE && removing != null) {
                        graph.sounds.play(UiSound.BACK)
                        removing = null
                        true
                    } else if (action == PadAction.BACK && page == SettingsPage.ONLINE && sourcesSubPage != SourcesSubPage.MAIN) {
                        graph.sounds.play(UiSound.BACK)
                        sourcesSubPage = SourcesSubPage.MAIN
                        true
                    } else if (action == PadAction.BACK && page == SettingsPage.EMULATORS && removingRoot != null) {
                        graph.sounds.play(UiSound.BACK)
                        removingRoot = null
                        true
                    } else if (action == PadAction.BACK && page != SettingsPage.MAIN && page == start) {
                        // Opened straight on this page: B leaves the flyout (MetroLayer plays the sound).
                        false
                    } else if (action == PadAction.BACK && page != SettingsPage.MAIN) {
                        graph.sounds.play(UiSound.BACK)
                        chosen = SettingsPage.MAIN
                        true
                    } else {
                        false
                    }
                }
                .focusRequester(pageFocus)
                .focusGroup(),
        ) {
            when (page) {
                SettingsPage.MAIN -> MainPage(prefs, update, entries, onPage = openPage, onLan = openLan, onEvent = onEvent)
                SettingsPage.FEATURES -> FeaturesPage(prefs, update, confirming) { confirming = it }
                SettingsPage.PROFILE -> ProfilePage(prefs, update)
                SettingsPage.INTERNAL -> InternalPage(prefs, update, onLocked = { chosen = SettingsPage.MAIN })
                SettingsPage.ONLINE -> SourcesPage(
                    content = graph.content,
                    prefs = prefs,
                    update = update,
                    storeOn = prefs.isOn(Feature.STORE_ONLINE),
                    newsOn = prefs.isOn(Feature.NEWS),
                    onLan = if (prefs.lanSetupAvailable()) openLan else null,
                    subPage = sourcesSubPage,
                    onSubPage = { sourcesSubPage = it },
                    removing = removing,
                    onRemoving = { removing = it },
                )
                SettingsPage.EMULATORS -> EmulatorsPage(removingRoot) { removingRoot = it }
                SettingsPage.LICENCES -> LicencesPage()
            }
        }
    }
}

@Composable
private fun MainPage(
    prefs: LauncherPrefs,
    update: (transform: (LauncherPrefs) -> LauncherPrefs) -> Unit,
    entries: Map<SettingsPage, FocusRequester>,
    onPage: (SettingsPage) -> Unit,
    onLan: () -> Unit,
    onEvent: (NavEvent) -> Unit,
) {
    val graph = LocalAppGraph.current
    val device = graph.device
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resume = rememberResumeTick()

    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val hidden by graph.library.hidden.collectAsStateWithLifecycle(emptySet())
    val hiddenApps = remember(apps, hidden) { apps.filter { it.key in hidden } }

    val isDefaultHome = remember(resume) { device.isDefaultHome() }
    val notificationAccess = remember(resume) { graph.notifications.hasAccess }
    val usageAccess = remember(resume) { graph.usage.hasAccess }
    val canWriteSettings = remember(resume) { device.canWriteSettings }
    val guideEnabled = remember(resume) { graph.guide.isEnabled }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { if (graph.backgrounds.import(uri)) graph.settings.update { it.copy(oled = false) } }
    }

    val bridge = app.metro.launcher.unified.LocalUnifiedBridge.current
    if (bridge != null) {
        FlyoutSection("Mode")
        FlyoutItem(MetroIcons.Grid, "Live tiles & mode") {
            bridge.onOpenLiveHub(app.metro.launcher.unified.HandheldLiveHubKind.LIVE_SETTINGS)
        }
        FlyoutItem(MetroIcons.Phone, "Switch to Phone Start") {
            bridge.onSwitchToPhone()
        }
    }

    val uPrefsState = bridge?.unifiedStore?.prefs?.collectAsStateWithLifecycle()
    val syncTheme = uPrefsState?.value?.syncThemeAndWeather == true

    FlyoutSection("Personalize")
    if (bridge != null && syncTheme) {
        val phonePrefs by bridge.phoneGraph.settings.prefs.collectAsStateWithLifecycle()
        val sysArgb = colorResource(android.R.color.system_accent1_500).toArgb()
        FlyoutToggle("Match system accent", phonePrefs.dynamicSystemAccent) { on ->
            scope.launch {
                if (on) {
                    bridge.phoneGraph.settings.update { it.copy(dynamicSystemAccent = true) }
                    graph.settings.update { it.copy(accentArgb = sysArgb) }
                } else {
                    bridge.phoneGraph.settings.update { it.copy(accentArgb = sysArgb, dynamicSystemAccent = false) }
                    graph.settings.update { it.copy(accentArgb = sysArgb) }
                }
            }
        }
    }
    AccentSwatches(
        selectedArgb = prefs.accentArgb,
        columns = 5,
        // 5 x 86 + 4 x 9 = 466: fits the 534 flyout inside the 33 inset on both sides (4x5 = 20 swatches).
        cell = 86.dp,
        gap = 9.dp,
        modifier = Modifier.padding(start = Metro.Dimens.MenuInset, end = Metro.Dimens.MenuInset, top = 8.dp, bottom = 8.dp),
    ) { argb ->
        update { it.copy(accentArgb = argb) }
        if (bridge != null && syncTheme) {
            scope.launch { bridge.phoneGraph.settings.update { it.copy(accentArgb = argb, dynamicSystemAccent = false) } }
        }
    }
    HexAccentField(prefs.accentArgb) { argb ->
        update { it.copy(accentArgb = argb) }
        if (bridge != null && syncTheme) {
            scope.launch { bridge.phoneGraph.settings.update { it.copy(accentArgb = argb, dynamicSystemAccent = false) } }
        }
    }
    FlyoutChoice(
        label = "Tile text color",
        options = remember { TileTextColor.entries.map { it to it.label } },
        selected = prefs.tileTextColor,
    ) { colorMode ->
        update { it.copy(tileTextColor = colorMode) }
        if (bridge != null && syncTheme) {
            scope.launch { bridge.phoneGraph.settings.update { it.copy(tileTextColor = colorMode) } }
        }
    }
    PageEntry(entries.getValue(SettingsPage.PROFILE)) {
        FlyoutItem(MetroIcons.Profile, "Profile", prefs.profileName) { onPage(SettingsPage.PROFILE) }
    }
    PageEntry(entries.getValue(SettingsPage.FEATURES)) {
        FlyoutItem(MetroIcons.Toggle, "Features") { onPage(SettingsPage.FEATURES) }
    }
    FlyoutToggle("Sounds", prefs.soundsOn) { on -> update { it.copy(soundsOn = on) } }

    FlyoutSection("Background")
    val backdrops = graph.backdrops
    FlyoutToggle("OLED black", prefs.oled) { on -> update { it.withOled(on, backdrops) } }
    FlyoutChoice(
        label = "Backdrop",
        options = remember(backdrops) { listOf(-1 to "None") + (0 until backdrops.count).map { it to backdrops.name(it) } },
        selected = prefs.backdrop.takeIf { it in -1 until backdrops.count },
    ) { index ->
        // Picking a backdrop is a request to see it, so it leaves OLED black.
        update { it.copy(backdrop = index, oled = if (index >= 0) false else it.oled) }
    }
    FlyoutItem(MetroIcons.Image, "Photo from Metro folder") { onEvent(NavEvent.Open(Overlay.BackgroundBrowser)) }
    FlyoutItem(MetroIcons.Image, "Photo with photo picker") {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    if (prefs.hasBackground) {
        FlyoutItem(MetroIcons.Trash, "Remove photo") { scope.launch { graph.backgrounds.clear() } }
    }
    when {
        prefs.oled -> FlyoutNote("Pure black background with opaque tiles.")
        prefs.hasBackground -> FlyoutNote("Your photo replaces the backdrop.")
    }
    if (!prefs.oled) {
        if (prefs.hasBackground || prefs.backdrop in 0 until backdrops.count) {
            FlyoutSlider(MetroIcons.Eye, "Background dim", prefs.backgroundDim) { v -> update { it.copy(backgroundDim = v) } }
        }
        // The slider is 0..1; tile alpha runs MIN_TILE_ALPHA..1.
        FlyoutSlider(
            MetroIcons.Grid, "Tile opacity",
            (prefs.tileAlpha - MIN_TILE_ALPHA) / (1f - MIN_TILE_ALPHA),
        ) { v -> update { it.copy(tileAlpha = MIN_TILE_ALPHA + v * (1f - MIN_TILE_ALPHA)) } }
    }

    FlyoutSection("Hidden apps")
    if (hiddenApps.isEmpty()) {
        FlyoutNote("No hidden apps")
    } else {
        FocusRefuge(hiddenApps.size) {
            hiddenApps.forEach { app ->
                androidx.compose.runtime.key(app.key) {
                    FlyoutItem(MetroIcons.Eye, "Unhide ${app.label}") {
                        scope.launch { graph.library.setHidden(app.key, false) }
                    }
                }
            }
        }
    }

    val lanOn = prefs.lanSetupAvailable()
    FlyoutSection("Stores & feeds")
    PageEntry(entries.getValue(SettingsPage.ONLINE)) {
        FlyoutItem(MetroIcons.Globe, "Stores & feeds") { onPage(SettingsPage.ONLINE) }
    }
    if (lanOn) FlyoutItem(MetroIcons.Phone, "Set up from phone", onLan)

    if (prefs.isOn(Feature.ROMS)) {
        FlyoutSection("Games")
        PageEntry(entries.getValue(SettingsPage.EMULATORS)) {
            FlyoutItem(MetroIcons.Gamepad, "Emulators") { onPage(SettingsPage.EMULATORS) }
        }
    }

    FlyoutSection("Controller")
    ControllerSettingsRows(prefs, graph.isRp6, update)
    if (!graph.isRp6 && prefs.autoOpenOnController && !guideEnabled) {
        FlyoutItem(MetroIcons.Gamepad, "Enable accessibility service", "Needed to detect controllers in the background") {
            graph.guide.openSettings()
        }
        FlyoutNote(RESTRICTED_SETTINGS_NOTE)
    }

    FlyoutSection("System")
    if (isDefaultHome) {
        FlyoutItem(MetroIcons.Home, "Switch launcher") { device.openHomeSettings() }
    } else {
        FlyoutItem(MetroIcons.Home, "Set as default launcher") {
            val activity = context.findActivity()
            if (activity != null) device.requestDefaultHome(activity) else device.openHomeSettings()
        }
    }
    FlyoutItem(MetroIcons.Bell, "Notification access", grantedText(notificationAccess)) {
        graph.notifications.openAccessSettings()
    }
    FlyoutItem(MetroIcons.Gauge, "Usage access", grantedText(usageAccess)) { graph.usage.openAccessSettings() }
    FlyoutItem(MetroIcons.Sun, "Brightness permission", grantedText(canWriteSettings)) {
        device.requestWriteSettings()
    }

    FlyoutSection("About")
    FlyoutItem(MetroIcons.Info, "Setup tutorial", "Walk through controls and key settings") {
        onEvent(NavEvent.Open(Overlay.Setup))
    }
    VersionRow(prefs.internalTools) { update { it.copy(internalTools = true) } }
    if (prefs.internalTools) {
        PageEntry(entries.getValue(SettingsPage.INTERNAL)) {
            FlyoutItem(MetroIcons.Gamepad, "Internal") { onPage(SettingsPage.INTERNAL) }
        }
    }
    PageEntry(entries.getValue(SettingsPage.LICENCES)) {
        FlyoutItem(MetroIcons.Info, "Licenses") { onPage(SettingsPage.LICENCES) }
    }
}

/**
 * The bundled open-source licences from `assets/licenses/` (Selawik OFL and ES-DE MIT), one focusable block per
 * paragraph so the D-pad scrolls through all of them.
 */
@Composable
private fun LicencesPage() {
    val context = LocalContext.current
    val sections by produceState(emptyList<Pair<String, List<String>>>()) {
        value = withContext(Dispatchers.IO) {
            listOf("Selawik font" to OFL_ASSET, "Emulator definitions (ES-DE)" to ESDE_ASSET).map { (title, asset) ->
                val text = context.assets.open(asset).bufferedReader().use { it.readText() }
                val paras = text.split(PARAGRAPH_BREAK).map { it.trim().replace(LINE_BREAK, " ") }.filter { it.isNotEmpty() }
                title to paras
            }
        }
    }
    if (sections.isEmpty()) {
        FlyoutSection("Licenses")
        // Something focusable while the files load, so focus never falls back to the screen below.
        FocusCell(Modifier.fillMaxWidth(), onConfirm = {}) { FlyoutNote("Loading…") }
        return
    }
    sections.forEach { (title, paragraphs) ->
        FlyoutSection(title)
        paragraphs.forEach { text ->
            FocusCell(Modifier.fillMaxWidth(), onConfirm = {}) { FlyoutNote(text) }
        }
    }
}

private const val OFL_ASSET = "licenses/Selawik-OFL.txt"
private const val ESDE_ASSET = "licenses/ES-DE-MIT.txt"
private val PARAGRAPH_BREAK = Regex("""\n\s*\n""")
private val LINE_BREAK = Regex("""\s*\n\s*""")

/**
 * OLED black on, or off. Turning it off with no procedural backdrop chosen selects Orbit, so the user sees the
 * Metro look instead of a plain black page with see-through tiles.
 */
internal fun LauncherPrefs.withOled(on: Boolean, backdrops: BackdropStore): LauncherPrefs = when {
    on -> copy(oled = true)
    backdrop in 0 until backdrops.count -> copy(oled = false)
    else -> copy(oled = false, backdrop = (0 until backdrops.count).firstOrNull { backdrops.name(it) == ORBIT } ?: 0)
}

private const val ORBIT = "Orbit"

/** "Version …": [UNLOCK_PRESSES] presses of A unlock the Internal page; from the third press it counts down. */
@Composable
private fun VersionRow(unlocked: Boolean, onUnlock: () -> Unit) {
    var presses by remember { mutableIntStateOf(0) }
    val version = "Version ${BuildConfig.VERSION_NAME}"
    val summary = when {
        unlocked -> "Internal tools on"
        presses >= 3 -> "${UNLOCK_PRESSES - presses} more to unlock internal tools"
        else -> ""
    }
    fun press() {
        if (unlocked) return
        presses++
        if (presses >= UNLOCK_PRESSES) {
            presses = 0
            onUnlock()
        }
    }
    // One row for every state: switching between row layouts would drop focus mid-countdown.
    FlyoutItem(MetroIcons.Info, version, summary) { press() }
}

/** Wraps the row that opens a page, so focus can return to it when the page closes. */
@Composable
private fun PageEntry(requester: FocusRequester, content: @Composable () -> Unit) {
    Box(Modifier.focusRequester(requester)) { content() }
}

private fun grantedText(granted: Boolean) = if (granted) "Granted" else "Not granted"

/**
 * D-pad grid of the 20 Metro palette colors (same palette as Phone Start); the selected one has a contrasting
 * inner ring inside its bounds (the focus ring is drawn outside, so both are visible together).
 */
@Composable
internal fun AccentSwatches(
    selectedArgb: Int,
    columns: Int,
    cell: Dp,
    gap: Dp,
    modifier: Modifier = Modifier,
    onPick: (Int) -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        MetroPalette.StartAccents.chunked(columns).forEach { rowSwatches ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                rowSwatches.forEach { swatch ->
                    val color = swatch.color
                    val selected = color.toArgb() == selectedArgb
                    FocusCell(
                        Modifier.size(cell).background(color),
                        description = "${swatch.name} accent",
                        selected = selected,
                        onConfirm = { onPick(color.toArgb()) },
                    ) {
                        if (selected) {
                            Box(Modifier.fillMaxSize().padding(8.dp).border(4.dp, app.metro.launcher.ui.components.contentOnAccent(color)))
                        }
                    }
                }
            }
        }
    }
}

/** Custom #RRGGBB hex color input row with live swatch preview, supporting touch and D-pad/keyboard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HexAccentField(
    selectedArgb: Int,
    onApply: (Int) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val initialHex = remember(selectedArgb) { String.format(Locale.US, "#%06X", selectedArgb and 0xFFFFFF) }
    var editing by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    var keyboardSeen by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    var text by remember(initialHex) { mutableStateOf(TextFieldValue(initialHex, TextRange(initialHex.length))) }
    val row = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val imeVisible = WindowInsets.isImeVisible

    val parsed = UnifiedPrefs.parseHexAccentOrNull(text.text)
    val previewColor = parsed?.let(::Color) ?: Color(selectedArgb)

    fun finish(commit: Boolean, refocusRow: Boolean) {
        if (!editing) return
        editing = false
        keyboardSeen = false
        keyboard?.hide()
        if (commit) {
            val argb = UnifiedPrefs.parseHexAccentOrNull(text.text)
            if (argb != null) {
                invalid = false
                onApply(argb)
            } else {
                invalid = true
                text = TextFieldValue(initialHex, TextRange(initialHex.length))
            }
        } else {
            invalid = false
            text = TextFieldValue(initialHex, TextRange(initialHex.length))
        }
        if (refocusRow) runCatching { row.requestFocus() }
    }

    LaunchedEffect(editing) {
        if (!editing) return@LaunchedEffect
        withFrameNanos { }
        text = text.copy(selection = TextRange(text.text.length))
        runCatching { field.requestFocus() }
        keyboard?.show()
    }
    LaunchedEffect(imeVisible, editing) {
        if (!editing) return@LaunchedEffect
        if (imeVisible) keyboardSeen = true else if (keyboardSeen) finish(commit = true, refocusRow = true)
    }

    Row(
        Modifier
            .padding(horizontal = Metro.Dimens.MenuInset, vertical = 6.dp)
            .fillMaxWidth()
            .height(Metro.Dimens.MenuRowHeight)
            .then(
                rememberMetroInput(
                    onClick = {
                        if (editing) {
                            finish(commit = true, refocusRow = false)
                        } else {
                            invalid = false
                            editing = true
                        }
                    },
                    focusRequester = row,
                    frame = FrameStyle.Inside,
                    pressScale = false,
                ),
            )
            .background(if (editing) Metro.Colors.TextPrimary else Metro.Colors.RowFill)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .background(previewColor)
                .border(2.dp, if (editing) Metro.Colors.Background else Metro.Colors.TextSecondary),
        )
        Spacer(Modifier.width(16.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.text.isEmpty()) {
                BasicText(
                    text = "Custom #RRGGBB",
                    style = Metro.Type.MenuLabel.copy(
                        color = if (editing) Metro.Colors.Background.copy(alpha = 0.6f) else Metro.Colors.PivotInactive,
                    ),
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = text,
                onValueChange = { v ->
                    val cleaned = v.text.take(9)
                    text = v.copy(text = cleaned)
                    invalid = false
                },
                readOnly = !editing,
                singleLine = true,
                textStyle = Metro.Type.MenuLabel.copy(
                    color = if (editing) Metro.Colors.Background else Metro.Colors.TextPrimary,
                ),
                cursorBrush = SolidColor(if (editing) Metro.Colors.Background else Metro.Colors.TextPrimary),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { finish(commit = true, refocusRow = true) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(field)
                    .focusProperties { canFocus = editing }
                    .onFocusChanged {
                        if (fieldFocused && !it.isFocused) finish(commit = true, refocusRow = false)
                        fieldFocused = it.isFocused
                    }
                    .onPreviewKeyEvent { e ->
                        val native = e.nativeKeyEvent
                        when (native.keyCode) {
                            NativeKeyEvent.KEYCODE_ENTER, NativeKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                if (native.action == NativeKeyEvent.ACTION_UP) finish(commit = true, refocusRow = true)
                                true
                            }
                            NativeKeyEvent.KEYCODE_ESCAPE, NativeKeyEvent.KEYCODE_BACK, NativeKeyEvent.KEYCODE_BUTTON_B -> {
                                if (native.action == NativeKeyEvent.ACTION_UP) finish(commit = false, refocusRow = true)
                                true
                            }
                            NativeKeyEvent.KEYCODE_BUTTON_A, NativeKeyEvent.KEYCODE_DPAD_CENTER -> {
                                if (native.action == NativeKeyEvent.ACTION_UP) keyboard?.show()
                                true
                            }
                            else -> false
                        }
                    },
            )
        }
        BasicText(
            text = if (editing) "Done" else "Hex",
            style = Metro.Type.ListSubLine.copy(
                color = if (editing) Metro.Colors.Background.copy(alpha = 0.7f) else Metro.Colors.TextSecondary,
            ),
            maxLines = 1,
        )
    }
    if (invalid) {
        FlyoutNote("Enter a 6-digit hex color like #1BA1E2.")
    }
}

internal const val RESTRICTED_SETTINGS_NOTE =
    "On Android 13+ you may first need ⋮ → \"Allow restricted settings\" on Metro's App info."

internal fun LauncherPrefs.lanSetupAvailable(): Boolean =
    isOn(Feature.LAN_SETUP) && (isOn(Feature.GAME_ART) || isOn(Feature.STORE_ONLINE) || isOn(Feature.NEWS))

@Composable
internal fun ControllerSettingsRows(
    prefs: LauncherPrefs,
    isRp6: Boolean,
    onUpdate: ((LauncherPrefs) -> LauncherPrefs) -> Unit,
) {
    if (prefs.isOn(Feature.IN_GAME_GUIDE)) {
        val currentGuide = prefs.effectiveGuideTrigger(isRp6)
        val triggerOptions = remember(isRp6) {
            GuideTrigger.entries.filter { isRp6 || it != GuideTrigger.M2 }.map { it to it.label }
        }
        FlyoutChoice(
            label = "Hold for Quick settings",
            options = triggerOptions,
            selected = currentGuide,
        ) { chosen ->
            onUpdate { prev ->
                val resetSwitcher = prev.switcherTrigger != null &&
                    app.metro.launcher.core.triggersConflict(chosen.keys, prev.switcherTrigger.keys)
                prev.copy(
                    guideTrigger = chosen,
                    switcherTrigger = if (resetSwitcher) null else prev.switcherTrigger,
                )
            }
        }

        val switcherOptions = remember(isRp6, currentGuide) {
            SwitcherTrigger.entries
                .filter { isRp6 || it != SwitcherTrigger.M2 }
                .filter { it == SwitcherTrigger.OFF || !app.metro.launcher.core.triggersConflict(currentGuide.keys, it.keys) }
                .map { it to it.label }
        }
        FlyoutChoice(
            label = "Hold for App switcher",
            options = switcherOptions,
            selected = prefs.effectiveSwitcherTrigger(isRp6),
        ) { chosen -> onUpdate { it.copy(switcherTrigger = chosen) } }
    }
    FlyoutToggle(
        label = "Double-press Home switcher",
        checked = prefs.doubleHomeOpensSwitcher,
        summary = "Open the App switcher on double-press Home instead of jumping straight to the previous app.",
    ) { on -> onUpdate { it.copy(doubleHomeOpensSwitcher = on) } }
    if (!isRp6) {
        FlyoutToggle(
            label = "Auto-open on controller",
            checked = prefs.autoOpenOnController,
            summary = "Open Metro when a USB or Bluetooth gamepad connects.",
        ) { on -> onUpdate { it.copy(autoOpenOnController = on) } }
    }
}

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun LauncherSettingsFlyoutPreview() = PreviewHost { LauncherSettingsFlyout {} }
