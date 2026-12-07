package app.metro.launcher.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultIniTest {
    private fun loadDefaultIni(): String {
        val fromApp = File("src/main/assets/emulators/default.ini")
        val file = if (fromApp.isFile) fromApp else File("app/src/main/assets/emulators/default.ini")
        return file.readText()
    }

    @Test fun defaultIniParsesCleanlyAndAllSystemEmulatorsExist() {
        val parsed = parseDefinitions(loadDefaultIni(), "assets/emulators/default.ini")
        assertEquals(emptyList<DefError>(), parsed.errors)
        val defs = parsed.defs
        assertTrue(defs.systems.isNotEmpty())
        assertTrue(defs.emulators.isNotEmpty())

        for (sys in defs.systems) {
            for (emuId in sys.emulators) {
                assertTrue("system '${sys.id}' references missing emulator '$emuId'", emuId in defs.emulators)
            }
        }

        val sw = defs.systems.first { it.id == "switch" }
        assertTrue(sw.emulators.containsAll(listOf("eden", "kenji-nx")))

        for (sysId in listOf("gc", "wii")) {
            val s = defs.systems.first { it.id == sysId }
            assertTrue(s.emulators.containsAll(listOf("dolphin", "dolphin-mmjr", "dolphin-mmjr2")))
        }
    }

    @Test fun realDefinitionsBuildExpectedLaunchPlansForAmendment5Emulators() {
        val defs = parseDefinitions(loadDefaultIni(), "default.ini").defs
        val rom = RomTarget(
            documentUri = "content://com.android.externalstorage.documents/tree/primary%3AEmulation/document/primary%3AEmulation%2FSwitch%2FGame.nsp",
            documentId = "primary:Emulation/Switch/Game.nsp",
            displayName = "Game.nsp",
            titleId = "PCSE00546",
            treeRootId = "primary:Emulation",
        )

        val edenPlan = buildLaunchPlan(defs.emulators.getValue("eden"), "dev.eden.eden_emulator", rom)!!
        assertEquals("android.intent.action.VIEW", edenPlan.action)
        assertEquals("application/octet-stream", edenPlan.type)
        assertEquals(rom.documentUri, edenPlan.data)
        assertEquals(listOf(rom.documentUri), edenPlan.grantUris)

        val vitaPlan = buildLaunchPlan(defs.emulators.getValue("vita3k"), "org.vita3k.emulator", rom)!!
        assertEquals(listOf("-r", "PCSE00546"), vitaPlan.stringArrays["AppStartParameters"])

        val dolphinPlan = buildLaunchPlan(defs.emulators.getValue("dolphin"), "org.dolphinemu.dolphinemu", rom)!!
        assertNull(dolphinPlan.data)
        assertEquals(rom.documentUri, dolphinPlan.strings["AutoStartFile"])
        assertEquals(listOf(rom.documentUri), dolphinPlan.grantUris)

        val kenjiPlan = buildLaunchPlan(defs.emulators.getValue("kenji-nx"), "org.kenjinx.android", rom)!!
        assertEquals("org.kenjinx.android.LAUNCH_GAME", kenjiPlan.action)
        assertEquals(rom.documentUri, kenjiPlan.strings["bootPath"])
    }
}
