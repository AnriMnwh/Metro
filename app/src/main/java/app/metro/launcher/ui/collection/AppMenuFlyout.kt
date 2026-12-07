package app.metro.launcher.ui.collection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.Emulator
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.RomSystemStatus
import app.metro.launcher.core.SnapSupport
import app.metro.launcher.core.StatsSnapshot
import app.metro.launcher.core.featureOn
import app.metro.launcher.core.gate
import app.metro.launcher.core.isOn
import app.metro.launcher.core.runPackage
import app.metro.launcher.core.statsId
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.MenuRow
import app.metro.launcher.ui.components.MenuRowLayout
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.MetroMenu
import app.metro.launcher.ui.components.PreviewGraph
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.dashboard.panes.ActivityModel
import app.metro.launcher.ui.snap.SIDE_BY_SIDE
import app.metro.launcher.ui.snap.SnapCandidateRows
import app.metro.launcher.ui.snap.snapBeside
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.Metro
import java.time.LocalDate
import kotlinx.coroutines.launch

/** Tallest the side-by-side list gets before it scrolls inside the menu. */
private val SIDE_LIST_MAX_HEIGHT = 600.dp

/** The app menu's actions; the main page and the "Manage app" page each list a subset. */
internal enum class AppAction(val label: String) {
    LAUNCH("Launch"), PLAY_WITH("Play with\u2026"), PIN("Pin to Home"), UNPIN("Unpin"),
    MOVE_TO_FRONT("Move to front"), MANAGE("Manage app"),
    MARK_GAME("Mark as game"), MARK_APP("Mark as app"), CHANGE_ART("Change art"), HIDE("Hide"), UNHIDE("Unhide"),
    APP_INFO("App info"), UNINSTALL("Uninstall"),
}

/**
 * The rows of one page of the app menu. Main: Launch, Pin or Unpin, Move to front (pinned only), Manage app.
 * Manage: Mark as game or app, Change art (games only, with the game art feature on), Hide or Unhide, App info,
 * Uninstall (not for system apps). A ROM ([rom]) has no package to manage: its main page adds Play with and its
 * Manage page keeps only Change art and Hide or Unhide, so the six rows of a running ROM still fit on screen.
 */
internal fun appMenuActions(
    manage: Boolean,
    pinned: Boolean,
    game: Boolean,
    hidden: Boolean,
    system: Boolean,
    gameArtOn: Boolean,
    rom: Boolean = false,
): List<AppAction> =
    if (!manage) {
        buildList {
            add(AppAction.LAUNCH)
            if (rom) add(AppAction.PLAY_WITH)
            if (pinned) {
                add(AppAction.UNPIN)
                add(AppAction.MOVE_TO_FRONT)
            } else {
                add(AppAction.PIN)
            }
            add(AppAction.MANAGE)
        }
    } else if (rom) {
        buildList {
            if (game && gameArtOn) add(AppAction.CHANGE_ART)
            add(if (hidden) AppAction.UNHIDE else AppAction.HIDE)
        }
    } else {
        buildList {
            add(if (game) AppAction.MARK_APP else AppAction.MARK_GAME)
            if (game && gameArtOn) add(AppAction.CHANGE_ART)
            add(if (hidden) AppAction.UNHIDE else AppAction.HIDE)
            add(AppAction.APP_INFO)
            if (!system) add(AppAction.UNINSTALL)
        }
    }

/** Display state for the "Play with…" page: effective default label and whether [current] overrides it. */
internal data class PlayWithState(val effectiveDefault: Emulator?, val defaultLabel: String, val hasOverride: Boolean)

internal fun playWithState(current: Emulator?, system: RomSystemStatus?): PlayWithState {
    val effectiveDefault = system?.default ?: system?.installed?.firstOrNull()
    val defaultLabel = effectiveDefault?.let { "System default (${it.label})" } ?: "System default"
    val hasOverride = current != null && current.id != effectiveDefault?.id
    return PlayWithState(effectiveDefault, defaultLabel, hasOverride)
}

