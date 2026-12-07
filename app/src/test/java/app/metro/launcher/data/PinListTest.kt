package app.metro.launcher.data

import app.metro.launcher.core.AppKey
import app.metro.launcher.core.isRom
import app.metro.launcher.data.prefs.PinList
import org.junit.Assert.assertEquals
import org.junit.Test

class PinListTest {
    private fun k(s: String) = AppKey("p.$s/.Main")

    @Test fun pinTwiceDoesNotDuplicateAndGoesToFront() {
        val l = PinList.pin(PinList.pin(PinList.pin(emptyList(), k("a")), k("b")), k("a"))
        assertEquals(listOf(k("a"), k("b")), l)
    }

    @Test fun moveToFrontKeepsOthersInOrderAndIgnoresUnpinned() {
        val l = listOf(k("a"), k("b"), k("c"))
        assertEquals(listOf(k("c"), k("a"), k("b")), PinList.moveToFront(l, k("c")))
        assertEquals(l, PinList.moveToFront(l, k("zzz")))
    }

    @Test fun recentsCapAtTwentyDroppingOldest() {
        var l = emptyList<AppKey>()
        for (i in 0 until 25) l = PinList.recordLaunch(l, k("$i"))
        assertEquals(20, l.size)
        assertEquals(k("24"), l.first())
        assertEquals(k("5"), l.last())
    }

    @Test fun pruneDropsUninstalledFromListsSetsAndOverrides() {
        val rom = AppKey("rom:switch/Super Mario Odyssey [0100000000010000][v0].nsp")
        val installed = setOf(k("a"))
        // The launcher's prune keeps every ROM key: the ROM library owns those, and an unmounted SD card must not
        // drop them.
        val keep: (AppKey) -> Boolean = { it.isRom || it in installed }
        assertEquals(listOf(rom, k("a")), PinList.prune(listOf(rom, k("b"), k("a")), keep))
        assertEquals(setOf(rom, k("a")), PinList.pruneSet(setOf(rom, k("a"), k("b")), keep))
        assertEquals(mapOf(rom to true), PinList.pruneOverrides(mapOf(rom to true, k("b") to false), keep))
    }

    @Test fun romPruneDropsRomKeysNoScanSeesAndKeepsUninstalledApps() {
        val kept = AppKey("rom:switch/Kept Game.nsp")
        val gone = AppKey("rom:switch/Gone Game.nsp")
        val scanned = setOf(kept)
        // The ROM library's prune: apps are the launcher's business, so every app key survives.
        val keep: (AppKey) -> Boolean = { !it.isRom || it in scanned }
        assertEquals(listOf(k("a"), kept), PinList.prune(listOf(k("a"), kept, gone), keep))
        assertEquals(
            mapOf(k("b") to true),
            PinList.pruneOverrides(mapOf(gone to false, k("b") to true), keep),
        )
    }

    @Test fun overridesRoundTripKeepFalseDistinctFromAbsent() {
        val m = mapOf(k("a") to true, k("b") to false)
        assertEquals(m, PinList.decodeOverrides(PinList.encodeOverrides(m)))
        assertEquals(emptyList<AppKey>(), PinList.decode(PinList.encode(emptyList())))
    }
}
