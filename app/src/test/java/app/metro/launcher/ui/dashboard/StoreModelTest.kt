package app.metro.launcher.ui.dashboard

import androidx.compose.ui.unit.dp
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.OpenWith
import app.metro.launcher.core.SourceFeed
import app.metro.launcher.core.SourceKind
import app.metro.launcher.core.StoreSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import app.metro.launcher.ui.dashboard.panes.refreshLabel
import org.junit.Test

class StoreModelTest {
    private val now = 10_000_000_000L
    private val base = 1104.dp

    private fun src(id: String, kind: SourceKind, on: Boolean = true) = ContentSource(id, kind, id, "https://x/$id", on)
    private fun item(src: String, id: String, at: Long, pkg: String? = null, sub: String = "") =
        ContentItem(id, src, id, sub, null, "https://x/$id", at, OpenWith.CUSTOM_TAB, pkg)
    private fun feed(src: String, vararg items: ContentItem, failed: Boolean = false) = SourceFeed(src, now - 120_000, items.toList(), failed)
    private fun app(pkg: String, updated: Long = 0) = AppEntry(AppKey("$pkg/.M"), pkg, pkg, false, false, 0, updated)

    private fun layout(
        feeds: List<SourceFeed>, sources: List<ContentSource>, installed: List<AppEntry> = emptyList(),
        online: Boolean = true, version: (String) -> String? = { null },
    ) = storeLayout(
        online, base, 3, feeds, sources,
        installed.associateBy { it.packageName }, installed.associate { it.packageName to version(it.packageName) },
    )

    private val fd = src("fd", SourceKind.FDROID)
    private val itch = src("itch", SourceKind.ITCH)
    private val emu = src("emu", SourceKind.EMU_UPDATES)

    // Bug: feature off still adds a tail or widens the pane, so Store is no longer exactly today's layout.
    @Test fun offIsExactlyTheExistingPane() {
        val l = layout(listOf(feed("fd", item("fd", "a", 1))), listOf(fd), online = false)
        assertNull(l.tail); assertNull(l.newApps); assertNull(l.emu)
        assertEquals(0.dp, l.width)
    }

    // Bug: an empty or switched-off section leaves a hole, or the next section keeps its old x.
    @Test fun emptySectionCollapsesAndNextMovesLeft() {
        val full = layout(
            listOf(feed("emu"), feed("fd", item("fd", "a", 1)), feed("itch", item("itch", "b", 1))),
            listOf(emu, fd, itch),
        )
        val noEmu = layout(listOf(feed("fd", item("fd", "a", 1)), feed("itch", item("itch", "b", 1))), listOf(emu, fd, itch).map { if (it.id == "emu") it.copy(on = false) else it })
        assertEquals(base + 60.dp, full.emu!!.x)
        assertEquals(base + 60.dp, noEmu.newApps!!.x)
        assertEquals(full.newApps!!.x - (420.dp + 60.dp), noEmu.newApps!!.x)
        assertEquals(noEmu.itch!!.x + 750.dp + 60.dp, noEmu.tail!!.x)
    }

    // Bug: a source switched off keeps showing from a stale feed, or a failed emulator feed still shows an Obtainium row.
    @Test fun offSourceAndFailedFeedAreIgnored() {
        val l = layout(listOf(feed("fd", item("fd", "a", 1)), feed("emu", failed = true)), listOf(fd.copy(on = false), emu))
        assertNull(l.newApps); assertNull(l.emu)
        assertNotNull(l.tail)
    }

    // Bug: F-Droid and Izzy not merged by date, duplicates of one package, or more than the 2x3 grid.
    @Test fun appsMergeNewestFirstDedupedAndCappedAtSix() {
        val izzy = src("iz", SourceKind.IZZY)
        val a = feed("fd", item("fd", "1", 10, "p.a"), item("fd", "2", 50, "p.b"))
        val b = feed("iz", item("iz", "3", 30, "p.a"), item("iz", "4", 40, "p.c"), item("iz", "5", 5), item("iz", "6", 6), item("iz", "7", 7), item("iz", "8", 8))
        val tiles = layout(listOf(a, b), listOf(fd, izzy)).newApps!!.tiles
        assertEquals(listOf("2", "4", "3", "8", "7", "6"), tiles.map { it.item.id })
        // Column-major: 3 rows per column, second column one tile+gap right.
        val d = app.metro.launcher.ui.theme.Metro.Dimens
        assertEquals(tiles[0].x + d.WideTileWidth + d.TileGap, tiles[3].x)
        assertEquals(tiles[0].y, tiles[3].y)
        assertTrue(tiles[1].y > tiles[0].y)
    }

