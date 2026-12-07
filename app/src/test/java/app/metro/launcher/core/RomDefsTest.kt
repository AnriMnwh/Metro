package app.metro.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RomDefsTest {
    private val builtins = """
        [system switch]
        name = Nintendo Switch
        folders = switch
        extensions = nsp,xci
        ignore = \[(UPD|DLC)]

        [emulator eden]
        name = Eden
        packages = dev.eden.eden_emulator
        activity = org.yuzu.yuzu_emu.activities.EmulationActivity
        action = android.intent.action.VIEW
        data = {uri}
        extra-array.AppStartParameters = -r,{titleid}

        [ports]
        packages = org.nx2a.*
    """.trimIndent()

    private val builtin = parseDefinitions(builtins, "builtin").defs

    /** Bug: one typo in the user's emulators.ini wipes the built-in emulators. */
    @Test fun invalidSectionKeepsTheBuiltInAndReportsItsLine() {
        val overlay = """
            [emulator eden]
            name = Eden
            packages = dev.eden.eden_emulator
            activity = x
            bogus = 1
        """.trimIndent()
        val r = parseDefinitions(overlay, "emulators.ini", builtin)
        assertEquals(builtin.emulators, r.defs.emulators)
        val e = r.errors.first()
        assertEquals("emulators.ini", e.source)
        assertEquals(5, e.line)
    }

    /** Bug: an overlay section fails to replace the same id. */
    @Test fun overlaySectionReplacesTheSameId() {
        val overlay = """
            [system switch]
            name = Switch (custom)
            extensions = nsp
        """.trimIndent()
        val r = parseDefinitions(overlay, "emulators.ini", builtin)
        assertEquals(emptyList<DefError>(), r.errors)
        val s = r.defs.systems.single { it.id == "switch" }
        assertEquals("Switch (custom)", s.name)
        assertEquals(setOf(".nsp"), s.extensions)
        assertEquals(listOf("switch"), s.folders) // omitted: defaults to the id
        assertEquals(builtin.emulators, r.defs.emulators)
        assertEquals(listOf("org.nx2a.*"), r.defs.portPrefixes)
    }

    /** Bug: a reported error points at the wrong line. */
    @Test fun errorsPointAtTheirOwnLine() {
        val text = """
            [system gba]
            name = GBA
            name = GBA again
            extensions = gba
        """.trimIndent()
        val r = parseDefinitions(text, "t.ini")
        assertEquals(3, r.errors.first().line)
        assertTrue("duplicate key", r.errors.first().message.contains("duplicate"))
        assertTrue(r.defs.systems.isEmpty())

        val unknown = """
            [system gba]
            name = GBA
            wat = 1
        """.trimIndent()
        assertEquals(3, parseDefinitions(unknown, "t.ini").errors.single().line)
    }

    /** Bug: a folder named "Switch" is not matched by the "switch" alias. */
    @Test fun folderMatchIsCaseInsensitive() {
        assertEquals("switch", matchSystem("Switch", builtin.systems)?.id)
        assertEquals("switch", matchSystem(" switch ", builtin.systems)?.id)
        assertNotNull(matchSystem("SWITCH", builtin.systems))
        assertEquals(null, matchSystem("wiiu", builtin.systems))
    }

    @Test fun invalidSectionIdsAndOverlayConfinementAreRejected() {
        val badId = parseDefinitions("[system ../evil]\nname = Bad\n", "overlay.ini", builtin)
        assertTrue(badId.errors.isNotEmpty())
        assertEquals(builtin.systems, badId.defs.systems)

        val evilOverlay = """
            [emulator evil]
            name = Evil
            packages = com.android.settings
            activity = com.android.settings.Settings
            data = {uri}
        """.trimIndent()
        val evil = parseDefinitions(evilOverlay, "overlay.ini", builtin)
        assertTrue(evil.errors.any { "unapproved" in it.message })
        assertEquals(builtin.emulators, evil.defs.emulators)

        val badScheme = """
            [emulator eden]
            name = Eden
            packages = dev.eden.eden_emulator
            activity = org.yuzu.yuzu_emu.activities.EmulationActivity
            data = file:///etc/passwd
        """.trimIndent()
        assertTrue(parseDefinitions(badScheme, "overlay.ini", builtin).errors.isNotEmpty())

        val goodCustom = """
            [emulator eden_alt]
            name = Eden Custom
            packages = dev.eden.eden_emulator
            activity = org.yuzu.yuzu_emu.activities.EmulationActivity
            action = android.intent.action.VIEW
            data = {uri}
            extra.custom = 1
        """.trimIndent()
        val ok = parseDefinitions(goodCustom, "overlay.ini", builtin)
        assertEquals(emptyList<DefError>(), ok.errors)
        assertTrue("eden_alt" in ok.defs.emulators)
    }

    @Test fun unsafeOverlayIgnoreRegexIsRejected() {
        for (bad in listOf("(a+)+$", "(a|aa)+$", "(a?)+$", "([]|a+)+", "([]]|a+)+")) {
            val redos = """
                [system switch]
                name = Switch
                ignore = $bad
            """.trimIndent()
            val r = parseDefinitions(redos, "overlay.ini", builtin)
            assertTrue("Expected $bad to be rejected", r.errors.any { "unsafe ignore regex" in it.message })
            assertEquals(builtin.systems, r.defs.systems)
        }
    }
}
