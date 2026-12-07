package app.metro.launcher.ui.collection

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.ui.components.whileAtLeast
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.ArtChoice
import app.metro.launcher.core.ArtResult
import app.metro.launcher.core.ArtShape
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.ui.components.FlyoutChoice
import app.metro.launcher.ui.components.MenuRow
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.artPlaceholder
import app.metro.launcher.ui.guide.FlyoutNote
import app.metro.launcher.ui.guide.FocusCell
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.launch

/** Shapes offered by the picker: wide covers wide tiles and the hero, square covers square tiles. */
private val SHAPES = listOf(ArtShape.WIDE to "Wide", ArtShape.SQUARE to "Square")

private val GRID_GAP = 12.dp

/** Tallest the thumbnail grid gets before it scrolls, so the menu stays on a 1080 screen. */
private val GRID_MAX_HEIGHT = 330.dp

/**
 * The app menu's "Change art" page, laid out in the menu's actions slot: a shape choice (once there is a result), a
 * D-pad grid of SteamGridDB thumbnails (loaded through the remote image cache) and "Use app icon". Choices are
 * fetched only while Metro is resumed. Without a usable key it offers "Set up from phone" ([onLanSetup]) when
 * [lanSetupOn], else says where to turn that on, plus Retry (also offline); a key change searches again by itself. While a pick downloads, further picks are
 * ignored. [onDone] runs after a choice or a reset has been written.
 */
@Composable
internal fun ArtPickerPage(entry: AppEntry, onDone: () -> Unit, lanSetupOn: Boolean, onLanSetup: () -> Unit) {
    val graph = LocalAppGraph.current
    val gameArt = graph.gameArt
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var shape by remember { mutableStateOf(ArtShape.WIDE) }
    var failed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    // Once shown, the Shape row stays while another shape loads, so the row that has focus never disappears.
    var shapeShown by remember { mutableStateOf(false) }
    // A key saved meanwhile (from the phone, over the menu) starts a new search by itself.
    val hasKey by gameArt.hasKey.collectAsStateWithLifecycle()
    val result by produceState<ArtResult?>(null, entry.key, shape, attempt, hasKey) {
        value = null
        lifecycle.whileAtLeast(Lifecycle.State.RESUMED) {
            if (value == null) value = gameArt.choices(entry, shape)
        }
    }
    val r = result
    LaunchedEffect(r) {
        if (r is ArtResult.Ok || r == ArtResult.NotFound) shapeShown = true
    }

    Column(Modifier.fillMaxWidth().focusGroup()) {
        if (shapeShown) {
            FlyoutChoice("Shape", SHAPES, shape) {
                if (downloading) return@FlyoutChoice
                failed = false
                shape = it
            }
        }
        when (r) {
            null -> FlyoutNote("Looking for art…")
            ArtResult.NoKey -> {
                FlyoutNote("Game art needs your SteamGridDB key. Add it from your phone.")
                SetUpFromPhone(lanSetupOn, onLanSetup)
                MenuRow(MetroIcons.Refresh, "Retry") { attempt++ }
            }
            ArtResult.BadKey -> {
                FlyoutNote("SteamGridDB refused your key. Add a new one from your phone.")
                SetUpFromPhone(lanSetupOn, onLanSetup)
                MenuRow(MetroIcons.Refresh, "Retry") { attempt++ }
            }
            ArtResult.Offline -> {
                FlyoutNote("Can't reach SteamGridDB right now.")
                MenuRow(MetroIcons.Refresh, "Retry") { attempt++ }
            }
            ArtResult.NotFound -> FlyoutNote("No art found for ${entry.label}.")
            is ArtResult.Ok -> {
                when {
                    downloading -> FlyoutNote("Downloading…")
                    failed -> FlyoutNote("That image didn't download. Try another.")
                }
                if (r.choices.isEmpty()) {
                    FlyoutNote("No artwork found for this game.")
                } else {
                    ChoiceGrid(
                        r.choices,
                        shape,
                        modifier = Modifier.graphicsLayer { alpha = if (downloading) 0.4f else 1f },
                    ) { choice ->
                        if (downloading) return@ChoiceGrid
                        downloading = true
                        failed = false
                        scope.launch {
                            val ok = gameArt.choose(entry.key, shape, choice)
                            downloading = false
                            if (ok) onDone() else failed = true
                        }
                    }
                }
            }
        }
        MenuRow(MetroIcons.Image, "Use app icon") {
            if (downloading) return@MenuRow
            scope.launch {
                gameArt.reset(entry.key)
                onDone()
            }
        }
    }
}

/** The one way to add a key: the "Set up from phone" page, or where to turn it on when that feature is off. */
@Composable
private fun SetUpFromPhone(on: Boolean, onLanSetup: () -> Unit) {
    if (on) {
        MenuRow(MetroIcons.Phone, "Set up from phone", onLanSetup)
    } else {
        FlyoutNote("Turn on \"Set up from phone\" in Launcher settings, Features, then come back here.")
    }
}

@Composable
private fun ChoiceGrid(choices: List<ArtChoice>, shape: ArtShape, modifier: Modifier = Modifier, onChoose: (ArtChoice) -> Unit) {
    val columns = if (shape == ArtShape.SQUARE) 3 else 2
    val cellW = (Metro.Dimens.MenuWidth - Metro.Dimens.MenuInset * 2 - GRID_GAP * (columns - 1)) / columns
    val cellH = cellW * (shape.h.toFloat() / shape.w)
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(max = GRID_MAX_HEIGHT)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Metro.Dimens.MenuInset, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(GRID_GAP),
    ) {
        choices.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                row.forEach { choice -> Thumbnail(choice, cellW, cellH) { onChoose(choice) } }
                repeat(columns - row.size) { Spacer(Modifier.size(cellW, cellH)) }
            }
        }
    }
}

@Composable
private fun Thumbnail(choice: ArtChoice, w: Dp, h: Dp, onConfirm: () -> Unit) {
    val images = LocalAppGraph.current.images
    val density = LocalDensity.current
    val wPx = with(density) { w.roundToPx() }
    val hPx = with(density) { h.roundToPx() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val bitmap by produceState<ImageBitmap?>(null, choice.thumbUrl, wPx, hPx) {
        // Never downloads in a game: leaving RESUMED cancels the load, and it resumes (if still missing) on return.
        lifecycle.whileAtLeast(Lifecycle.State.RESUMED) {
            if (value == null) value = images.load(choice.thumbUrl, wPx, hPx)
        }
    }
    FocusCell(Modifier.size(w, h).background(artPlaceholder()), onConfirm = onConfirm) {
        bitmap?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}
