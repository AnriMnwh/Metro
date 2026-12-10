package app.metro.launcher.ui.dashboard.panes

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.onFocusChanged
import app.metro.launcher.core.ContentArea
import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.SourceFeed
import app.metro.launcher.ui.dashboard.FeedGate
import app.metro.launcher.ui.dashboard.FeedGateEffect
import app.metro.launcher.ui.dashboard.OnlineTail
import app.metro.launcher.ui.dashboard.rememberFeedImage
import app.metro.core.ui.TileTextColor
import app.metro.core.ui.resolveTileContentColor
import app.metro.launcher.ui.components.contentOnAccent
import app.metro.launcher.ui.components.tileContentColor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.ui.components.LocalPaneNear
import app.metro.launcher.ui.components.whileAtLeast
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.Capture
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.MetroNotification
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.NowPlaying
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.Pane
import app.metro.launcher.core.gate
import app.metro.launcher.core.isOn
import app.metro.launcher.input.rememberFocusMemory
import app.metro.launcher.ui.components.IconTile
import app.metro.launcher.ui.components.ListRow
import app.metro.launcher.ui.components.MediaTile
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PackageIcon
import app.metro.launcher.ui.components.PreviewGraph
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.SectionHeader
import app.metro.launcher.ui.dashboard.PaneHost
import app.metro.launcher.ui.dashboard.PaneSpec
import app.metro.launcher.ui.dashboard.collectAsNullableState
import app.metro.launcher.ui.dashboard.panePlace
import app.metro.launcher.ui.dashboard.paneItem
import app.metro.launcher.ui.dashboard.rememberEntrance
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalTileTextColor
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// --- Content model (pure) ----------------------------------------------------------------------------------------

internal sealed interface NowPlayingBlock {
    data class Playing(val state: NowPlaying) : NowPlayingBlock

    /** Notification access is missing, so nothing can be read: one action tile instead. */
    data object NeedsAccess : NowPlayingBlock
}

internal sealed interface NotificationsBlock {
    /** [items] is newest first and may exceed the rows shown. */
    data class Items(val items: List<MetroNotification>) : NotificationsBlock
    data object NeedsAccess : NotificationsBlock
}

internal sealed interface RecordingsBlock {
    data class Clips(val clips: List<Capture>) : RecordingsBlock
    data object NeedsPermission : RecordingsBlock
}

/**
 * What the What's on pane shows. Absent blocks collapse, and the blocks that remain sit side by side with the 60 px
 * section gap, so the pane is only as wide as its content.
 */
internal data class WhatsOnContent(
    val nowPlaying: NowPlayingBlock?,
    val notifications: NotificationsBlock?,
    val recordings: RecordingsBlock?,
    /** Videos, news and the Refresh tail; null when NEWS is off or has no source on. */
    val online: OnlineBlocks? = null,
) {
    private val nowPlayingWidth: Dp
        get() = when (nowPlaying) {
            is NowPlayingBlock.Playing -> Metro.Dimens.LargeMediaWidth
            NowPlayingBlock.NeedsAccess -> Metro.Dimens.WideTileWidth
            null -> 0.dp
        }

    val nowPlayingX: Dp get() = 0.dp

    val notificationsX: Dp
        get() = if (nowPlaying != null) nowPlayingX + nowPlayingWidth + Metro.Dimens.ListGap else 0.dp

    private val notificationsEnd: Dp
        get() = if (notifications != null) notificationsX + Metro.Dimens.WhatsOnNotificationsWidth else notificationsX

    val recordingsX: Dp
        get() = if (notifications != null) notificationsEnd + Metro.Dimens.ListGap else notificationsX

    private val baseWidth: Dp
        get() = when {
            recordings != null -> recordingsX + Metro.Dimens.RecordingWidth
            notifications != null -> notificationsEnd
            else -> nowPlayingX + nowPlayingWidth
        }

    private val hasBase: Boolean get() = nowPlaying != null || notifications != null || recordings != null

    /** Online sections start one section gap after the existing blocks (at 0 when there are none). */
    val onlineLayout: OnlineLayout?
        get() = online?.let {
            val x0 = if (hasBase) baseWidth.value.toInt() + ONLINE_SECTION_GAP else 0
            onlineLayout(x0, it.videos.isNotEmpty(), it.news.isNotEmpty())
        }

    /** Content extent: the right edge of the last block present. */
    val width: Dp
        get() = onlineLayout?.let { it.end.dp } ?: baseWidth

    /** Memory key focused when the pane is entered with nothing remembered: the first item of the leftmost block. */
    val entryKey: Any
        get() = when {
            nowPlaying is NowPlayingBlock.Playing -> NOW_PLAYING_KEY
            nowPlaying != null -> permissionKey(NOW_PLAYING_KEY)
            notifications is NotificationsBlock.Items -> notificationKey(notifications.items.first())
            notifications != null -> permissionKey(NOTIFICATIONS_KEY)
            recordings is RecordingsBlock.Clips -> recordingKey(recordings.clips.first())
            recordings != null -> permissionKey(RECORDINGS_KEY)
            online != null -> online.videos.firstOrNull()?.let(::onlineItemKey)
                ?: online.news.firstOrNull()?.let(::onlineItemKey)
                ?: REFRESH_KEY
            else -> permissionKey(RECORDINGS_KEY)
        }
}

