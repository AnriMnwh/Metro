package app.metro.phone.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.metro.core.model.UiSound
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.ScreenPosture
import app.metro.phone.ui.components.computeWallpaperPlacement
import app.metro.phone.ui.components.decodeBoundedWallpaper
import app.metro.phone.ui.components.generateMetroCanvasWallpaper
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.PhoneType
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Interactive Wallpaper Crop, Pan & Zoom Adjuster.
 * Opens automatically when picking a wallpaper (or on-demand from Theme Settings) for either the
 * Folded/Cover posture or the Unfolded/Inner posture.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WallpaperAdjustOverlay(
    prefs: PhonePrefs,
    targetPosture: ScreenPosture,
    onPickAnother: (ScreenPosture) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()

    val isInner = targetPosture == ScreenPosture.UNFOLDED_INNER
    val targetFile = remember(targetPosture) { graph.settings.wallpaperFileFor(targetPosture) }
    val hasCustom = if (isInner) prefs.hasInnerWallpaper else prefs.hasWallpaper
    val version = if (isInner) prefs.innerWallpaperVersion else prefs.wallpaperVersion

    var zoom by remember(targetPosture, version) {
        mutableFloatStateOf((if (isInner) prefs.innerWallpaperZoom else prefs.wallpaperZoom).coerceIn(1f, 3f))
    }
    var panX by remember(targetPosture, version) {
        mutableFloatStateOf((if (isInner) prefs.innerWallpaperPanX else prefs.wallpaperPanX).coerceIn(0f, 1f))
    }
    var panY by remember(targetPosture, version) {
        mutableFloatStateOf((if (isInner) prefs.innerWallpaperPanY else prefs.wallpaperPanY).coerceIn(0f, 1f))
    }
    var dim by remember(targetPosture, version) {
        mutableFloatStateOf(prefs.wallpaperDim.coerceIn(0f, 0.85f))
    }
    var showTileGrid by remember { mutableStateOf(true) }
    var frameW by remember { mutableIntStateOf(1080) }
    var frameH by remember { mutableIntStateOf(1920) }

    var previewBmp by remember { mutableStateOf<ImageBitmap?>(null) }
    val accentArgb = scheme.accent.toArgb()
    LaunchedEffect(targetFile.path, hasCustom, version, accentArgb) {
        previewBmp = withContext(Dispatchers.IO) {
            val raw = if (hasCustom && targetFile.isFile) {
                decodeBoundedWallpaper(targetFile, maxSide = 2048)
            } else {
                generateMetroCanvasWallpaper(accentArgb)
            }
            raw?.asImageBitmap()
        }
    }

    BackHandler(onBack = onClose)

    val topInset = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val postureHeading = when {
        !prefs.separateFoldedUnfoldedWallpapers -> "adjust wallpaper"
        isInner -> "unfolded wallpaper"
        else -> "folded wallpaper"
    }
    val postureBadge = when {
        !prefs.separateFoldedUnfoldedWallpapers -> "SHARED WALLPAPER · PINCH TO ZOOM · DRAG TO FRAME"
        isInner -> "UNFOLDED / INNER SCREEN · PINCH TO ZOOM · DRAG TO FRAME"
        else -> "FOLDED / COVER SCREEN · PINCH TO ZOOM · DRAG TO FRAME"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(top = topInset + 6.dp),
    ) {
        // Header bar
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                BasicText(postureBadge, style = PhoneType.SectionLabel.copy(color = scheme.accent))
                BasicText(postureHeading, style = PhoneType.Pivot81.copy(color = Color.White))
            }
            MetroOutlineChip(
                text = if (showTileGrid) "grid: on" else "grid: off",
                selected = showTileGrid,
                onClick = { showTileGrid = !showTileGrid },
            )
        }

        // Interactive framing canvas matching the target posture's natural aspect ratio
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            val previewAspect = if (isInner) 0.96f else 0.46f
            Box(
                Modifier
                    .fillMaxHeight()
                    .aspectRatio(previewAspect, matchHeightConstraintsFirst = true)
                    .background(Color(0xFF101010))
                    .border(2.dp, scheme.accent)
                    .onSizeChanged { sz ->
                        if (sz.width > 0) frameW = sz.width
                        if (sz.height > 0) frameH = sz.height
                    }
                    .pointerInput(previewBmp, frameW, frameH) {
                        val bmp = previewBmp ?: return@pointerInput
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            val nextZoom = (zoom * gestureZoom).coerceIn(1f, 3f)
                            val p = computeWallpaperPlacement(
                                bmpW = bmp.width,
                                bmpH = bmp.height,
                                viewportW = frameW.toFloat(),
                                viewportH = frameH.toFloat(),
                                zoom = nextZoom,
                                panX = panX,
                                panY = panY,
                                enableParallax = true,
                            )
                            val maxPanX = (p.scaledW - frameW.toFloat()).coerceAtLeast(1f)
                            val maxPanY = (p.scaledH - frameH.toFloat()).coerceAtLeast(1f)
                            zoom = nextZoom
                            panX = (panX - pan.x / maxPanX).coerceIn(0f, 1f)
                            panY = (panY - pan.y / maxPanY).coerceIn(0f, 1f)
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val bmp = previewBmp ?: return@Canvas
                    val placement = computeWallpaperPlacement(
                        bmpW = bmp.width,
                        bmpH = bmp.height,
                        viewportW = size.width,
                        viewportH = size.height,
                        zoom = zoom,
                        panX = panX,
                        panY = panY,
                        scrollOffsetPx = 0f,
                        pagerFraction = 0f,
                        enableParallax = true,
                    )
                    clipRect {
                        drawImage(
                            image = bmp,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(bmp.width, bmp.height),
                            dstOffset = IntOffset(
                                x = (-placement.originLeftInScaled).roundToInt(),
                                y = (-placement.originTopInScaled).roundToInt(),
                            ),
                            dstSize = IntSize(
                                width = placement.scaledW.roundToInt().coerceAtLeast(1),
                                height = placement.scaledH.roundToInt().coerceAtLeast(1),
                            ),
                        )
                        if (dim > 0.01f) {
                            drawRect(Color.Black.copy(alpha = dim))
                        }
                        if (showTileGrid) {
                            // Subtle WP 8.1 cutout tile framing guide
                            val cols = if (isInner) 6 else 3
                            val gap = size.width * 0.022f
                            val pad = size.width * 0.03f
                            val cellW = (size.width - pad * 2f - gap * (cols - 1)) / cols
                            var y = pad
                            var row = 0
                            while (y + cellW * 0.5f < size.height - pad) {
                                var c = 0
                                while (c < cols) {
                                    val span = if ((row % 3 == 1) && c == 0 && cols >= 3) 2 else 1
                                    val w = cellW * span + gap * (span - 1)
                                    val x = pad + c * (cellW + gap)
                                    drawRect(
                                        color = Color.White.copy(alpha = 0.42f),
                                        topLeft = Offset(x, y),
                                        size = Size(w, cellW),
                                        style = Stroke(width = 1.5f),
                                    )
                                    c += span
                                }
                                y += cellW + gap
                                row++
                            }
                        }
                    }
                }
            }
        }

        // Bottom flat Metro control dock
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF141414))
                .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = navBottom + 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetroOutlineChip("zoom −", selected = false, onClick = {
                    zoom = (zoom - 0.25f).coerceIn(1f, 3f)
                })
                MetroOutlineChip("${(zoom * 100).roundToInt()}% · reset", selected = false, onClick = {
                    zoom = 1f
                    panX = 0.5f
                    panY = 0.5f
                })
                MetroOutlineChip("zoom +", selected = false, onClick = {
                    zoom = (zoom + 0.25f).coerceIn(1f, 3f)
                })
                MetroOutlineChip("dim ${(dim * 100).roundToInt()}% −", selected = false, onClick = {
                    dim = (dim - 0.10f).coerceIn(0f, 0.70f)
                })
                MetroOutlineChip("dim +", selected = false, onClick = {
                    dim = (dim + 0.10f).coerceIn(0f, 0.70f)
                })
                MetroOutlineChip("pick photo", selected = false, onClick = {
                    onPickAnother(targetPosture)
                })
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetroOutlineChip("cancel", selected = false, onClick = {
                    graph.sounds.play(UiSound.BACK)
                    onClose()
                })
                MetroOutlineChip("apply wallpaper ✓", selected = true, onClick = {
                    graph.sounds.play(UiSound.SELECT)
                    scope.launch {
                        graph.settings.updateWallpaperTransform(targetPosture, zoom, panX, panY, dim)
                        onClose()
                    }
                })
            }
        }
    }
}
