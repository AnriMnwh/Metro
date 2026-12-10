package app.metro.launcher.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.metro.core.ui.TileTextColor
import app.metro.core.ui.resolveTileContentColor
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.SoundPlayer
import app.metro.launcher.core.UiSound
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.focusReturnPoint
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalTileAlpha
import app.metro.launcher.ui.theme.LocalTileTextColor
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The basic Metro tile: square corners, [background], optional bottom-left [label] (up to two lines), and the 3 px
 * white focus frame in the gutter around it. A / tap → [onClick]; Start / long-press → [onMenu].
 * [seeThrough] tiles multiply their background alpha by LocalTileAlpha (accent tiles over a backdrop); art tiles pass
 * false and stay opaque. Size and position come from [modifier]; put focus modifiers such as `focusMemory` in it.
 */
@Composable
fun MetroTile(
    modifier: Modifier,
    label: String?,
    onClick: () -> Unit,
    onMenu: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    background: Color = LocalAccent.current,
    seeThrough: Boolean = true,
    labelScrim: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) = MetroTileImpl(modifier, label, onClick, onMenu, focusRequester, background, seeThrough, UiSound.SELECT, labelScrim = labelScrim, content = content)

@Composable
internal fun MetroTileImpl(
    modifier: Modifier,
    label: String?,
    onClick: () -> Unit,
    onMenu: (() -> Unit)?,
    focusRequester: FocusRequester?,
    background: Color,
    seeThrough: Boolean,
    clickSound: UiSound,
    previewFocused: Boolean = false,
    labelScrim: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val alpha = if (seeThrough) LocalTileAlpha.current else 1f
    Box(
        modifier
            .then(
                rememberMetroInput(
                    onClick = onClick, onMenu = onMenu, focusRequester = focusRequester, clickSound = clickSound,
                    frame = FrameStyle.Outside, pressScale = true, previewFocused = previewFocused,
                ),
            )
            .clipToBounds()
            .background(background.copy(alpha = background.alpha * alpha)),
    ) {
        content()
        if (label != null) TileLabel(label, onLight = isLightTile(background, alpha), scrim = labelScrim)
    }
}

private val TileLabelScrim = Brush.verticalGradient(listOf(Color.Transparent, Color(0xC0000000)))
private val TileLabelLightScrim = Brush.verticalGradient(listOf(Color.Transparent, Color(0xC0FFFFFF)))

/**
 * A tile's bottom-left label: 24 Regular, two lines, inset 18 / 15; dark on light tiles, or forced white/black via
 * [LocalTileTextColor]. When [scrim] is true (full-bleed artwork), a bottom gradient scrim is drawn behind the text
 * so busy art remains legible.
 */
@Composable
internal fun BoxScope.TileLabel(label: String, onLight: Boolean, scrim: Boolean = false) {
    val textMode = LocalTileTextColor.current
    if (scrim) {
        val textColor = resolveTileContentColor(textMode, Metro.Colors.TextPrimary)
        val scrimBrush = if (textMode == TileTextColor.BLACK) TileLabelLightScrim else TileLabelScrim
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(scrimBrush)
                .padding(
                    start = Metro.Dimens.TileLabelStart,
                    end = Metro.Dimens.TileLabelStart,
                    top = 24.dp,
                    bottom = Metro.Dimens.TileLabelBottom,
                ),
        ) {
            BasicText(
                text = label,
                style = Metro.Type.TileLabel.copy(color = textColor),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }
    val autoColor = if (onLight) LabelOnLight else Metro.Colors.TextPrimary
    val style = Metro.Type.TileLabel.copy(color = resolveTileContentColor(textMode, autoColor))
    BasicText(
        text = label,
        style = style,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = Metro.Dimens.TileLabelStart, end = Metro.Dimens.TileLabelStart, bottom = Metro.Dimens.TileLabelBottom),
    )
}

/** Where the focus frame goes: in the gutter around a tile, or just inside a list row, menu row or card. */
internal enum class FrameStyle { Outside, Inside }

