package app.metro.launcher.data.roms

import app.metro.launcher.core.SystemDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RomScanRulesTest {
    private fun doc(name: String, isDir: Boolean = false, size: Long = 100L) =
        SafRomScanner.Doc(id = "primary:Emulation/$name", name = name, isDir = isDir, sizeBytes = size, modified = 0L)

    @Test fun switchFolderPicksLargestBaseAndNamesFromFolder() {
        val switchSys = SystemDef("switch", "Switch", listOf("switch"), setOf(".nsp", ".xci"), null, listOf("eden"))
        val folder = doc("Kart Rush [0100152000022000]", isDir = true)
        val children = listOf(
            doc("base_small [0100152000022000].nsp", size = 1_000L),
            doc("base_main [0100152000022000].nsp", size = 5_000L),
            doc("upd [0100152000022800].nsp", size = 9_000L),
            doc("dlc [010015200002300x].nsp", size = 9_000L),
        )
        val picked = RomScanRules.pickSwitchFolderGame(folder, children, switchSys, emptyList())!!
        assertEquals("Kart Rush", picked.title)
        assertEquals("base_main [0100152000022000].nsp", picked.doc.name)
        assertEquals("Kart Rush [0100152000022000]/base_main [0100152000022000].nsp", picked.relativePath)

        val prodKeys = doc("ProdKeys", isDir = true)
        assertNull(
            RomScanRules.pickSwitchFolderGame(
                prodKeys,
                listOf(doc("prod.keys"), doc("Firmware.zip")),
                switchSys,
                emptyList(),
            ),
        )
    }

    @Test fun m3uCueAndGdiHideTheirCompanionFiles() {
        val psx = SystemDef("psx", "PS1", listOf("psx"), setOf(".m3u", ".cue", ".bin", ".gdi", ".chd"), null, listOf("duckstation"))
        val m3uDoc = doc("FF7.m3u")
        val cueDoc = doc("MGS.cue")
        val gdiDoc = doc("Sonic.gdi")
        val docs = listOf(
            m3uDoc,
            doc("FF7 Disc 1.chd"),
            doc("FF7 Disc 2.chd"),
            cueDoc,
            doc("MGS.bin"),
            gdiDoc,
            doc("track01.bin"),
            doc("Standalone.chd"),
        )
        val hidden = RomScanRules.hiddenCompanionNames(docs, psx) { d ->
            when (d.name) {
                "FF7.m3u" -> "FF7 Disc 1.chd\nFF7 Disc 2.chd\n"
                "MGS.cue" -> "FILE \"MGS.bin\" BINARY\n"
                "Sonic.gdi" -> "1\n1 0 4 2352 track01.bin 0\n"
                else -> null
            }
        }
        assertTrue("ff7 disc 1.chd" in hidden)
        assertTrue("ff7 disc 2.chd" in hidden)
        assertTrue("mgs.bin" in hidden)
        assertTrue("track01.bin" in hidden)
        assertFalse("standalone.chd" in hidden)
    }

    @Test fun dreamcastFolderAndPs3DirRules() {
        val dcFolder = doc("Crazy Taxi (USA)", isDir = true)
        val picked = RomScanRules.pickDreamcastFolderGame(
            dcFolder,
            listOf(doc("disc.gdi"), doc("all.m3u")),
            emptyList(),
        )!!
        assertEquals("all.m3u", picked.doc.name)
        assertEquals("Crazy Taxi", picked.title)

        assertTrue(RomScanRules.isPs3DirGame("Demon's Souls.ps3"))
        assertFalse(RomScanRules.isPs3DirGame("PS3_GAME"))
    }

    @Test fun m3uSubdirectoryEntriesArePreservedAsNormalizedRelativePaths() {
        val psx = SystemDef("psx", "PS1", listOf("psx"), setOf(".m3u", ".chd"), null, listOf("duckstation"))
        val hidden = RomScanRules.hiddenCompanionNames(listOf(doc("FF7.m3u")), psx) {
            "discs\\FF7 Disc 1.chd\n./discs/FF7 Disc 2.chd\n"
        }
        assertTrue("discs/ff7 disc 1.chd" in hidden)
        assertTrue("discs/ff7 disc 2.chd" in hidden)
    }
}