/** Rows in the menu's accent block: Launcher settings, Quick settings, Notifications. */
internal const val APP_MENU_SYSTEM_ROWS = 3

/** Pages of the app menu; B returns one page up ([ART] → [MANAGE] → [MAIN], [PLAY_WITH]/[SIDE] → [MAIN]). */
private enum class MenuPage { MAIN, MANAGE, ART, PLAY_WITH, SIDE }

/**
 * The Start-button context menu for an app (or a ROM), with a "Manage app" page and, under it, the "Change art" page
 * ([ArtPickerPage]), a "Play with…" page that picks the ROM's emulator, and an "Open side by side" page (Feature SNAP)
 * that picks an app to open beside this one; B on a page returns to the one above. Every app
 * action closes it; the accent block opens the Metro settings, Quick settings or Notifications layer on top. If the
 * app disappears while the menu is open (uninstalled), the menu closes its overlay rather than leaving an invisible
 * layer that blocks the bumpers.
 */
@Composable
fun AppMenuFlyout(key: AppKey, visible: Boolean = true, onEvent: (NavEvent) -> Unit) = AppMenu(key, visible, onEvent)

@Composable
private fun AppMenu(
    key: AppKey,
    visible: Boolean,
    onEvent: (NavEvent) -> Unit,
    startOnManage: Boolean = false,
    startPage: MenuPage? = null,
) {
    val graph = LocalAppGraph.current
    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val pins by graph.library.pins.collectAsStateWithLifecycle(emptyList())
    val hidden by graph.library.hidden.collectAsStateWithLifecycle(emptySet())
    val overrides by graph.library.gameOverrides.collectAsStateWithLifecycle(emptyMap())
    // Null until read, so a game never flashes "Change art" with the feature off.
    val prefs by graph.settings.prefs.collectAsStateWithLifecycle<LauncherPrefs?>(null)
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(startPage ?: if (startOnManage) MenuPage.MANAGE else MenuPage.MAIN) }
    // Page switches move focus to the new page's first row, or back to the row that opened the page left.
    var pageSwitches by remember { mutableIntStateOf(0) }
    val pageTop = remember { FocusRequester() }
    val manageRow = remember { FocusRequester() }
    val playWithRow = remember { FocusRequester() }
    val artRow = remember { FocusRequester() }
    val sideRow = remember { FocusRequester() }
    // The side-by-side page's last failure; cleared on each pick.
    var sideFailure by remember { mutableStateOf<String?>(null) }
    var sideBusy by remember { mutableStateOf(false) }
    val switchFocus = remember { arrayOf(pageTop) }
    LaunchedEffect(pageSwitches) {
        if (pageSwitches == 0) return@LaunchedEffect
        withFrameNanos { }
        FocusQuiet.hush()
        runCatching { switchFocus[0].requestFocus() }
    }

    val entry = apps.firstOrNull { it.key == key }
    if (entry == null) {
        // Only while open: a menu already closing is no longer in the stack, so closing again would pop another layer.
        if (visible) LaunchedEffect(Unit) { onEvent(NavEvent.CloseOverlay) }
        return
    }

    val statsFlow = remember(graph) {
        gate<StatsSnapshot?>(graph.settings.prefs.featureOn(Feature.PLAY_STATS), null) { graph.stats.snapshot }
    }
    val snapshot by statsFlow.collectAsStateWithLifecycle(initialValue = null)
    val systems by graph.roms.systems.collectAsStateWithLifecycle(emptyList())
    val rom = entry.rom
    // A ROM's side-by-side row is offered only while that game is the one running in its emulator.
    val romRunning by produceState(false, key, rom?.emulatorPackage) {
        value = rom != null && graph.roms.running(entry.runPackage)?.key == key
    }

    val close = { onEvent(NavEvent.CloseOverlay) }
    // The menu leaves composition on close, which would cancel its scope; close only after the write completes.
    fun write(block: suspend () -> Unit) {
        scope.launch {
            block()
            close()
        }
    }
    fun show(next: MenuPage) {
        switchFocus[0] = when {
            next == MenuPage.MAIN && page == MenuPage.SIDE -> sideRow
            next == MenuPage.MAIN && page == MenuPage.PLAY_WITH -> playWithRow
            next == MenuPage.MAIN -> manageRow
            next == MenuPage.MANAGE && page == MenuPage.ART -> artRow
            else -> pageTop
        }
        page = next
        pageSwitches++
    }

    val game = isGame(entry, overrides)
    val gameArtOn = prefs?.isOn(Feature.GAME_ART) == true
    val sideBySideOn = prefs?.isOn(Feature.SNAP) == true && graph.snap.support != SnapSupport.NONE
    // A ROM launches through its library, which resumes or starts the emulator; an app launches itself.
    val isRom = rom != null
    val subtitle = remember(entry, snapshot, game) { statsSubtitle(entry, game, snapshot) }
    if (page == MenuPage.SIDE && !sideBySideOn) LaunchedEffect(Unit) { show(MenuPage.MAIN) }
    if (page == MenuPage.PLAY_WITH && !isRom) LaunchedEffect(Unit) { show(MenuPage.MAIN) }
    // The art page closes back to Manage if the app stops being a game or the feature goes off while it is open.
    if (page == MenuPage.ART && !(game && gameArtOn)) LaunchedEffect(Unit) { show(MenuPage.MANAGE) }
    val actions = if (page == MenuPage.ART || page == MenuPage.SIDE || page == MenuPage.PLAY_WITH) {
        emptyList()
    } else {
        appMenuActions(
            manage = page == MenuPage.MANAGE, pinned = key in pins, game = game, hidden = key in hidden,
            system = entry.isSystem, gameArtOn = gameArtOn, rom = isRom,
        )
    }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    val bridge = app.metro.launcher.unified.LocalUnifiedBridge.current
    fun guardIfLocked(actionTitle: String, block: () -> Unit) {
        val pg = bridge?.phoneGraph
        val isLocked = pg != null && (
            key in pg.lockedAppKeys.value ||
                (entry.packageName.isNotEmpty() && entry.packageName in pg.lockedPackages.value)
            )
        val act = ctx as? android.app.Activity
        if (isLocked && pg != null && act != null) {
            pg.biometrics.authenticate(act, actionTitle, onSuccess = block)
        } else {
            block()
        }
    }

    fun perform(action: AppAction) = when (action) {
        AppAction.LAUNCH -> guardIfLocked("Unlock ${entry.label}") {
            if (isRom) graph.roms.launch(key) else graph.apps.launch(key)
            close()
        }
        AppAction.PLAY_WITH -> show(MenuPage.PLAY_WITH)
        AppAction.PIN -> write { graph.library.pin(key) }
        AppAction.UNPIN -> write { graph.library.unpin(key) }
        AppAction.MOVE_TO_FRONT -> write { graph.library.moveToFront(key) }
        AppAction.MANAGE -> show(MenuPage.MANAGE)
        AppAction.CHANGE_ART -> show(MenuPage.ART)
        // Back to the app's own category means no override is needed.
        AppAction.MARK_GAME, AppAction.MARK_APP -> write { graph.library.setGameOverride(key, (!game).takeIf { it != entry.isGame }) }
        AppAction.HIDE -> guardIfLocked("Hide ${entry.label}") { write { graph.library.setHidden(key, true) } }
        AppAction.UNHIDE -> write { graph.library.setHidden(key, false) }
        AppAction.APP_INFO -> guardIfLocked("Manage ${entry.label}") {
            graph.apps.openAppInfo(key)
            close()
        }
        AppAction.UNINSTALL -> guardIfLocked("Uninstall ${entry.label}") {
            graph.apps.requestUninstall(key)
            close()
        }
    }

    MetroMenu(
        title = entry.label,
        subtitle = subtitle,
        visible = visible,
        showSystem = page == MenuPage.MAIN,
        onDismiss = {
            when (page) {
                MenuPage.MAIN -> close()
                MenuPage.MANAGE -> show(MenuPage.MAIN)
                MenuPage.ART -> show(MenuPage.MANAGE)
                MenuPage.PLAY_WITH, MenuPage.SIDE -> show(MenuPage.MAIN)
            }
        },
        actions = {
            if (page == MenuPage.ART) {
                Box(Modifier.focusRequester(pageTop)) {
                    ArtPickerPage(
                        entry,
                        onDone = close,
                        lanSetupOn = prefs?.isOn(Feature.LAN_SETUP) == true,
                        onLanSetup = { onEvent(NavEvent.Open(Overlay.LanSetup)) },
                    )
                }
            }
            if (page == MenuPage.SIDE) {
                // This app is the main one; the rows scroll inside the menu so it stays on a 1080 screen.
                Column(Modifier.fillMaxWidth().heightIn(max = SIDE_LIST_MAX_HEIGHT).verticalScroll(rememberScrollState())) {
                    SnapCandidateRows(
                        main = entry.label,
                        excludingPackage = entry.runPackage,
                        failure = sideFailure,
                        onBack = { show(MenuPage.MAIN) },
                    ) { side ->
                        if (sideBusy) return@SnapCandidateRows
                        sideBusy = true
                        sideFailure = null
                        // The menu closes only after the split has started; a failure stays here with its reason.
                        scope.launch {
                            sideFailure = snapBeside(graph.snap, side, entry, close)
                            sideBusy = false
                        }
                    }
                }
            }
            if (page == MenuPage.PLAY_WITH && rom != null) {
                val current = graph.roms.currentEmulator(key)
                val emulators = remember(key, systems) { graph.roms.emulatorsFor(key) }
                val sys = systems.firstOrNull { it.def.id == rom.system }
                val state = playWithState(current, sys)
                // More emulators than fit scroll inside the menu, like the side-by-side list.
                Column(Modifier.fillMaxWidth().heightIn(max = SIDE_LIST_MAX_HEIGHT).verticalScroll(rememberScrollState())) {
                    Box(Modifier.focusRequester(pageTop)) {
                        EmulatorRow(state.defaultLabel, current = !state.hasOverride) {
                            graph.roms.playWith(key, null)
                            close()
                        }
                    }
                    emulators.forEach { emulator ->
                        EmulatorRow(emulator.label, current = state.hasOverride && current?.id == emulator.id) {
                            graph.roms.playWith(key, emulator)
                            close()
                        }
                    }
                }
            }
            actions.forEachIndexed { index, action ->
                if (action == AppAction.MANAGE && sideBySideOn && (rom == null || romRunning)) {
                    Box(Modifier.focusRequester(sideRow)) {
                        MenuRow(MetroIcons.Snap, SIDE_BY_SIDE) {
                            sideFailure = null
                            show(MenuPage.SIDE)
                        }
                    }
                }
                key(action) {
                    val target = when {
                        action == AppAction.MANAGE -> Modifier.focusRequester(manageRow)
                        action == AppAction.PLAY_WITH -> Modifier.focusRequester(playWithRow)
                        action == AppAction.CHANGE_ART -> Modifier.focusRequester(artRow)
                        index == 0 -> Modifier.focusRequester(pageTop)
                        else -> Modifier
                    }
                    // The requester finds the row's own focus target inside the box.
                    val label = if (action == AppAction.MANAGE && rom != null) "Manage game" else action.label
                    Box(target) { MenuRow(action.icon, label) { perform(action) } }
                }
            }
        },
        system = {
            MenuRow(MetroIcons.Settings, "Launcher settings") { onEvent(NavEvent.Open(Overlay.LauncherSettings)) }
            MenuRow(MetroIcons.Toggle, "Quick settings") { onEvent(NavEvent.Open(Overlay.Guide)) }
            MenuRow(MetroIcons.Bell, "Notifications") { onEvent(NavEvent.Open(Overlay.NotificationCenter)) }
        },
    )
}

