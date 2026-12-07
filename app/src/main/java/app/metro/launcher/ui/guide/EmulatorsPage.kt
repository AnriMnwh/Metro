package app.metro.launcher.ui.guide

import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.RomRoot
import app.metro.launcher.core.externalStoragePath
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.ui.components.FlyoutChoice
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.FlyoutSection
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.rememberAddRomFolder
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.launch

/** A folder row is dimmed to this while its storage is out. */
private const val UNAVAILABLE_ALPHA = 0.4f

/**
 * The Emulators page: the games folders (adding one opens the system folder picker; removing one asks first, and the
 * confirmation stays in [removing] so the host can route B there), a default-emulator choice per system, how many games
 * have no emulator, Refresh with a spinner while a scan runs, and the definitions' sources and errors.
 */
@Composable
internal fun EmulatorsPage(removing: RomRoot?, onRemoving: (RomRoot?) -> Unit) {
    val roms = LocalAppGraph.current.roms
    val scope = rememberCoroutineScope()
    val roots by roms.roots.collectAsStateWithLifecycle()
    val systems by roms.systems.collectAsStateWithLifecycle()
    val unlaunchable by roms.unlaunchable.collectAsStateWithLifecycle()
    val errors by roms.errors.collectAsStateWithLifecycle()
    val scanning by roms.scanning.collectAsStateWithLifecycle()
    var addFailed by remember { mutableStateOf(false) }
    val addFolder = rememberAddRomFolder { ok -> addFailed = !ok }

    // Reaching this page is not a visit to the grid: load the index here unless something else already did.
    LaunchedEffect(roms) { roms.load() }

    val cancel = remember { FocusRequester() }
    val list = remember { FocusRequester() }
    val last = remember { arrayOf<RomRoot?>(null) }
    // The page swap removes the focused row: Cancel on the confirmation, the list on the way back.
    LaunchedEffect(removing) {
        val back = last[0]
        last[0] = removing
        if (removing == null && back == null) return@LaunchedEffect
        withFrameNanos { }
        FocusQuiet.hush()
        runCatching { if (removing != null) cancel.requestFocus() else list.requestFocus(FocusDirection.Enter) }
    }

    if (removing != null) {
        FlyoutNote("Remove ${removing.label}? Its games leave the list; pinned games come back when the folder does.")
        FlyoutItem(MetroIcons.Trash, "Remove folder") {
            scope.launch { roms.removeRoot(removing.treeUri) }
            onRemoving(null)
        }
        Box(Modifier.focusRequester(cancel)) {
            FlyoutItem(MetroIcons.Previous, "Cancel") { onRemoving(null) }
        }
        return
    }

    // B on the confirmation returns here: [list] re-enters focus so the removed row takes nothing with it.
    Box(Modifier.focusRequester(list)) {
        // Removing a root drops its row: a shrinking row count re-enters focus instead of losing it.
        FocusRefuge(roots.size + systems.size + 1) {
            FlyoutSection("Game folders")
            if (roots.isEmpty()) FlyoutNote("No game folders yet.")
            roots.forEach { root ->
                key(root.treeUri) {
                    Box(Modifier.alpha(if (root.available) 1f else UNAVAILABLE_ALPHA)) {
                        FlyoutItem(MetroIcons.Trash, root.label, "${rootSummary(root)} · Select to remove") { onRemoving(root) }
                    }
                }
            }
            FlyoutItem(MetroIcons.Download, "Add folder…", addFolder)
            if (addFailed) FlyoutNote("That folder could not be read. Add a folder on the SD card or in shared storage.")

            FlyoutSection("Systems")
            if (systems.isEmpty()) FlyoutNote("No games found yet.")
            systems.forEach { status ->
                val gameCount = if (status.games == 1) "1 game" else "${status.games} games"
                key(status.def.id) {
                    if (status.installed.isEmpty()) {
                        FlyoutNote("${status.def.name} · $gameCount · no emulator installed")
                    } else {
                        FlyoutChoice(
                            label = "${status.def.name} · $gameCount",
                            options = status.installed.map { it.id to it.label },
                            // No explicit default resolves to the first installed emulator, so that is what is shown.
                            selected = status.default?.id ?: status.installed.firstOrNull()?.id,
                        ) { id ->
                            status.installed.firstOrNull { it.id == id }?.let { emulator ->
                                scope.launch { roms.setSystemDefault(status.def.id, emulator) }
                            }
                        }
                    }
                }
            }
            if (unlaunchable > 0) {
                FlyoutNote(
                    if (unlaunchable == 1) "1 game needs an emulator" else "$unlaunchable games need an emulator",
                )
            }

            FlyoutItem(label = "Refresh", leading = { RefreshGlyph(it, scanning) }) {
                scope.launch { roms.refresh() }
            }
            if (scanning) FlyoutNote("Scanning…")

            FlyoutSection("Definitions")
            FocusCell(Modifier.fillMaxWidth(), onConfirm = {}) {
                FlyoutNote("Built in: assets/emulators/default.ini")
            }
            roots.firstOrNull()?.let { root ->
                FocusCell(Modifier.fillMaxWidth(), onConfirm = {}) {
                    FlyoutNote("Overlay: ${overlayPath(root)}")
                }
            }
            if (errors.isEmpty()) {
                FocusCell(Modifier.fillMaxWidth(), onConfirm = {}) {
                    FlyoutNote("No definition errors.")
                }
            } else {
                FocusCell(Modifier.fillMaxWidth(), onConfirm = {}) {
                    FlyoutNote(if (errors.size == 1) "1 error" else "${errors.size} errors")
                }
                errors.take(3).forEach { error ->
                    FocusCell(Modifier.fillMaxWidth(), onConfirm = {}) {
                        FlyoutNote("${error.source}, line ${error.line}: ${error.message}")
                    }
                }
            }
        }
    }
}

/** The overlay's file path in [root]: its raw path plus the Metro folder, else just the tree's label. */
private fun overlayPath(root: RomRoot): String =
    rootPath(root)?.let { "$it/Metro/emulators.ini" } ?: "Metro/emulators.ini in ${root.label}"

/** The root's raw filesystem path, when its tree id names one. */
private fun rootPath(root: RomRoot): String? = runCatching {
    val uri = Uri.parse(root.treeUri)
    externalStoragePath(DocumentsContract.getTreeDocumentId(uri), authority = uri.authority)
}.getOrNull()

/** The folder's raw path when the tree id names one, else a plain "not available" for a root whose card is out. */
private fun rootSummary(root: RomRoot): String {
    val path = rootPath(root)
    return when {
        !root.available -> path?.let { "$it · Not available" } ?: "Not available"
        path != null -> path
        else -> root.treeUri
    }
}

/** The Refresh glyph, turned while [spinning]; the row itself stays the usual 30 px icon slot. */
@Composable
private fun RefreshGlyph(modifier: Modifier, spinning: Boolean) {
    if (spinning) {
        val transition = rememberInfiniteTransition(label = "refresh")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 900, easing = LinearEasing)),
            label = "refresh-angle",
        )
        RefreshImage(modifier.rotate(angle))
    } else {
        RefreshImage(modifier)
    }
}

@Composable
private fun RefreshImage(modifier: Modifier) {
    Image(
        imageVector = MetroIcons.Refresh,
        contentDescription = null,
        colorFilter = ColorFilter.tint(Metro.Colors.TextPrimary),
        modifier = modifier.size(Metro.Dimens.MenuIcon),
    )
}

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun EmulatorsPagePreview() = PreviewHost { LauncherSettingsFlyoutAt(SettingsPage.EMULATORS) {} }
