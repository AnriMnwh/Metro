package app.metro.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchPlanTest {
    private val eden = EmulatorDef(
        id = "eden",
        name = "Eden",
        packages = listOf("dev.eden.eden_emulator"),
        activity = "org.yuzu.yuzu_emu.activities.EmulationActivity",
        action = "android.intent.action.VIEW",
        categories = emptyList(),
        data = "{uri}",
        type = "application/octet-stream",
        flags = setOf(LaunchFlag.CLEAR_TASK),
        extras = listOf(ExtraDef.Str("Title", "{name}"), ExtraDef.StrArray("Files", listOf("{file}", "extra"))),
        resume = true,
    )

    private val rom = RomTarget(
        documentUri = "content://tree/1/document/2",
        documentId = "primary:Emulation/Switch/Mario, Luigi.nsp",
        displayName = "Mario, Luigi.nsp",
        titleId = null,
    )

    /** Bug: "Mario, Luigi.nsp" splits into two parameters. */
    @Test fun arraysSplitBeforeSubstitution() {
        val plan = buildLaunchPlan(eden, "dev.eden.eden_emulator", rom)!!
        assertEquals(listOf("Mario, Luigi.nsp", "extra"), plan.stringArrays["Files"])
        assertEquals("Mario, Luigi", plan.strings["Title"])
    }

    /** Bug: `{uri}` used only in an extra gets no grant. */
    @Test fun uriInAnExtraStillGrants() {
        val def = eden.copy(data = "{path}", extras = listOf(ExtraDef.Str("Rom", "{uri}")))
        val plan = buildLaunchPlan(def, "pkg", rom)!!
        assertEquals(listOf(rom.documentUri), plan.grantUris)
        assertEquals("/storage/emulated/0/Emulation/Switch/Mario, Luigi.nsp", plan.data)
    }

    /** Bug: RetroArch gets a content URI where it needs a path, or a missing value is substituted as empty. */
    @Test fun missingPlaceholderValueYieldsNull() {
        val def = eden.copy(data = "{path}")
        assertEquals(null, buildLaunchPlan(def, "pkg", rom.copy(documentId = null)))
        val noUri = buildLaunchPlan(eden, "pkg", rom.copy(documentUri = null))
        assertEquals(null, noUri)
        // Without {uri} anywhere, no grant is added.
        val pathOnly = buildLaunchPlan(def, "pkg", rom)!!
        assertTrue(pathOnly.grantUris.isEmpty())
    }

    /** Bug: A on the running ROM relaunches it; after Close game or a reboot A resumes a dead task. */
    @Test fun resumeOnlyMatchesALiveLaunchOfTheSameRom() {
        val log = listOf(
            RomLogRecord.Launch(1_000, "dev.eden.eden_emulator", "rom:switch/Mario.nsp", "Mario"),
            RomLogRecord.Launch(2_000, "dev.eden.eden_emulator", "rom:switch/Zelda.nsp", "Zelda"),
            RomLogRecord.End(3_000, "dev.eden.eden_emulator"),
        )
        assertFalse(shouldResume("rom:switch/Zelda.nsp", "dev.eden.eden_emulator", log, bootMs = 0))
        assertTrue(shouldResume("rom:switch/Zelda.nsp", "dev.eden.eden_emulator", log.dropLast(1), bootMs = 0))

        val rebooted = listOf(RomLogRecord.Launch(1_000, "dev.eden.eden_emulator", "rom:switch/Zelda.nsp", "Zelda"))
        assertFalse(shouldResume("rom:switch/Zelda.nsp", "dev.eden.eden_emulator", rebooted, bootMs = 5_000))
        assertTrue(shouldResume("rom:switch/Zelda.nsp", "dev.eden.eden_emulator", rebooted, bootMs = 1_000))
    }

    /** Bug: the title is lost in `runningLaunch`. */
    @Test fun runningLaunchKeepsTheTitle() {
        val log = listOf(RomLogRecord.Launch(1_000, "pkg", "rom:x/Y.nsp", "Y"))
        assertEquals("Y", runningLaunch("pkg", log, 0)?.title)
        // An End for another package must not end this one.
        assertEquals("Y", runningLaunch("pkg", log + RomLogRecord.End(2_000, "other"), 0)?.title)
        assertEquals(null, runningLaunch("pkg", log, 2_000))
    }

    @Test fun edenSetsOctetStreamAndVita3kGetsStringArray() {
        val edenPlan = buildLaunchPlan(eden, "dev.eden.eden_emulator", rom)!!
        assertEquals("application/octet-stream", edenPlan.type)
        assertEquals(rom.documentUri, edenPlan.data)

        val vita = EmulatorDef(
            id = "vita3k",
            name = "Vita3K",
            packages = listOf("org.vita3k.emulator"),
            activity = "org.vita3k.emulator.Emulator",
            action = "LAUNCH_{titleid}",
            categories = emptyList(),
            data = null,
            type = null,
            flags = emptySet(),
            extras = listOf(ExtraDef.StrArray("AppStartParameters", listOf("-r", "{titleid}"))),
        )
        val vitaPlan = buildLaunchPlan(vita, "org.vita3k.emulator", rom.copy(titleId = "PCSE00546"))!!
        assertEquals("LAUNCH_PCSE00546", vitaPlan.action)
        assertEquals(listOf("-r", "PCSE00546"), vitaPlan.stringArrays["AppStartParameters"])
    }
}