private val AppAction.icon: ImageVector
    get() = when (this) {
        AppAction.LAUNCH -> MetroIcons.Play
        AppAction.PLAY_WITH -> MetroIcons.Gamepad
        AppAction.PIN -> MetroIcons.Pin
        AppAction.UNPIN -> MetroIcons.Unpin
        AppAction.MOVE_TO_FRONT -> MetroIcons.Front
        AppAction.MANAGE -> MetroIcons.More
        AppAction.MARK_GAME -> MetroIcons.Gamepad
        AppAction.MARK_APP -> MetroIcons.Grid
        AppAction.CHANGE_ART -> MetroIcons.Image
        AppAction.HIDE -> MetroIcons.EyeOff
        AppAction.UNHIDE -> MetroIcons.Eye
        AppAction.APP_INFO -> MetroIcons.Info
        AppAction.UNINSTALL -> MetroIcons.Trash
    }

/** "<duration> played · Last played <ago>" for a game with play stats; null otherwise. */
private fun statsSubtitle(entry: AppEntry, game: Boolean, snapshot: StatsSnapshot?): String? {
    val stat = (if (game) snapshot?.totals?.get(entry.statsId) else null) ?: return null
    val ago = ActivityModel.ago(LocalDate.now().toEpochDay() - stat.lastEpochDay)
    return "${ActivityModel.duration(stat.totalMs)} played · Last played $ago"
}

