package app.metro.launcher.core

import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RomNamesTest {
    /** Bug: "Super Mario Odyssey [0100000000010000][v0] (US).nsp" is not cleaned. */
    @Test fun cleanTitleDropsExtensionAndTagGroups() {
        assertEquals("Super Mario Odyssey", cleanTitle("Super Mario Odyssey [0100000000010000][v0] (US).nsp"))
        assertEquals("Game", cleanTitle("Game  (v1.0).zip"))
        // A name that is only tags keeps its raw form instead of becoming empty.
        assertEquals("(USA)", cleanTitle("(USA).nsp"))
    }

    /** Bug: an update or DLC file becomes a game. */
    @Test fun ignoreRegexDropsUpdatesAndDlc() {
        val system = parseDefinitions("[system switch]\nignore = \\[(UPD|DLC)]\n", "t").defs.systems.single()
        val ignore = system.ignore!!
        assertTrue(ignore.containsMatchIn("Game [UPD].nsp"))
        assertTrue(ignore.containsMatchIn("Game [DLC].nsp"))
        assertTrue(!ignore.containsMatchIn("Game [0100000000010000][v0] (US).nsp"))
    }

    /** Bug: a tab in a name corrupts the newline-joined pin list. */
    @Test fun romKeyRejectsControlSeparators() {
        assertNull(romKey("switch", "Game\t[UPD].nsp"))
        assertNull(romKey("switch", "Game\n.nsp"))
        assertNull(romKey("switch", "   "))
        assertNull(romKey("switch", "../secret.nsp"))
        assertNull(romKey("bad/sys", "Game.nsp"))
        assertEquals(AppKey("rom:switch/Zelda.nsp"), romKey("switch", "/Zelda.nsp"))
    }

    /** Bug: a crafted documentId or non-external authority escapes the granted SAF tree. */
    @Test fun externalStoragePathRejectsTraversalAndForeignAuthority() {
        assertEquals("/storage/emulated/0/Emulation/Switch/x.nsp", externalStoragePath("primary:Emulation/Switch/x.nsp"))
        assertEquals("/storage/emulated/0", externalStoragePath("primary:"))
        assertEquals("/storage/1A2B-3C4D/Emulation/x.iso", externalStoragePath("1A2B-3C4D:Emulation/x.iso"))
        assertNull(externalStoragePath("no-volume"))
        assertNull(externalStoragePath("primary:../etc/passwd"))
        assertNull(externalStoragePath("primary:Emulation/../../x"))
        assertNull(externalStoragePath("primary:/Emulation/x"))
        assertNull(externalStoragePath("primary:Emulation\\x"))
        assertNull(externalStoragePath("primary:Emulation/x\u0000.nsp"))
        assertNull(externalStoragePath("primary:Emulation/x.nsp", treeRootId = "primary:Other"))
        assertNull(externalStoragePath("primary:Emulation/x.nsp", authority = "com.evil.provider"))
        assertEquals(
            "/storage/1A2B-3C4D/Emulation/Switch/x.nsp",
            externalStoragePath("1A2B-3C4D:Emulation/Switch/x.nsp", treeRootId = "1A2B-3C4D:Emulation"),
        )
    }

    /** Bug: an SFO TITLE with tabs or newlines injects TSV records. */
    @Test fun sfoTitleStripsTsvSeparators() {
        assertEquals("Game Fake Line", sfoTitle(sfo("Game\tFake\nLine")))
    }

    /** Bug: updates or bit-12 DLCs (like ...300x) are treated as BASE Switch games. */
    @Test fun switchTitleIdClassificationCoversAllSixAmendment5Cases() {
        assertEquals(SwitchFileKind.BASE, classifySwitchTitle("Game [0100152000022000].nsp"))
        assertEquals(SwitchFileKind.UPDATE, classifySwitchTitle("Game [0100152000022800].nsp"))
        assertEquals(SwitchFileKind.UPDATE, classifySwitchTitle("Game [01006F8002326800].nsp"))
        assertEquals(SwitchFileKind.DLC, classifySwitchTitle("Game [01006F80023273E8].nsp"))
        assertEquals(SwitchFileKind.DLC, classifySwitchTitle("Game [01006F800232712D].nsp"))
        assertEquals(SwitchFileKind.DLC, classifySwitchTitle("Game [010015200002300x].nsp"))
        assertEquals(SwitchFileKind.BASE, classifySwitchTitle("Game Without Id.nsp"))
    }

    /** Bug: a CRLF `.psvita` file fails to trim or extract the title ID. */
    @Test fun psvitaTitleIdTrimsCrlf() {
        assertEquals("PCSE00546", psvitaTitleId("  PCSE00546 \r\n"))
    }

    @Test fun companionParsersExtractM3uCueAndGdiTargets() {
        val m3u = "# multi-disc\nDisc 1.chd\r\nsub/Disc 2.chd\n"
        assertEquals(setOf("disc 1.chd", "sub/disc 2.chd", "disc 2.chd"), parseM3uEntries(m3u))

        val cue = "FILE \"Final Fantasy VII (Disc 1).bin\" BINARY\n  TRACK 01 MODE2/2352\n"
        assertEquals(setOf("final fantasy vii (disc 1).bin"), parseCueEntries(cue))

        val gdi = "3\n1 0 4 2352 track01.bin 0\n2 450 0 2352 \"track 02.raw\" 0\n"
        assertEquals(setOf("track01.bin", "track 02.raw"), parseGdiEntries(gdi))
    }

    /** Bug: `.psvita` or an SFO TITLE is mis-parsed, or a truncated SFO throws. */
    @Test fun vitaTitleIdAndSfoTitle() {
        assertEquals("PCSE00001", psvitaTitleId("%INJECT%=Games/PCSE00001.psvita\n"))
        assertNull(psvitaTitleId("PCSE0001"))

        assertEquals("Super Mario Odyssey", sfoTitle(sfo("Super Mario Odyssey")))
        assertNull(sfoTitle(sfo("Super Mario Odyssey").copyOf(10))) // truncated: no throw
        assertNull(sfoTitle(ByteArray(64)))
    }

    /** A PARAM.SFO with one UTF-8 TITLE key. */
    private fun sfo(title: String): ByteArray {
        val keys = "TITLE\u0000".toByteArray(StandardCharsets.UTF_8)
        val data = title.toByteArray(StandardCharsets.UTF_8) + 0
        val keyStart = 0x14 + 16
        val dataStart = keyStart + keys.size
        val out = ByteArray(dataStart + data.size)
        fun le16(at: Int, v: Int) {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        fun le32(at: Int, v: Int) {
            le16(at, v and 0xFFFF)
            le16(at + 2, (v ushr 16) and 0xFFFF)
        }
        le32(0, 0x46535000)
        le32(4, 0x101)
        le32(8, keyStart)
        le32(12, dataStart)
        le32(16, 1)
        le16(0x14, 0) // key offset
        le16(0x16, 0x0204) // UTF-8
        le32(0x18, data.size)
        le32(0x1C, data.size)
        le32(0x20, 0) // data offset
        keys.copyInto(out, keyStart)
        data.copyInto(out, dataStart)
        return out
    }
}
