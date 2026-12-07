package app.metro.launcher.ui.dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.statsId
import app.metro.launcher.ui.components.AppTile
import app.metro.launcher.ui.components.IconTile
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.SectionHeader
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.unified.HandheldHomeLiveSection
import app.metro.launcher.unified.UnifiedPrefs
import app.metro.launcher.unified.handheldLiveColumnWidth
import app.metro.launcher.unified.rememberHoistedHandheldLiveState

/** Home's content extent: through the Live Tiles column, PINS column, or Quick settings column. */
internal fun homePaneWidth(content: HomeContent, unifiedPrefs: UnifiedPrefs? = null): Dp {
    val d = Metro.Dimens
    val base = if (content.homePins.isEmpty()) d.HomeColumnX + d.TileUnit else d.HomePinsX + d.WideTileWidth
    return base + handheldLiveColumnWidth(unifiedPrefs)
}

/**
 * Home: the 858x426 hero (or "Games & apps" when nothing is installed), the Quick settings / Games & apps
 * column at x=864, five recents on the bottom row, and up to three wide pins under a "PINS" header at x=1134.
 * Coordinates are pane-local design px.
 */
@Composable
internal fun HomePane(content: HomeContent, host: PaneHost, onEvent: (NavEvent) -> Unit, modifier: Modifier) {
    val d = Metro.Dimens
    val live = rememberHoistedHandheldLiveState()
    Box(modifier) {
        val heroModifier = Modifier
            .paneItem(host, heroMemoryKey(content), 0.dp, d.GridTop, d.HeroWidth, d.HeroHeight)
            .testTag(TAG_HERO)
        val hero = content.hero
        if (hero != null) {
            AppTile(
                hero,
                heroModifier,
                hero = true,
                onMenu = { onEvent(NavEvent.Open(Overlay.AppMenu(hero.key))) },
                liveData = live?.forApp(hero.packageName, hero.statsId),
            )
        } else {
            IconTile(MetroIcons.Grid, COLLECTION_TITLE, heroModifier) { onEvent(NavEvent.OpenCollection) }
        }

        // Five recents along the bottom row; the last sits under the Quick settings column.
        content.recents.forEachIndexed { i, entry ->
            key(entry.key) {
                AppTile(
                    entry,
                    Modifier
                        .paneItem(host, appMemoryKey(entry.key), d.Pitch * i, d.GridTop + d.Pitch * 2, d.TileUnit, d.TileUnit, column = i)
                        .then(if (i == 0) Modifier.testTag(TAG_FIRST_RECENT) else Modifier),
                    onMenu = { onEvent(NavEvent.Open(Overlay.AppMenu(entry.key))) },
                    liveData = live?.forApp(entry.packageName, entry.statsId),
                )
            }
        }

        val column = 4
        // Side by side is reached from Quick settings and the app menu, so this slot always stays Quick settings.
        IconTile(
            MetroIcons.Gauge, "Quick settings",
            Modifier.paneItem(host, QUICK_SETTINGS_KEY, d.HomeColumnX, d.GridTop, d.TileUnit, d.TileUnit, column),
        ) { onEvent(NavEvent.Open(Overlay.Guide)) }
        IconTile(
            MetroIcons.Grid, COLLECTION_TITLE,
            Modifier.paneItem(host, COLLECTION_KEY, d.HomeColumnX, d.GridTop + d.Pitch, d.TileUnit, d.TileUnit, column),
        ) { onEvent(NavEvent.OpenCollection) }

        if (content.homePins.isNotEmpty()) {
            val pinsColumn = column + 1
            SectionHeader("Pins", Modifier.panePlace(host, d.HomePinsX, d.SectionHeaderTop, pinsColumn))
            // Keyed tiles are siblings so "Move to front" moves a tile (and its focus) instead of recreating it.
            content.homePins.forEachIndexed { i, entry ->
                key(entry.key) {
                    AppTile(
                        entry,
                        Modifier.paneItem(
                            host, homePinMemoryKey(entry.key),
                            d.HomePinsX, d.GridTop + d.Pitch * i, d.WideTileWidth, d.TileUnit, pinsColumn,
                        ),
                        onMenu = { onEvent(NavEvent.Open(Overlay.AppMenu(entry.key))) },
                        liveData = live?.forApp(entry.packageName, entry.statsId),
                    )
                }
            }
        }

        val liveStartX = if (content.homePins.isEmpty()) {
            d.HomeColumnX + d.TileUnit + d.SectionGap
        } else {
            d.HomePinsX + d.WideTileWidth + d.SectionGap
        }
        val liveStartColumn = if (content.homePins.isEmpty()) column + 1 else column + 2
        HandheldHomeLiveSection(
            startX = liveStartX,
            startColumn = liveStartColumn,
            host = host,
            onEvent = onEvent,
        )
    }
}

internal const val COLLECTION_TITLE = "Games & apps"
internal const val TAG_HERO = "hero"
internal const val TAG_FIRST_RECENT = "recent-0"