/** A "Play with…" row; the active emulator gets an accent bar while keeping white text for contrast. */
@Composable
private fun EmulatorRow(label: String, current: Boolean, onClick: () -> Unit) {
    MenuRowLayout(
        icon = MetroIcons.Gamepad,
        label = if (current) "$label (Current)" else label,
        height = Metro.Dimens.MenuRowHeight,
        fill = if (current) Metro.Colors.accentDark(LocalAccent.current) else Metro.Colors.MenuRow,
        input = rememberMetroInput(onClick, frame = FrameStyle.Inside, pressScale = false),
        content = if (current) app.metro.launcher.ui.components.contentOnAccent(Metro.Colors.accentDark(LocalAccent.current)) else Metro.Colors.TextPrimary,
    )
}

@Preview(widthDp = 1920, heightDp = 1080)
@Composable
private fun AppMenuPreview() = PreviewHost {
    val apps by PreviewGraph.apps.apps.collectAsStateWithLifecycle()
    AppMenu(apps[0].key, visible = true, onEvent = {})
}

@Preview(widthDp = 1920, heightDp = 1080)
@Composable
private fun AppMenuManagePreview() = PreviewHost {
    val apps by PreviewGraph.apps.apps.collectAsStateWithLifecycle()
    AppMenu(apps[0].key, visible = true, onEvent = {}, startOnManage = true)
}

@Preview(widthDp = 1920, heightDp = 1080)
@Composable
private fun AppMenuRomPreview() = PreviewHost {
    val apps by PreviewGraph.apps.apps.collectAsStateWithLifecycle()
    AppMenu(apps.first { it.rom != null }.key, visible = true, onEvent = {})
}

@Preview(widthDp = 1920, heightDp = 1080)
@Composable
private fun AppMenuPlayWithPreview() = PreviewHost {
    val apps by PreviewGraph.apps.apps.collectAsStateWithLifecycle()
    AppMenu(apps.first { it.rom != null }.key, visible = true, onEvent = {}, startPage = MenuPage.PLAY_WITH)
}
