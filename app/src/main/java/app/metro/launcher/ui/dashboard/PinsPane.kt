package app.metro.launcher.ui.dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.ui.components.AppTile
import app.metro.launcher.ui.theme.Metro

internal fun pinColumns(count: Int): Int = (count + Metro.Dimens.GridRows - 1) / Metro.Dimens.GridRows

/** Content extent of the Pins pane: its columns on the 216 pitch. */
internal fun pinsPaneWidth(count: Int): Dp = Metro.Dimens.Pitch * pinColumns(count) - Metro.Dimens.TileGap

/** Pane-local left edge of pin [index]: column-major from the right, so index 0 (the front pin) is top-right. */
internal fun pinLeft(index: Int, count: Int): Dp =
    Metro.Dimens.Pitch * (pinColumns(count) - 1 - index / Metro.Dimens.GridRows)

/** Every pin as a 210 square in three rows, column-major, front pin top-right. Only shown when there are pins. */
@Composable
internal fun PinsPane(pins: List<AppEntry>, host: PaneHost, onEvent: (NavEvent) -> Unit, modifier: Modifier) {
    val d = Metro.Dimens
    val columns = pinColumns(pins.size)
    Box(modifier) {
        pins.forEachIndexed { index, entry ->
            key(entry.key) {
                AppTile(
                    entry,
                    Modifier.paneItem(
                        host, pinMemoryKey(entry.key),
                        pinLeft(index, pins.size), d.GridTop + d.Pitch * (index % d.GridRows), d.TileUnit, d.TileUnit,
                        // The entrance runs left to right on screen, so the front (rightmost) column comes last.
                        column = columns - 1 - index / d.GridRows,
                    ),
                    onMenu = { onEvent(NavEvent.Open(Overlay.AppMenu(entry.key))) },
                )
            }
        }
    }
}
