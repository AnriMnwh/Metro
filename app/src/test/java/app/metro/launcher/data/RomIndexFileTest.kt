package app.metro.launcher.data

import app.metro.launcher.core.RomLogRecord
import app.metro.launcher.core.RomRoot
import app.metro.launcher.data.roms.RomIndexFile
import app.metro.launcher.data.roms.RomLaunchLogFile
import app.metro.launcher.data.roms.RomPrefsStore
import app.metro.launcher.data.roms.RomRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class RomIndexFileTest {
    private val switch = RomRecord(
        system = "switch",
        relativePath = "Mario Odyssey [0100000000010000]/Mario Odyssey [0100000000010000].nsp",
        sizeBytes = 4_294_967_296L,
        lastModified = 1_764_590_400_000L,
        treeUri = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AEmulation",
        documentId = "1A2B-3C4D:Emulation/switch/Mario Odyssey [0100000000010000]/Mario Odyssey [0100000000010000].nsp",
        displayName = "Mario Odyssey [0100000000010000].nsp",
        title = "Mario Odyssey",
        titleId = null,
    )
    private val vita = RomRecord(
        system = "psvita",
        relativePath = "PCSE00001",
        sizeBytes = 0L,
        lastModified = 0L,
        treeUri = "content://com.android.externalstorage.documents/tree/primary%3AEmulation",
        documentId = "primary:Emulation/psvita/ux0/app/PCSE00001",
        displayName = "PCSE00001",
        title = "Uncharted: Golden Abyss",
        titleId = "PCSE00001",
    )

    /** Bug: the index loses a field (size, the document id, the title, the Vita id) and a launch or a tile is wrong. */
    @Test fun indexLinesRoundTripEveryField() {
        val text = RomIndexFile.format(listOf(vita, switch))
        assertEquals(listOf(switch, vita).sortedBy { it.relativePath }, RomIndexFile.parse(text).sortedBy { it.relativePath })
        assertEquals(text, RomIndexFile.format(RomIndexFile.parse(text)))
    }

    /** Bug: one damaged line costs the whole ROM list. */
    @Test fun indexSkipsDamagedLines() {
        val text = RomIndexFile.format(listOf(switch)) + "switch\tonly-three\tfields\n" + "\n"
        assertEquals(listOf(switch), RomIndexFile.parse(text))
    }

    /** Bug: a launch or a run end is lost on round-trip, so the running ROM is credited to the emulator. */
    @Test fun launchLogRoundTripsLaunchesAndEnds() {
        val records = listOf<RomLogRecord>(
            RomLogRecord.Launch(1_764_590_400_000L, "dev.eden.eden_emulator.nightly", "rom:switch/Mario.nsp", "Mario"),
            RomLogRecord.End(1_764_590_401_000L, "dev.eden.eden_emulator.nightly"),
            RomLogRecord.Launch(1_764_590_402_000L, "org.dolphinemu.dolphinemu", "rom:gc/Zelda.iso", "Zelda"),
        )
        val text = RomLaunchLogFile.format(records)
        assertEquals(records, RomLaunchLogFile.parse(text))
        assertEquals(text, RomLaunchLogFile.format(RomLaunchLogFile.parse(text)))
    }

    /** Bug: a half-written line makes the log unreadable, so resume stops working entirely. */
    @Test fun launchLogSkipsDamagedLines() {
        val text = "l\tnot-a-time\tpkg\trom:x\tt\n" + "e\t1\t\n" + "x\t1\tpkg\n" +
            "l\t2\tpkg\trom:x\ttitle\n"
        assertEquals(listOf(RomLogRecord.Launch(2L, "pkg", "rom:x", "title")), RomLaunchLogFile.parse(text))
    }

    /** Bug: the roots or an emulator choice is lost on rewrite, so the folder is asked for again. */
    @Test fun rootAndChoiceLinesRoundTrip() {
        val roots = listOf(
            RomRoot("content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AEmulation", "Emulation", true),
            RomRoot("content://com.android.externalstorage.documents/tree/primary%3AGames", "Games", true),
        )
        assertEquals(roots, RomPrefsStore.decodeRoots(RomPrefsStore.encodeRoots(roots)))

        val defaults = mapOf("switch" to "eden|dev.eden.eden_emulator.nightly", "gc" to "dolphin|org.dolphinemu.dolphinemu")
        assertEquals(defaults, RomPrefsStore.decodePairs(RomPrefsStore.encodePairs(defaults)))

        val games = mapOf("rom:gc/Zelda.iso" to "dolphin|org.dolphinemu.dolphinemu")
        assertEquals(games, RomPrefsStore.decodePairs(RomPrefsStore.encodePairs(games)))
        assertEquals(emptyList<RomRoot>(), RomPrefsStore.decodeRoots("garbage line\n\n"))
    }

    @Test fun launchLogDropsFutureTimestampsAndCapsCount() {
        val dir = java.nio.file.Files.createTempDirectory("metro-log-test").toFile()
        try {
            val file = java.io.File(dir, "launch.tsv")
            val now = 1_764_600_000_000L
            for (i in 1..520) {
                RomLaunchLogFile.append(
                    file,
                    RomLogRecord.Launch(now - (520 - i) * 100L, "pkg", "rom:switch/g$i.nsp", "G$i"),
                    now,
                )
            }
            // Far-future record should be dropped
            RomLaunchLogFile.append(
                file,
                RomLogRecord.Launch(now + 24L * 60 * 60 * 1000, "pkg", "rom:switch/future.nsp", "Future"),
                now,
            )
            val read = RomLaunchLogFile.read(file)
            assertEquals(RomLaunchLogFile.MAX_RECORDS, read.size)
            assertEquals(false, read.any { (it as? RomLogRecord.Launch)?.romId == "rom:switch/future.nsp" })
        } finally {
            dir.deleteRecursively()
        }
    }
}