/**
 * Builds the pane content, or null when nothing would show (every feature off, or on with access and no data).
 * A feature that is on but lacks access contributes its one action tile instead of data.
 */
internal fun whatsOnContent(
    nowPlayingOn: Boolean,
    nowPlaying: NowPlaying?,
    notificationsOn: Boolean,
    notificationAccess: Boolean,
    notifications: List<MetroNotification>,
    capturesOn: Boolean,
    capturesAccess: Boolean,
    recordings: List<Capture>,
    newsOn: Boolean = false,
    sources: List<ContentSource> = emptyList(),
    feeds: List<SourceFeed> = emptyList(),
): WhatsOnContent? {
    val playingBlock = when {
        !nowPlayingOn -> null
        nowPlaying != null -> NowPlayingBlock.Playing(nowPlaying)
        !notificationAccess -> NowPlayingBlock.NeedsAccess
        else -> null
    }
    val notificationsBlock = when {
        !notificationsOn -> null
        !notificationAccess -> NotificationsBlock.NeedsAccess
        notifications.isNotEmpty() -> NotificationsBlock.Items(notifications)
        else -> null
    }
    val recordingsBlock = when {
        !capturesOn -> null
        !capturesAccess -> RecordingsBlock.NeedsPermission
        recordings.isNotEmpty() -> RecordingsBlock.Clips(recordings)
        else -> null
    }
    val online = onlineBlocks(newsOn, sources, feeds)
    if (playingBlock == null && notificationsBlock == null && recordingsBlock == null && online == null) return null
    return WhatsOnContent(playingBlock, notificationsBlock, recordingsBlock, online)
}

private const val NOW_PLAYING_KEY = "whatson:np"
private const val PREVIOUS_KEY = "whatson:prev"
private const val NEXT_KEY = "whatson:next"
private const val MORE_KEY = "whatson:more"
private const val NOTIFICATIONS_KEY = "whatson:notif"
private const val RECORDINGS_KEY = "whatson:rec"
private fun permissionKey(section: String) = "$section:permission"
private fun notificationKey(n: MetroNotification) = "whatson:notif:${n.key}"
private fun recordingKey(c: Capture) = "whatson:rec:${c.uri}"

/** Notification rows that fit under the header: six at the 108 pitch. */
private const val NOTIFICATION_ROWS = 6

// --- Entry point -------------------------------------------------------------------------------------------------

/**
 * The What's on pane: Now playing, Notifications and Recordings, each behind its own feature gate so a feature that is
 * off never touches its source. Null when the pane itself is off or nothing would show.
 */
private data class WhatsOnPrefsSlice(
    val paneOn: Boolean,
    val nowPlayingOn: Boolean,
    val notificationsOn: Boolean,
    val capturesOn: Boolean,
    val newsOn: Boolean,
)