    // Bug: emulator shown as an update when its tag equals the installed version, is older than the install, or is not installed.
    @Test fun emulatorRowsOnlyForRealUpdatesThenObtainium() {
        val items = arrayOf(
            item("emu", "same", now - 1000, "p.same", "v1.0"),
            item("emu", "old", 5, "p.old", "v9"),
            item("emu", "new", now - 2000, "p.new", "v2.0"),
            item("emu", "gone", now - 3000, "p.gone", "v2.0"),
        )
        val l = layout(
            listOf(feed("emu", *items)), listOf(emu),
            installed = listOf(app("p.same", 1), app("p.old", 100), app("p.new", 1)),
            version = { if (it == "p.same") "1.0" else "0.9" },
        )
        val rows = l.emu!!.rows
        assertEquals(listOf("p.new", null), rows.map { it.app?.packageName })
        assertEquals("0.9 \u2192 v2.0", rows[0].line1)
        assertNull(rows.last().item)
    }

    // Bug: a source whose fetch failed drops its rows and the tail still reads "Updated…", so a failure looks like
    // "nothing new".
    @Test fun failedFeedKeepsItsRowsAndTheTailSaysSo() {
        val l = layout(
            listOf(feed("emu", item("emu", "new", now - 2000, "p.new", "v2.0"), failed = true), feed("fd", item("fd", "a", 1))),
            listOf(emu, fd), installed = listOf(app("p.new", 1)),
        )
        assertEquals(listOf("p.new", null), l.emu!!.rows.map { it.app?.packageName })
        assertEquals("Couldn't update \u00B7 updated 2 min ago", refreshLabel(l.tail!!.status, updating = false, nowMs = now))
    }

    // Bug: the closing row offers "Check in Obtainium" (an obtainium:// link nothing handles) without Obtainium installed.
    @Test fun obtainiumRowFollowsInstalledState() {
        val feeds = listOf(feed("emu"))
        val absent = layout(feeds, listOf(emu)).emu!!.rows.last()
        val present = layout(feeds, listOf(emu), installed = listOf(app("dev.imranr.obtainium.fdroid"))).emu!!.rows.last()
        assertEquals("Get Obtainium" to OBTAINIUM_SITE_URL, absent.title to absent.url)
        assertEquals("Check in Obtainium" to OBTAINIUM_REFRESH_URL, present.title to present.url)
    }

    @Test fun customStoresExtendStoreContentAndWorkWithoutPlayStore() {
        val obtainium = app("dev.imranr.obtainium")
        val fdroid = app("org.fdroid.fdroid")
        val onlyCustom = StoreContent.of(emptyList(), null, listOf(obtainium, fdroid))
        assertEquals(false, onlyCustom.isEmpty)
        assertEquals(0.dp, onlyCustom.myStoresX)
        assertEquals(1, onlyCustom.myStoresCols)
        assertEquals(0, onlyCustom.myStoresBaseCol)
        assertEquals(0, onlyCustom.lastColumn)
        assertEquals(appMemoryKey(obtainium.key), onlyCustom.entryKey)

        val withPlay = StoreContent.of(listOf(StoreSlot.HOME, StoreSlot.GAMES), app("com.android.vending"), listOf(obtainium, fdroid))
        val d = app.metro.launcher.ui.theme.Metro.Dimens
        assertEquals(d.StoreCategoriesX + d.StoreCategoriesWidth + d.SectionGap, withPlay.myStoresX)
        assertEquals(withPlay.myStoresX + d.TileUnit, withPlay.width)
        assertEquals(4, withPlay.myStoresBaseCol)
        assertEquals(4, withPlay.lastColumn)
    }
}
