package app.metro.launcher.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import app.metro.launcher.ui.theme.Metro

/**
 * Pivot titles in Title case ("Pins  Home  Store"): 50 Light, the selected one white, the rest 35 % white, 54 apart.
 * Not focusable (LB/RB and pane focus drive it); a tap calls [onSelect]. The caller positions it (x=99, top 168).
 */
@Composable
fun PivotHeader(
    titles: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    onSelect: ((Int) -> Unit)? = null,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Metro.Dimens.PivotGap)) {
        titles.forEachIndexed { i, title ->
            val color by animateColorAsState(
                targetValue = if (i == selectedIndex) Metro.Colors.TextPrimary else Metro.Colors.PivotInactive,
                animationSpec = tween(Metro.Motion.PaneSlideMs, easing = Metro.Motion.Standard),
                label = "pivot",
            )
            val tap = if (onSelect == null) Modifier else Modifier
                .focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, indication = null) { onSelect(i) }
            BasicText(
                text = title, style = Metro.Type.Pivot, color = { color }, maxLines = 1, softWrap = false,
                modifier = tap.semantics { selected = i == selectedIndex },
            )
        }
    }
}
