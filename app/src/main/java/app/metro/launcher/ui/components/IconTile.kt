package app.metro.launcher.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalTileAlpha
import app.metro.launcher.ui.theme.Metro

/** See-through accent tile with a white glyph (dark on light accents) above the label ("Games & apps", "Quick settings"…). */
@Composable
fun IconTile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val tint = tileContentColor(LocalAccent.current, LocalTileAlpha.current)
    MetroTile(modifier = modifier, label = label, onClick = onClick) {
        Image(
            imageVector = icon,
            contentDescription = null,
            colorFilter = ColorFilter.tint(tint),
            modifier = Modifier.align(Alignment.Center).offset(y = (-14).dp).size(Metro.Dimens.TileGlyph),
        )
    }
}