@Composable
fun rememberWhatsOnPane(onEvent: (NavEvent) -> Unit): PaneSpec? {
    val graph = LocalAppGraph.current
    val emit by rememberUpdatedState(onEvent)

    // Access is granted outside the app (settings, a system dialog); re-read it on resume and after a request.
    var accessTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { accessTick++ }

    val slice by remember(graph) {
        graph.settings.prefs.map { p ->
            val pane = p.isOn(Feature.WHATS_ON)
            WhatsOnPrefsSlice(
                paneOn = pane,
                nowPlayingOn = pane && p.isOn(Feature.NOW_PLAYING),
                notificationsOn = pane && p.isOn(Feature.NOTIFICATIONS),
                capturesOn = pane && p.isOn(Feature.CAPTURES),
                newsOn = pane && p.isOn(Feature.NEWS),
            )
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(WhatsOnPrefsSlice(false, false, false, false, false))
    val paneOn = slice.paneOn
    val nowPlayingOn = slice.nowPlayingOn
    val notificationsOn = slice.notificationsOn
    val capturesOn = slice.capturesOn
    val newsOn = slice.newsOn

    val notificationAccess = remember(accessTick, nowPlayingOn, notificationsOn) {
        (nowPlayingOn || notificationsOn) && graph.notifications.hasAccess
    }
    val capturesAccess = remember(accessTick, capturesOn) { capturesOn && graph.captures.hasAccess }

    val playing by remember(graph, notificationAccess) {
        gate(graph.settings.prefs.featureOnWithPane(Feature.NOW_PLAYING), null) { graph.nowPlaying.state }
    }.collectAsNullableState()
    val notifications by remember(graph, notificationAccess) {
        gate(graph.settings.prefs.featureOnWithPane(Feature.NOTIFICATIONS), emptyList()) { graph.notifications.items }
    }.collectAsNullableState()
    val recordings by remember(graph, capturesAccess) {
        gate(graph.settings.prefs.featureOnWithPane(Feature.CAPTURES), emptyList()) { graph.captures.recent(video = true, limit = 2) }
    }.collectAsNullableState()
    val contentSources by remember(graph) {
        gate(graph.settings.prefs.featureOnWithPane(Feature.NEWS), emptyList()) { graph.content.sources }
    }.collectAsNullableState()
    val feeds by remember(graph) {
        gate(graph.settings.prefs.featureOnWithPane(Feature.NEWS), emptyList()) { graph.content.feeds(ContentArea.WHATS_ON) }
    }.collectAsNullableState()

    val content = remember(
        paneOn, nowPlayingOn, playing, notificationsOn, notificationAccess, notifications,
        capturesOn, capturesAccess, recordings, newsOn, contentSources, feeds,
    ) {
        if (!paneOn) {
            null
        } else {
            whatsOnContent(
                nowPlayingOn, playing, notificationsOn, notificationAccess, notifications.orEmpty(),
                capturesOn, capturesAccess, recordings.orEmpty(),
                newsOn, contentSources.orEmpty(), feeds.orEmpty(),
            )
        }
    }

    val requestCaptures = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { accessTick++ }
    return remember(content, graph) {
        content?.let {
            PaneSpec(Pane.WHATS_ON, "What's on", it.width, it.entryKey) { host, modifier ->
                WhatsOnPane(
                    content = it,
                    graph = graph,
                    host = host,
                    onEvent = { event -> emit(event) },
                    onRequestCaptures = { requestCaptures.launch(graph.captures.permissions) },
                    modifier = modifier,
                )
            }
        }
    }
}

private fun Flow<LauncherPrefs>.featureOnWithPane(f: Feature): Flow<Boolean> =
    map { it.isOn(Feature.WHATS_ON) && it.isOn(f) }

// --- Layout ------------------------------------------------------------------------------------------------------

/** Pane-local layout in design px; the shell places x=0 at the left margin. */
@Composable
internal fun WhatsOnPane(
    content: WhatsOnContent,
    graph: AppGraph,
    host: PaneHost,
    onEvent: (NavEvent) -> Unit,
    onRequestCaptures: () -> Unit,
    modifier: Modifier,
) {
    // The network gate: content is opened only once focus has settled in this pane and the activity is RESUMED; a
    // Refresh press is carried out by the same gated effect.
    var focused by remember { mutableStateOf(false) }
    val gate = if (content.online != null) remember { FeedGate() } else null
    if (gate != null) FeedGateEffect(gate, ContentArea.WHATS_ON, active = focused || gate.pending)
    Box(modifier.onFocusChanged { focused = it.hasFocus }) {
        content.nowPlaying?.let { NowPlayingSection(it, content.nowPlayingX, graph, host) }
        content.notifications?.let { NotificationsSection(it, content.notificationsX, graph, host, onEvent) }
        content.recordings?.let { RecordingsSection(it, content.recordingsX, graph, host, onRequestCaptures) }
        val online = content.online
        val layout = content.onlineLayout
        if (online != null && layout != null && gate != null) OnlineSections(online, layout, gate, graph, host, onEvent)
    }
}

@Composable
private fun OnlineSections(
    online: OnlineBlocks,
    layout: OnlineLayout,
    gate: FeedGate,
    graph: AppGraph,
    host: PaneHost,
    onEvent: (NavEvent) -> Unit,
) {
    val d = Metro.Dimens
    val resumeTick = app.metro.launcher.ui.guide.rememberResumeTick()
    val now = remember(online, resumeTick) { System.currentTimeMillis() }
    fun subtitle(item: ContentItem) = onlineSubtitle(online.sourceTitles[item.sourceId], now, item.publishedMs)

    layout.videosX?.let { x ->
        val column = columnOf(x.dp)
        SectionHeader("Videos", Modifier.panePlace(host, x.dp, d.SectionHeaderTop, column))
        val smallY = d.GridTop + d.LargeMediaHeight + d.TileGap
        online.videos.forEachIndexed { i, item ->
            val q = if (i == 0) {
                Quad(x.dp, d.GridTop, d.LargeMediaWidth, d.LargeMediaHeight)
            } else {
                Quad(x.dp + (d.MediaSmallWidth + d.TileGap) * (i - 1), smallY, d.MediaSmallWidth, d.TileUnit)
            }
            // The hero has room for its larger one-line caption; the small tiles need two lines for a title.
            OnlineTile(item, subtitle(item), q, columnOf(q.x), graph, host, titleLines = if (i == 0) 1 else 2)
        }
    }
    layout.newsX?.let { x ->
        val column = columnOf(x.dp)
        SectionHeader("News", Modifier.panePlace(host, x.dp, d.SectionHeaderTop, column))
        online.news.forEachIndexed { i, item ->
            // Two tiles side by side per row, three rows.
            val q = Quad(
                x.dp + (d.WideTileWidth + d.TileGap) * (i % 2),
                d.GridTop + (d.TileUnit + d.TileGap) * (i / 2),
                d.WideTileWidth, d.TileUnit,
            )
            OnlineTile(item, subtitle(item), q, columnOf(q.x), graph, host, titleLines = 2)
        }
    }
    val tailX = layout.tailX.dp
    OnlineTail(
        gate, online.status, if (layout.empty) "No videos or news yet." else null,
        host, tailX, columnOf(tailX), REFRESH_KEY, SOURCES_KEY, onEvent,
    )
}

private class Quad(val x: Dp, val y: Dp, val w: Dp, val h: Dp)

@Composable
private fun OnlineTile(
    item: ContentItem,
    subtitle: String,
    q: Quad,
    column: Int,
    graph: AppGraph,
    host: PaneHost,
    titleLines: Int = 1,
) {
    val density = LocalDensity.current
    val wPx = with(density) { q.w.roundToPx() }
    val hPx = with(density) { q.h.roundToPx() }
    val image by rememberFeedImage(item.imageUrl, wPx, hPx)
    MediaTile(
        Modifier.paneItem(host, onlineItemKey(item), q.x, q.y, q.w, q.h, column),
        image = image,
        title = item.title,
        subtitle = subtitle,
        titleLines = titleLines,
        large = q.w >= 600.dp,
        onClick = { graph.links.open(item) },
    )
}

@Composable
private fun NowPlayingSection(block: NowPlayingBlock, x: Dp, graph: AppGraph, host: PaneHost) {
    val d = Metro.Dimens
    val column = columnOf(x)
    SectionHeader("Now playing", Modifier.panePlace(host, x, d.SectionHeaderTop, column))
    when (block) {
        NowPlayingBlock.NeedsAccess -> IconTile(
            MetroIcons.Toggle, "Turn on now playing",
            Modifier.paneItem(host, permissionKey(NOW_PLAYING_KEY), x, d.GridTop, d.WideTileWidth, d.TileUnit, column),
        ) { graph.notifications.openAccessSettings() }

        is NowPlayingBlock.Playing -> {
            val np = block.state
            val source = graph.nowPlaying
            MediaTile(
                Modifier.paneItem(host, NOW_PLAYING_KEY, x, d.GridTop, d.LargeMediaWidth, d.LargeMediaHeight, column),
                image = np.art,
                title = "${np.title}, ${np.artist}",
                onClick = { source.open() },
                onX = { source.playPause() },
            ) {
                val accent = LocalAccent.current
                val textMode = LocalTileTextColor.current
                val stripTitleColor = resolveTileContentColor(textMode, Metro.Colors.TextPrimary)
                val stripSubColor = if (textMode == TileTextColor.BLACK) androidx.compose.ui.graphics.Color(0xCC000000) else Metro.Colors.TextSecondary
                Box(Modifier.size(d.NowPlayingStrip).background(accent), contentAlignment = Alignment.Center) {
                    Image(
                        imageVector = if (np.playing) MetroIcons.Pause else MetroIcons.Play,
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(tileContentColor(accent)),
                        modifier = Modifier.size(d.CategoryIcon),
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = d.TileLabelStart)) {
                    BasicText(np.title, style = Metro.Type.ListTitle.copy(color = stripTitleColor), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    BasicText(
                        np.artist.ifBlank { np.appLabel },
                        style = Metro.Type.ListSubLine.copy(color = stripSubColor), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val rowY = d.GridTop + d.LargeMediaHeight + d.TileGap
            IconTile(
                MetroIcons.Previous, "Previous",
                Modifier.paneItem(host, PREVIOUS_KEY, x, rowY, d.MediaSmallWidth, d.TileUnit, column),
            ) { source.previous() }
            IconTile(
                MetroIcons.Next, "Next",
                Modifier.paneItem(host, NEXT_KEY, x + d.MediaSmallWidth + d.TileGap, rowY, d.MediaSmallWidth, d.TileUnit, column),
            ) { source.next() }
        }
    }
}

@Composable
private fun NotificationsSection(
    block: NotificationsBlock,
    x: Dp,
    graph: AppGraph,
    host: PaneHost,
    onEvent: (NavEvent) -> Unit,
) {
    val d = Metro.Dimens
    val column = columnOf(x)
    SectionHeader("Notifications", Modifier.panePlace(host, x, d.SectionHeaderTop, column))
    val openPanel = { onEvent(NavEvent.Open(Overlay.NotificationCenter)) }
    fun rowModifier(key: Any, i: Int) =
        Modifier.paneItem(host, key, x, d.GridTop + (d.ListRowShort + d.TileGap) * i, d.WhatsOnNotificationsWidth, d.ListRowShort, column)

    when (block) {
        NotificationsBlock.NeedsAccess -> ListRow(
            rowModifier(permissionKey(NOTIFICATIONS_KEY), 0),
            title = "Turn on notifications",
            line1 = "Allow notification access",
            onClick = { graph.notifications.openAccessSettings() },
        ) { AccentSquare(MetroIcons.Bell) }

        is NotificationsBlock.Items -> {
            val bridge = app.metro.launcher.unified.LocalUnifiedBridge.current
            val hideBodyFlow = remember(bridge?.phoneGraph) {
                val pg = bridge?.phoneGraph
                if (pg != null) {
                    combine(pg.settings.loaded, pg.settings.prefs) { loaded, p -> !loaded || p.hideNotificationBody }.distinctUntilChanged()
                } else {
                    flowOf(false)
                }
            }
            val initialHideBody = remember(bridge?.phoneGraph) {
                val pg = bridge?.phoneGraph
                pg != null && (!pg.settings.loaded.value || pg.settings.prefs.value.hideNotificationBody)
            }
            val hideBody by hideBodyFlow.collectAsStateWithLifecycle(initialValue = initialHideBody)
            val items = block.items
            val overflow = items.size > NOTIFICATION_ROWS
            val shown = if (overflow) items.take(NOTIFICATION_ROWS - 1) else items
            shown.forEachIndexed { i, n ->
                ListRow(
                    rowModifier(notificationKey(n), i),
                    title = n.title.ifBlank { n.appLabel },
                    line1 = if (hideBody) "New notification" else n.text.ifBlank { n.appLabel },
                    // A notification whose intent can no longer fire opens the panel, where it can be dismissed.
                    onClick = { if (!graph.notifications.open(n.key)) openPanel() },
                ) { PackageIcon(n.packageName, Metro.Dimens.ChromeSquare) }
            }
            if (overflow) {
                ListRow(
                    rowModifier(MORE_KEY, shown.size),
                    title = "More notifications",
                    line1 = "${items.size - shown.size} more",
                    onClick = openPanel,
                ) { AccentSquare(MetroIcons.More) }
            }
        }
    }
}

@Composable
private fun RecordingsSection(block: RecordingsBlock, x: Dp, graph: AppGraph, host: PaneHost, onRequestCaptures: () -> Unit) {
    val d = Metro.Dimens
    val column = columnOf(x)
    SectionHeader("Recordings", Modifier.panePlace(host, x, d.SectionHeaderTop, column))
    when (block) {
        RecordingsBlock.NeedsPermission -> IconTile(
            MetroIcons.Film, "Allow recordings",
            Modifier.paneItem(host, permissionKey(RECORDINGS_KEY), x, d.GridTop, d.RecordingWidth, d.TileUnit, column),
            onClick = onRequestCaptures,
        )

        is RecordingsBlock.Clips -> {
            val now = remember { System.currentTimeMillis() }
            block.clips.forEachIndexed { i, clip ->
                val thumbnail by produceThumbnail(graph, clip, d.RecordingWidth, d.RecordingHeight)
                MediaTile(
                    Modifier.paneItem(
                        host, recordingKey(clip), x, d.GridTop + (d.RecordingHeight + d.TileGap) * i,
                        d.RecordingWidth, d.RecordingHeight, column,
                    ),
                    image = thumbnail,
                    title = "Recording",
                    subtitle = agoText(now, clip.takenMs),
                    onClick = { graph.captures.open(clip) },
                )
            }
        }
    }
}

@Composable
private fun produceThumbnail(graph: AppGraph, clip: Capture, width: Dp, height: Dp) = run {
    val density = LocalDensity.current
    val near = LocalPaneNear.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val w = with(density) { width.roundToPx() }
    val h = with(density) { height.roundToPx() }
    produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, clip, w, h, near) {
        if (!near) return@produceState
        lifecycle.whileAtLeast(Lifecycle.State.STARTED) {
            value = graph.captures.thumbnail(clip, w, h)
            try {
                awaitCancellation()
            } finally {
                value = null
            }
        }
    }
}

@Composable
private fun AccentSquare(icon: ImageVector) {
    val accent = LocalAccent.current
    Box(Modifier.size(Metro.Dimens.ListRowShort).background(accent), contentAlignment = Alignment.Center) {
        Image(
            imageVector = icon,
            contentDescription = null,
            colorFilter = ColorFilter.tint(contentOnAccent(accent)),
            modifier = Modifier.size(Metro.Dimens.CategoryIcon),
        )
    }
}

/** Entrance stagger column of a block starting at pane-local [x]: one column per 216 px pitch. */
private fun columnOf(x: Dp): Int = (x.value / Metro.Dimens.Pitch.value).toInt()

// --- Previews ----------------------------------------------------------------------------------------------------

@Composable
private fun PreviewPane(content: WhatsOnContent) = PreviewHost {
    val memory = rememberFocusMemory()
    val entrance = rememberEntrance(false)
    val host = remember { PaneHost(memory, {}, entrance) { _, _ -> } }
    Box(Modifier.padding(start = Metro.Dimens.LeftMargin)) {
        WhatsOnPane(content, PreviewGraph, host, onEvent = {}, onRequestCaptures = {}, modifier = Modifier)
    }
}

private val previewNowPlaying = NowPlaying("com.example.spotify", "Spotify", "Midnight Drive", "The Night Shift", null, playing = true)

private val previewNotifications = List(8) {
    MetroNotification("$it", "com.example.chrome", "Chrome", "Download complete $it", "metro-$it.apk", 0L, true)
}

private val previewClips = List(2) { Capture(android.net.Uri.parse("content://preview/video/$it"), true, 1_700_000_000_000L - it * 3_600_000L) }

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun WhatsOnPlayingPreview() = PreviewPane(
    whatsOnContent(
        nowPlayingOn = true, nowPlaying = previewNowPlaying,
        notificationsOn = true, notificationAccess = true, notifications = previewNotifications,
        capturesOn = true, capturesAccess = true, recordings = previewClips,
    )!!,
)

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun WhatsOnNotificationsOnlyPreview() = PreviewPane(
    whatsOnContent(
        nowPlayingOn = true, nowPlaying = null,
        notificationsOn = true, notificationAccess = true, notifications = previewNotifications.take(3),
        capturesOn = false, capturesAccess = false, recordings = emptyList(),
    )!!,
)

/** With access everywhere and no data the pane has nothing to show: the entry point returns null. */
@Preview(widthDp = 600, heightDp = 200, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun WhatsOnEmptyReturnsNullPreview() = PreviewHost {
    val content = whatsOnContent(
        nowPlayingOn = true, nowPlaying = null,
        notificationsOn = true, notificationAccess = true, notifications = emptyList(),
        capturesOn = true, capturesAccess = true, recordings = emptyList(),
    )
    BasicText("What's on pane: ${if (content == null) "null (leaves the pane list)" else "shown"}", Modifier.padding(30.dp), style = Metro.Type.MenuLabel)
}
