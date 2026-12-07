package app.metro.launcher.ui.dashboard

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.ContentArea
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Pane
import app.metro.launcher.core.SourceFeed
import app.metro.launcher.core.SourceKind
import app.metro.launcher.core.StoreSlot
import app.metro.launcher.core.featureOn
import app.metro.launcher.core.isOn
import app.metro.launcher.unified.LocalUnifiedBridge
import app.metro.launcher.unified.UnifiedPrefs
import app.metro.launcher.unified.handheldLiveColumnWidth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The core panes: Pins (only with pins), Home, and Store (only when a store slot resolves). Empty until the library has
 * loaded, so the dashboard never shows a half-built Home.
 *
 * Each pane's spec is remembered on its own inputs only, and the Store's online layout reaches [StorePane] as a state
 * it reads itself, so a feed publish recomposes the Store's online part and nothing else; only a change of the Store's
 * width rebuilds its spec.
 */
@Composable
fun rememberCorePanes(onEvent: (NavEvent) -> Unit): List<PaneSpec> {
    val graph = LocalAppGraph.current
    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val appsSettled by graph.apps.settled.collectAsStateWithLifecycle()
    val pinKeys by graph.library.pins.collectAsNullableState()
    val recentKeys by graph.library.recents.collectAsNullableState()
    val hidden by graph.library.hidden.collectAsNullableState()
    val slots by produceState(emptyList<StoreSlot>(), graph) {
        value = withContext(Dispatchers.IO) { graph.device.storeSlots() }
    }
    val emit by rememberUpdatedState(onEvent)
    val storePrefs by remember(graph) {
        graph.settings.prefs.map { it.isOn(Feature.STORE_ONLINE) to it.storeApps }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(false to emptySet())
    val (online, customStoreKeys) = storePrefs

    val pins = pinKeys
    val recents = recentKeys
    val hiddenKeys = hidden
    val home = remember(apps, appsSettled, recents, pins, hiddenKeys) {
        if (!appsSettled || pins == null || recents == null || hiddenKeys == null) {
            null
        } else {
            HomeModel.build(apps, recents, pins, hiddenKeys)
        }
    }
    val pinned = remember(apps, pins) {
        val byKey = apps.associateBy { it.key }
        pins.orEmpty().distinct().mapNotNull(byKey::get)
    }
    val customStores = remember(apps, customStoreKeys) {
        if (customStoreKeys.isEmpty()) emptyList()
        else apps.filter { it.rom == null && it.packageName in customStoreKeys }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }
    val store = remember(apps, slots, customStores) {
        StoreContent.of(slots, apps.firstOrNull { it.packageName == PLAY_STORE_PACKAGE }, customStores)
    }
    // Off (or no Store pane): no feed collectors, no version lookups.
    val layout = if (online && !store.isEmpty) rememberStoreLayout(store, apps) else NoStoreLayout
    val storeWidth by remember(store, layout) { derivedStateOf { max(store.width, layout.value.width) } }

    val pinsSpec = remember(pinned) {
        if (pinned.isEmpty()) {
            null
        } else {
            PaneSpec(Pane.PINS, "Pins", pinsPaneWidth(pinned.size), pinMemoryKey(pinned.first().key)) { host, m ->
                PinsPane(pinned, host, { emit(it) }, m)
            }
        }
    }
    val bridge = LocalUnifiedBridge.current
    val unifiedStore = bridge?.unifiedStore
    val liveWidthFlow = remember(unifiedStore) {
        unifiedStore?.prefs?.map { handheldLiveColumnWidth(it) }?.distinctUntilChanged() ?: flowOf(0.dp)
    }
    val initialLiveWidth = remember(unifiedStore) { handheldLiveColumnWidth(unifiedStore?.prefs?.value) }
    val liveWidth by liveWidthFlow.collectAsStateWithLifecycle(initialLiveWidth)
    val homeSpec = remember(home, liveWidth) {
        home?.let {
            PaneSpec(Pane.HOME, "Home", homePaneWidth(it) + liveWidth, heroMemoryKey(it)) { host, m ->
                HomePane(it, host, { e -> emit(e) }, m)
            }
        }
    }
    val storeSpec = remember(store, storeWidth, layout, online) {
        if (store.isEmpty) {
            null
        } else {
            PaneSpec(Pane.STORE, "Store", storeWidth, store.entryKey) { host, m ->
                StorePane(store, layout, online, host, { emit(it) }, onOpen = { graph.device.openStore(it) }, modifier = m)
            }
        }
    }
    return remember(pinsSpec, homeSpec, storeSpec) {
        if (homeSpec == null) emptyList() else listOfNotNull(pinsSpec, homeSpec, storeSpec)
    }
}

private val NoStoreLayout: State<StoreLayout> = mutableStateOf(StoreLayout.EMPTY)

/**
 * The Store's online layout as a state that only [StorePane] reads. Emulator version names are resolved off the main
 * thread, once per app-list change or change of the emulator packages the feeds mention, never in composition.
 */
@Composable
private fun rememberStoreLayout(store: StoreContent, apps: List<AppEntry>): State<StoreLayout> {
    val graph = LocalAppGraph.current
    val context = LocalContext.current
    val feeds = graph.content.feeds(ContentArea.STORE).collectAsStateWithLifecycle()
    val sources = graph.content.sources.collectAsStateWithLifecycle()
    val appsNow = rememberUpdatedState(apps)
    val storeNow = rememberUpdatedState(store)
    val installed = remember(apps) { apps.associateBy { it.packageName } }
    val installedNow = rememberUpdatedState(installed)
    val versions = remember { mutableStateOf(emptyMap<String, String?>()) }
    LaunchedEffect(context) {
        snapshotFlow { appsNow.value to emuPackages(feeds.value, sources.value) }
            .distinctUntilChanged { a, b -> a.first === b.first && a.second == b.second }
            .collectLatest { (list, packages) ->
                versions.value = withContext(Dispatchers.IO) {
                    val have = list.mapTo(HashSet()) { it.packageName }
                    packages.filter { it in have }.associateWith { packageVersion(context, it) }
                }
            }
    }
    return remember {
        derivedStateOf {
            val s = storeNow.value
            storeLayout(
                true, s.width, s.lastColumn,
                feeds.value, sources.value, installedNow.value, versions.value,
            )
        }
    }
}

/** Packages the switched-on emulator feeds mention: the only ones whose installed version matters. */
private fun emuPackages(feeds: List<SourceFeed>, sources: List<ContentSource>): Set<String> {
    val emu = sources.filter { it.on && it.kind == SourceKind.EMU_UPDATES }.mapTo(HashSet()) { it.id }
    return feeds.filter { it.sourceId in emu }.flatMap { feed -> feed.items.mapNotNull { it.packageName } }.toSet()
}

/**
 * Collects a flow, starting from the value a StateFlow holds or a SharedFlow replays, so previews, in-memory stores and
 * the shared DataStore flows render in the first frame; other flows start from null.
 */
@Composable
internal fun <T> Flow<T>.collectAsNullableState(): State<T?> =
    collectAsStateWithLifecycle(initialValue = (this as? SharedFlow<T>)?.replayCache?.lastOrNull())

// --- Focus memory keys -------------------------------------------------------------------------------------------

internal const val QUICK_SETTINGS_KEY = "home:quick"
internal const val COLLECTION_KEY = "home:collection"
private const val HERO_COLLECTION_KEY = "home:hero-collection"

/** Hero and recents share this key family, so focus follows an app from the recents row into the hero slot. */
internal fun appMemoryKey(key: AppKey): String = "app:${key.value}"
internal fun homePinMemoryKey(key: AppKey): String = "homepin:${key.value}"
internal fun pinMemoryKey(key: AppKey): String = "pin:${key.value}"
internal fun storeMemoryKey(slot: StoreSlot): String = "store:${slot.name}"
internal fun heroMemoryKey(content: HomeContent): String = content.hero?.let { appMemoryKey(it.key) } ?: HERO_COLLECTION_KEY

/** Installed version name, or null when the package is gone or hidden from us. */
private fun packageVersion(context: Context, pkg: String): String? =
    runCatching { context.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull()
