package app.metro.launcher.ui

import androidx.compose.runtime.staticCompositionLocalOf
import app.metro.launcher.ui.collection.CollectionFilter
import app.metro.launcher.ui.collection.CollectionSort
import app.metro.launcher.ui.guide.SettingsPage

/**
 * View state that must outlive the composition: DEEP sleep removes the whole tree without an instance-state save, so
 * `remember`/`rememberSaveable` lose it. Owned by the activity's NavModel; plain fields, read once when a screen is
 * composed and written when it leaves, so nothing here recomposes anything.
 */
class UiMemory {
    /** The dashboard has played its entrance once; a rebuilt composition shows the finished layout at once. */
    var dashboardShown = false

    /** Whether the collection was open at the last composition; opening it afresh starts from [CollectionMemory]'s defaults. */
    var collectionOpen = false
    var collection = CollectionMemory()

    /** Whether Launcher settings was open at the last composition; opening it afresh starts on its main page. */
    var settingsOpen = false
    internal var settings = SettingsMemory()
}

/** Launcher settings page and per-page scroll offsets kept while the flyout stays open across a DEEP rebuild. */
internal class SettingsMemory {
    var page = SettingsPage.MAIN
    val scrollByPage: MutableMap<SettingsPage, Int> = HashMap()
}

/** "Games & apps" view state kept while the collection stays open across a DEEP rebuild. */
class CollectionMemory {
    var filter = CollectionFilter.ALL
    var sort = CollectionSort.NAME
    var sizes: Map<String, Long> = emptyMap()
    var firstItem = 0
    var firstItemOffset = 0
    var focusKey: Any? = null
}

/** Defaults to a fresh instance so previews and tests need no provider. */
val LocalUiMemory = staticCompositionLocalOf { UiMemory() }
