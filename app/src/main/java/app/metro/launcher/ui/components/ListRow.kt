package app.metro.launcher.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.Metro

/**
 * A list row (Top games, notifications, store categories): a square [leading] slot as tall as the row, then [title]
 * with up to two sub-lines, and an optional right-aligned [trailing] text, on [fill]. The title is 24 Semibold when a
 * sub-line follows, otherwise a 24 Regular label. Focus draws the 3 px frame inside the bounds. A / tap → [onClick];
 * Start / long-press → [onMenu]. Height and position come from [modifier] (156 or 102).
 */
@Composable
fun ListRow(
    modifier: Modifier,
    title: String,
    line1: String? = null,
    line2: String? = null,
    trailing: String? = null,
    fill: Color = Metro.Colors.RowFill,
    onClick: () -> Unit,
    onMenu: (() -> Unit)? = null,
    leading: @Composable BoxScope.() -> Unit,
) {
    Row(
        modifier
            .then(rememberMetroInput(onClick = onClick, onMenu = onMenu, frame = FrameStyle.Inside, pressScale = false))
            .clipToBounds()
            .background(fill),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.fillMaxHeight().aspectRatio(1f).clipToBounds(), contentAlignment = Alignment.Center, content = leading)
        Column(
            Modifier.weight(1f).padding(horizontal = Metro.Dimens.TileLabelStart),
            verticalArrangement = Arrangement.Center,
        ) {
            BasicText(
                text = title,
                style = if (line1 != null || line2 != null) Metro.Type.ListTitle else Metro.Type.MenuLabel,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            for (line in listOfNotNull(line1, line2)) {
                BasicText(line, style = Metro.Type.ListSubLine, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            BasicText(
                text = trailing,
                style = Metro.Type.MenuLabel.copy(color = Metro.Colors.TextSecondary),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(end = Metro.Dimens.TileLabelStart),
            )
        }
    }
}

@Preview(widthDp = 700, heightDp = 300, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun ListRowPreview() = PreviewHost {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(Metro.Dimens.TileGap)) {
        ListRow(
            Modifier.size(Metro.Dimens.ActivityTopGamesWidth, Metro.Dimens.ListRowTall),
            title = "Retro Arch", line1 = "Played 14 days", line2 = "Last played 2 weeks ago", onClick = {},
        ) { Box(Modifier.size(Metro.Dimens.ListRowTall).background(Color(0xFF744DA9))) }
        ListRow(
            Modifier.size(Metro.Dimens.StoreCategoriesWidth, Metro.Dimens.ListRowShort),
            title = "Games", onClick = {},
        ) {
            Box(Modifier.size(Metro.Dimens.ListRowShort).background(LocalAccent.current), contentAlignment = Alignment.Center) {
                Image(MetroIcons.Gamepad, null, Modifier.size(Metro.Dimens.CategoryIcon), colorFilter = ColorFilter.tint(Color.White))
            }
        }
    }
}
