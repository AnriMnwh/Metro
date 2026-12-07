package app.metro.launcher.ui.components

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalOled
import app.metro.launcher.ui.theme.Metro

/**
 * The Start-button context menu: a 534-wide panel centred on screen over the menu scrim, holding a 126-high title
 * block ([title] at 70 % white), the [actions] rows (96 high, 3 apart, filled #333333) and, 9 below, a solid-accent
 * block of [system] rows on a 100 pitch. Put [MenuRow]s in both slots. Scales 0.9 → 1 with a fade in, and back out.
 * Focus, Back (→ [onDismiss]) and dismissal behave as described on [MetroLayer].
 */
@Composable
fun MetroMenu(
    title: String,
    visible: Boolean,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    showSystem: Boolean = true,
    actions: @Composable ColumnScope.() -> Unit,
    system: @Composable ColumnScope.() -> Unit,
) {
    val inSpec = tween<Float>(Metro.Motion.MenuInMs, easing = Metro.Motion.Standard)
    val outSpec = tween<Float>(Metro.Motion.MenuOutMs, easing = Metro.Motion.Standard)
    MetroLayer(
        visible = visible,
        onDismiss = onDismiss,
        scrim = Metro.Colors.MenuScrim,
        scrimInMs = Metro.Motion.MenuInMs,
        scrimOutMs = Metro.Motion.MenuOutMs,
        enter = fadeIn(inSpec) + scaleIn(inSpec, initialScale = Metro.Motion.MenuScaleFrom),
        exit = fadeOut(outSpec) + scaleOut(outSpec, targetScale = Metro.Motion.MenuScaleFrom),
        alignment = Alignment.Center,
    ) { layer ->
        val oled = LocalOled.current
        Column(
            Modifier
                .width(Metro.Dimens.MenuWidth)
                .background(if (oled) Metro.Colors.Background else Metro.Colors.MenuPanel)
                // OLED: pure black, outlined by a 1 px line.
                .then(if (oled) Modifier.border(1.dp, OledSeparator) else Modifier)
                .then(layer),
        ) {
            MenuTitleBlock(title, subtitle)
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Metro.Dimens.MenuRowGap),
                content = actions,
            )
            if (showSystem) {
                Spacer(Modifier.height(Metro.Dimens.MenuAccentGap))
                val accent = LocalAccent.current
                val accentRows = remember(accent) { MenuRowStyle(Metro.Dimens.MenuAccentPitch, Color.Transparent, contentOnAccent(accent)) }
                CompositionLocalProvider(LocalMenuRowStyle provides accentRows) {
                    Column(Modifier.fillMaxWidth().background(accent), content = system)
                }
            }
        }
    }
}

/**
 * A context-menu row: 30 px glyph at inset 33, 24 Regular label at 87, 3 px focus frame inside the row. In the
 * actions slot it is 96 high on #333333; in the accent block it is 100 high on the accent. A / tap → [onClick].
 */
@Composable
fun MenuRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val style = LocalMenuRowStyle.current
    MenuRowLayout(
        icon, label, style.height, style.fill,
        rememberMetroInput(onClick, frame = FrameStyle.Inside, pressScale = false), style.content,
    )
}

/** Total height of a [MetroMenu] with [actions] action rows and [system] accent rows. */
internal fun menuHeight(actions: Int, system: Int): Dp {
    val d = Metro.Dimens
    var h = d.MenuTitleHeight + d.MenuRowHeight * actions + d.MenuRowGap * (actions - 1).coerceAtLeast(0)
    if (system > 0) h += d.MenuAccentGap + d.MenuAccentPitch * system
    return h
}

/** The menu's title block, also used as the flyout heading: [title] in 30 Semilight at 70 % white, inset 33. */
@Composable
internal fun MenuTitleBlock(title: String, subtitle: String? = null) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(Metro.Dimens.MenuTitleHeight)
            .padding(horizontal = Metro.Dimens.MenuInset),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (subtitle == null) {
            BasicText(
                text = title,
                style = Metro.Type.MenuTitle.copy(color = Metro.Colors.TextSecondary),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Column(verticalArrangement = Arrangement.Center) {
                BasicText(
                    text = title,
                    style = Metro.Type.MenuTitle.copy(color = Metro.Colors.TextSecondary),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    text = subtitle,
                    style = Metro.Type.ListSubLine,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Glyph-and-label row body shared by [MenuRow] and [FlyoutItem]; [input] makes it a control. */
@Composable
internal fun MenuRowLayout(
    icon: ImageVector,
    label: String,
    height: Dp,
    fill: Color,
    input: Modifier,
    content: Color = Metro.Colors.TextPrimary,
) =
    MenuRowLayout(label, height, fill, input, content) { modifier ->
        Image(
            imageVector = icon,
            contentDescription = null,
            colorFilter = ColorFilter.tint(content),
            modifier = modifier.size(Metro.Dimens.MenuIcon),
        )
    }

/** [MenuRowLayout] with any [leading] content in the glyph slot; [leading] must apply the modifier it receives. */
@Composable
internal fun MenuRowLayout(
    label: String,
    height: Dp,
    fill: Color,
    input: Modifier,
    content: Color = Metro.Colors.TextPrimary,
    leading: @Composable (Modifier) -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .then(input)
            .background(fill),
    ) {
        leading(Modifier.align(Alignment.CenterStart).padding(start = Metro.Dimens.MenuInset))
        BasicText(
            text = label,
            style = Metro.Type.MenuLabel.copy(color = content),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = Metro.Dimens.MenuLabelX, end = Metro.Dimens.MenuInset),
        )
    }
}

/** Row height, fill and the colour of its glyph and label. */
private class MenuRowStyle(val height: Dp, val fill: Color, val content: Color = Metro.Colors.TextPrimary)

/** Action rows by default; the accent block provides its own style, dark text on light accents. */
private val LocalMenuRowStyle = staticCompositionLocalOf { MenuRowStyle(Metro.Dimens.MenuRowHeight, Metro.Colors.MenuRow) }