/**
 * Everything that makes an element a Metro control, as one modifier: focus (with [focusRequester] and a flyout return
 * point), the FOCUS sound and frame fade, controller actions (A → [onClick], Start → [onMenu], X → [onX]), touch
 * (tap, long-press = menu) and the 0.97 press scale when [pressScale].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberMetroInput(
    onClick: () -> Unit,
    onMenu: (() -> Unit)? = null,
    onX: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    clickSound: UiSound = UiSound.SELECT,
    frame: FrameStyle = FrameStyle.Outside,
    pressScale: Boolean = true,
    previewFocused: Boolean = false,
): Modifier {
    val sounds = LocalAppGraph.current.sounds
    val feedback = rememberFocusFeedback(sounds)
    val scope = rememberCoroutineScope()
    val press = remember { Animatable(1f) }
    val interactions = remember { MutableInteractionSource() }
    val currentClick = rememberUpdatedState(onClick)
    if (pressScale) {
        LaunchedEffect(interactions) {
            interactions.interactions.collect {
                when (it) {
                    is PressInteraction.Press -> launch { press.animateTo(Metro.Motion.PressScale, pressSpec) }
                    is PressInteraction.Release, is PressInteraction.Cancel -> launch { press.animateTo(1f, pressSpec) }
                }
            }
        }
    }
    val click = remember(sounds, clickSound) {
        {
            sounds.play(clickSound)
            currentClick.value()
        }
    }
    return Modifier
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .focusReturnPoint()
        .onFocusChanged(feedback::onFocusChanged)
        .padInput { action ->
            when (action) {
                PadAction.CONFIRM -> {
                    if (pressScale) {
                        scope.launch {
                            press.animateTo(Metro.Motion.PressScale, pressSpec)
                            press.animateTo(1f, pressSpec)
                        }
                    }
                    click()
                    true
                }
                PadAction.MENU -> onMenu?.let { it(); true } ?: false
                PadAction.X -> onX?.let { it(); true } ?: false
                else -> false
            }
        }
        .then(
            if (pressScale) Modifier.graphicsLayer {
                scaleX = press.value
                scaleY = press.value
            } else Modifier,
        )
        .drawWithContent {
            drawContent()
            drawFocusFrame(if (previewFocused) 1f else feedback.ring.value, frame)
        }
        .combinedClickable(
            interactionSource = interactions,
            indication = null,
            onLongClick = onMenu,
            onClick = click,
        )
}

private val pressSpec = tween<Float>(Metro.Motion.PressMs, easing = Metro.Motion.Standard)
private const val LIGHT_TILE = 0.30f
internal val LabelOnLight = Color.Black.copy(alpha = 0.87f)

/** True when white text on [background] (at [alpha] tile opacity) would be hard to read: yellow, orange and cyan accents. */
internal fun isLightTile(background: Color, alpha: Float): Boolean =
    background.luminance() * background.alpha * alpha > LIGHT_TILE

/** Text and glyph colour for anything drawn on [background]: dark on light accents, white otherwise. */
internal fun contentOnAccent(background: Color, alpha: Float = 1f): Color =
    if (isLightTile(background, alpha)) LabelOnLight else Metro.Colors.TextPrimary

/** Tile foreground colour respecting the user's uniform [LocalTileTextColor] preference. */
@Composable
internal fun tileContentColor(background: Color, alpha: Float = 1f): Color =
    resolveTileContentColor(LocalTileTextColor.current, contentOnAccent(background, alpha))

/** Focus frame fade plus the FOCUS sound, shared by tiles, rows and flyout rows. Reads happen in draw, not composition. */
@Stable
internal class FocusFeedback(private val sounds: SoundPlayer, private val scope: CoroutineScope) {
    val ring = Animatable(0f)
    private var focused = false

    fun onFocusChanged(state: FocusState) {
        if (state.isFocused == focused) return
        focused = state.isFocused
        if (focused) {
            if (FocusQuiet.shouldTick()) sounds.play(UiSound.FOCUS)
            scope.launch { ring.animateTo(1f, tween(Metro.Motion.FocusFadeMs, easing = LinearEasing)) }
        } else {
            scope.launch { ring.snapTo(0f) }
        }
    }
}

@Composable
internal fun rememberFocusFeedback(sounds: SoundPlayer): FocusFeedback {
    val scope = rememberCoroutineScope()
    return remember(sounds, scope) { FocusFeedback(sounds, scope) }
}

/**
 * The 3 px white focus frame, square corners, no keyline. [FrameStyle.Outside] puts its inner edge 3 px outside the
 * element so it exactly fills the 6 px gutter; [FrameStyle.Inside] draws it just inside the bounds.
 */
internal fun DrawScope.drawFocusFrame(alpha: Float, style: FrameStyle) {
    if (alpha <= 0f) return
    val w = Metro.Dimens.FocusFrame.toPx()
    val centre = when (style) {
        FrameStyle.Outside -> -(Metro.Dimens.FocusFrameOffset.toPx() + w / 2)
        FrameStyle.Inside -> w / 2
    }
    drawRect(
        color = Metro.Colors.FocusFrame,
        topLeft = Offset(centre, centre),
        size = Size(size.width - 2 * centre, size.height - 2 * centre),
        alpha = alpha,
        style = Stroke(w),
    )
}

@Preview(widthDp = 520, heightDp = 260, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun MetroTilePreview() = PreviewHost {
    Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(Metro.Dimens.TileGap)) {
        MetroTile(Modifier.size(210.dp), label = "Unfocused", onClick = {}) {}
        MetroTileImpl(
            Modifier.size(210.dp), "Focused tile with a two-line label", {}, null, null, LocalAccent.current, true,
            UiSound.SELECT, previewFocused = true,
        ) {}
    }
}
