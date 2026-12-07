package app.metro.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SnapMainKeyTest {
    private fun app(label: String, pkg: String = label.lowercase()) = AppEntry(
        key = AppKey("$pkg/.Main"),
        packageName = pkg,
        label = label,
        isSystem = false,
        isGame = false,
        firstInstallTime = 0,
        lastUpdateTime = 0,
    )

    private fun rom(path: String, emulator: String) = AppEntry(
        key = romKey("switch", path)!!,
        packageName = "",
        label = path.substringBefore('.'),
        isSystem = false,
        isGame = true,
        firstInstallTime = 0,
        lastUpdateTime = 0,
        rom = RomRef("switch", 42, emulator),
    )

    /** Bug: the ROM key reaches the split launch, so its emulator gets the ROM intent again and swaps the game. */
    @Test fun romMapsToItsEmulatorsLauncherEntry() {
        val eden = app("Eden", "dev.eden.eden_emulator")
        val game = rom("Game.nsp", "dev.eden.eden_emulator")
        val other = rom("Other.nsp", "dev.eden.eden_emulator")
        assertEquals(eden.key, snapMainKey(game.key, listOf(eden, game, other)))
    }

    /** Bug: a ROM whose emulator is not installed yields a key instead of null. */
    @Test fun romWithoutItsEmulatorHasNoMain() {
        val game = rom("Game.nsp", "dev.eden.eden_emulator")
        assertNull(snapMainKey(game.key, listOf(game, app("Notes", "p.notes"))))
    }

    /** A ROM key that is not in the list is refused, never passed through. */
    @Test fun unlistedRomKeyHasNoMain() {
        assertNull(snapMainKey(rom("Game.nsp", "dev.eden.eden_emulator").key, listOf(app("Notes", "p.notes"))))
    }

    /** An app key is its own main. */
    @Test fun appIsItsOwnMain() {
        val notes = app("Notes", "p.notes")
        assertEquals(notes.key, snapMainKey(notes.key, listOf(notes)))
    }
}
