package app.metro.launcher.ui.components

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.UiSound
import app.metro.launcher.input.focusReturnPoint
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.Metro
import kotlin.math.roundToInt

/** A 96-high flyout row in the menu layout (30 px glyph at 33, label at 87), unfilled. A / tap → [onClick]. */
@Composable
fun FlyoutItem(icon: ImageVector, label: String, onClick: () -> Unit) =
    MenuRowLayout(
        icon, label, Metro.Dimens.MenuRowHeight, Color.Transparent,
        rememberMetroInput(onClick, frame = FrameStyle.Inside, pressScale = false),
    )

/** [FlyoutItem] with [leading] (for example an app icon) in the glyph slot; [leading] must apply its modifier. */
@Composable
fun FlyoutItem(label: String, leading: @Composable (Modifier) -> Unit, onClick: () -> Unit) =
    MenuRowLayout(
        label, Metro.Dimens.MenuRowHeight, Color.Transparent,
        rememberMetroInput(onClick, frame = FrameStyle.Inside, pressScale = false), leading = leading,
    )

/**
 * [FlyoutItem] with a second, secondary line ([summary]) under the label, inside the focusable row. The row grows to
 * fit both, so a value that would not share one line with its label stays readable.
 */
@Composable
fun FlyoutItem(icon: ImageVector, label: String, summary: String, onClick: () -> Unit) {
    val sounds = LocalAppGraph.current.sounds
    FlyoutRow(Metro.Dimens.MenuRowHeight, onConfirm = { sounds.play(UiSound.SELECT); onClick() }, wrap = true) {
        RowIcon(icon)
        Column(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth()
                .padding(start = Metro.Dimens.MenuLabelX, end = Metro.Dimens.MenuInset, top = 14.dp, bottom = 14.dp),
        ) {
            BasicText(
                text = label,
                style = Metro.Type.MenuLabel,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary.isNotEmpty()) {
                BasicText(
                    text = summary,
                    style = Metro.Type.ListSubLine,
                    maxLines = 2,
                    softWrap = true,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/**
 * 0..1 slider row with an accent value bar. D-pad ←/→ steps by 1/16 (key repeat keeps stepping); tap or drag on
 * the bar sets it directly. [onChange] receives the new value; [value] should follow it.
 */
@Composable
fun FlyoutSlider(icon: ImageVector, label: String, value: Float, onChange: (Float) -> Unit) {
    val sounds = LocalAppGraph.current.sounds
    val accent = LocalAccent.current
    // The source of truth may lag (system settings round-trip), so steps build on the last value sent.
    var shown by remember(value) { mutableFloatStateOf(value.coerceIn(0f, 1f)) }
    fun set(v: Float) {
        val n = v.coerceIn(0f, 1f)
        if (n == shown) return
        shown = n
        sounds.play(UiSound.FOCUS)
        onChange(n)
    }
    fun step(delta: Int) = set(((shown * STEPS).roundToInt() + delta).coerceIn(0, STEPS) / STEPS.toFloat())
    // Pointer handlers outlive recompositions; route them through the latest setter.
    val setLatest by rememberUpdatedState<(Float) -> Unit> { set(it) }

    FlyoutRow(
        height = Metro.Dimens.MenuRowHeight,
        onConfirm = null,
        onKey = { e ->
            val delta = when (e.nativeKeyEvent.keyCode) {
                NativeKeyEvent.KEYCODE_DPAD_LEFT -> -1
                NativeKeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> 0
            }
            if (delta != 0 && e.nativeKeyEvent.action == NativeKeyEvent.ACTION_DOWN) step(delta)
            delta != 0
        },
    ) {
        RowIcon(icon)
        Row(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(start = Metro.Dimens.MenuLabelX, end = Metro.Dimens.MenuInset, top = 14.dp),
        ) {
            BasicText(
                text = label,
                style = Metro.Type.MenuLabel,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            BasicText(
                text = "${(shown * 100).roundToInt()}",
                style = Metro.Type.MenuLabel.copy(color = Metro.Colors.TextSecondary),
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
        var barWidth by remember { mutableIntStateOf(1) }
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(start = Metro.Dimens.MenuLabelX, end = Metro.Dimens.MenuInset)
                .offset(y = 50.dp)
                .fillMaxWidth()
                .height(32.dp)
                .onSizeChanged { barWidth = it.width.coerceAtLeast(1) }
                // Pointer positions snap to the D-pad's 1/STEPS grid, so a drag reports at most STEPS changes, not one per move.
                .pointerInput(Unit) { detectTapGestures { setLatest(snapToStep(it.x / barWidth)) } }
                .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> setLatest(snapToStep(change.position.x / barWidth)) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(BAR).background(Track))
            Box(Modifier.fillMaxWidth(shown).height(BAR).background(accent))
        }
    }
}

private fun snapToStep(v: Float): Float = (v.coerceIn(0f, 1f) * STEPS).roundToInt() / STEPS.toFloat()

/**
 * A labelled row of options. ←/→ moves the white cursor, A / tap selects; the selected option is filled with the
 * accent. [selected] null means none is selected (for example an unreadable setting).
 */
@Composable
fun <T> FlyoutChoice(label: String, options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit) {
    val sounds = LocalAppGraph.current.sounds
    val accent = LocalAccent.current
    val selectedIndex = options.indexOfFirst { it.first == selected }
    var cursor by remember(selectedIndex, options.size) { mutableIntStateOf(selectedIndex.coerceAtLeast(0)) }
    fun pick(i: Int) {
        if (i !in options.indices) return
        cursor = i
        sounds.play(UiSound.SELECT)
        onSelect(options[i].first)
    }
    FlyoutRow(
        height = 140.dp,
        onConfirm = { pick(cursor) },
        onKey = { e ->
            val delta = when (e.nativeKeyEvent.keyCode) {
                NativeKeyEvent.KEYCODE_DPAD_LEFT -> -1
                NativeKeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> 0
            }
            if (delta != 0 && e.nativeKeyEvent.action == NativeKeyEvent.ACTION_DOWN) {
                val next = (cursor + delta).coerceIn(0, options.lastIndex.coerceAtLeast(0))
                if (next != cursor) {
                    cursor = next
                    sounds.play(UiSound.FOCUS)
                }
            }
            delta != 0
        },
    ) { focused ->
        BasicText(
            text = label,
            style = Metro.Type.MenuLabel,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart).padding(start = Metro.Dimens.MenuInset, top = 14.dp),
        )
        Row(
            Modifier
                .align(Alignment.TopStart)
                .padding(start = Metro.Dimens.MenuInset, end = Metro.Dimens.MenuInset)
                .offset(y = 58.dp)
                .fillMaxWidth()
                .height(60.dp),
            horizontalArrangement = Arrangement.spacedBy(Metro.Dimens.TileGap),
        ) {
            options.forEachIndexed { i, (_, text) ->
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(if (i == selectedIndex) accent else ChipIdle)
                        .then(if (focused && i == cursor) Modifier.border(Metro.Dimens.FocusFrame, Metro.Colors.FocusFrame) else Modifier)
                        .focusProperties { canFocus = false }
                        .clickable(remember { MutableInteractionSource() }, indication = null) { pick(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = text,
                        // 22 px so the longest option ("Nebula", "Performance") fits a chip of a four-way choice.
                        style = Metro.Type.TileLabel.copy(
                            fontSize = CHIP_LABEL_SIZE,
                            textAlign = TextAlign.Center,
                            color = if (i == selectedIndex) contentOnAccent(accent) else Metro.Colors.TextPrimary,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * On/off row in the Windows 8 style: label left, "On"/"Off" and a square switch right. A / tap flips it. [summary]
 * makes it a two-line row with the explanation inside the focusable row, so it is on screen whenever the row is.
 * [enabled] false dims the row and ignores A (it stays focusable so its summary can be read).
 */
@Composable
fun FlyoutToggle(
    label: String,
    checked: Boolean,
    summary: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
) {
    val sounds = LocalAppGraph.current.sounds
    val accent = LocalAccent.current
    FlyoutRow(
        Metro.Dimens.MenuRowHeight,
        onConfirm = { if (enabled) { sounds.play(UiSound.SELECT); onToggle(!checked) } },
        wrap = summary != null,
        modifier = modifier,
    ) {
        Column(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth()
                .padding(
                    start = Metro.Dimens.MenuInset,
                    end = Metro.Dimens.MenuInset,
                    top = if (summary != null) 18.dp else 0.dp,
                    bottom = if (summary != null) 18.dp else 0.dp,
                ),
        ) {
            // A locked row dims its title and switch; the summary stays readable (it says why it is locked).
            Row(
                Modifier.fillMaxWidth().alpha(if (enabled) 1f else DISABLED_ALPHA),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    text = label,
                    style = Metro.Type.MenuLabel,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                BasicText(
                    text = if (checked) "On" else "Off",
                    style = Metro.Type.MenuLabel.copy(color = Metro.Colors.TextSecondary),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Box(Modifier.size(88.dp, 36.dp).border(2.dp, Metro.Colors.TextPrimary).padding(5.dp)) {
                    if (checked) Box(Modifier.fillMaxSize().background(accent))
                    Box(
                        Modifier
                            .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                            .width(16.dp)
                            .fillMaxHeight()
                            .background(Metro.Colors.TextPrimary),
                    )
                }
            }
            if (summary != null) {
                BasicText(text = summary, style = Metro.Type.ListSubLine, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** Upper-case section header between flyout rows. */
@Composable
fun FlyoutSection(title: String) {
    BasicText(
        text = title.uppercase(),
        style = Metro.Type.SectionHeader,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.padding(start = Metro.Dimens.MenuInset, end = Metro.Dimens.MenuInset, top = 28.dp, bottom = 10.dp),
    )
}

/**
 * Focusable full-width row with the 3 px focus frame inside its bounds. [onConfirm] null makes it focusable but not
 * clickable; [onKey] sees key events before the row's own handling (D-pad ←/→ for sliders and choices). [wrap] makes
 * [height] a minimum, so the row grows with its content.
 */
@Composable
private fun FlyoutRow(
    height: Dp,
    onConfirm: (() -> Unit)?,
    onKey: ((KeyEvent) -> Boolean)? = null,
    wrap: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val feedback = rememberFocusFeedback(LocalAppGraph.current.sounds)
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .fillMaxWidth()
            .then(if (wrap) Modifier.heightIn(min = height) else Modifier.height(height))
            .focusReturnPoint()
            .onFocusChanged {
                feedback.onFocusChanged(it)
                focused = it.isFocused
            }
            .padInput { action ->
                if (action == PadAction.CONFIRM && onConfirm != null) {
                    onConfirm()
                    true
                } else {
                    false
                }
            }
            .then(if (onKey != null) Modifier.onPreviewKeyEvent(onKey) else Modifier)
            .drawWithContent {
                drawContent()
                drawFocusFrame(feedback.ring.value, FrameStyle.Inside)
            }
            .then(
                if (onConfirm != null) Modifier.clickable(interaction, indication = null, onClick = onConfirm)
                else Modifier.focusable(interactionSource = interaction),
            ),
    ) {
        content(focused)
    }
}

@Composable
private fun BoxScope.RowIcon(icon: ImageVector) {
    Image(
        imageVector = icon,
        contentDescription = null,
        colorFilter = ColorFilter.tint(Metro.Colors.TextPrimary),
        modifier = Modifier
            .align(Alignment.CenterStart)
            .padding(start = Metro.Dimens.MenuInset)
            .size(Metro.Dimens.MenuIcon),
    )
}

private const val STEPS = 16
private const val DISABLED_ALPHA = 0.4f
private val CHIP_LABEL_SIZE = 22.sp
private val BAR = 6.dp
private val Track = Color(0x40FFFFFF)
private val ChipIdle = Color(0x1AFFFFFF)
