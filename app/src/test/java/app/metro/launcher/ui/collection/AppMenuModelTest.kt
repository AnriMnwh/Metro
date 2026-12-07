package app.metro.launcher.ui.collection

import app.metro.launcher.core.Emulator
import app.metro.launcher.core.RomSystemStatus
import app.metro.launcher.core.SystemDef
import app.metro.launcher.ui.components.menuHeight
import app.metro.launcher.ui.theme.Metro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMenuModelTest {
    private fun page(
        manage: Boolean,
        pinned: Boolean = true,
        system: Boolean = false,
        game: Boolean = false,
        gameArtOn: Boolean = false,
        rom: Boolean = false,
    ) = appMenuActions(
        manage, pinned = pinned, game = game, hidden = false, system = system, gameArtOn = gameArtOn, rom = rom,
    )

    /** Bug: with every action available (pinned non-system game, game art on) a menu page runs off the 1080 px screen. */
    @Test fun allEightActionsFitOnScreen() {
        val main = page(manage = false, game = true, gameArtOn = true)
        val manage = page(manage = true, game = true, gameArtOn = true)
        assertEquals(8, (main - AppAction.MANAGE).size + manage.size)
        for (rows in listOf(main, manage)) {
            assertTrue(menuHeight(rows.size, APP_MENU_SYSTEM_ROWS) < Metro.Dimens.DesignHeight)
        }
    }

    /** Bug: "Move to front" offered for an app that is not pinned, or "Uninstall" for a system app. */
    @Test fun conditionalActions() {
        assertEquals(listOf(AppAction.LAUNCH, AppAction.PIN, AppAction.MANAGE), page(manage = false, pinned = false))
        assertEquals(
            listOf(AppAction.MARK_GAME, AppAction.HIDE, AppAction.APP_INFO),
            page(manage = true, system = true),
        )
    }

    /** Bug: "Change art" offered for a non-game (it would fetch art for an app) or with the game art feature off. */
    @Test fun changeArtOnlyForGamesWithTheFeatureOn() {
        assertTrue(AppAction.CHANGE_ART in page(manage = true, game = true, gameArtOn = true))
        assertTrue(AppAction.CHANGE_ART !in page(manage = true, game = false, gameArtOn = true))
        assertTrue(AppAction.CHANGE_ART !in page(manage = true, game = true, gameArtOn = false))
        assertTrue(AppAction.CHANGE_ART !in page(manage = false, game = true, gameArtOn = true))
    }

    /** Bug: a ROM menu offers App info, Uninstall or Mark as app, none of which a game file has a package for. */
    @Test fun romMenuHasNoPackageActions() {
        val main = page(manage = false, rom = true, game = true)
        val manage = page(manage = true, rom = true, game = true, gameArtOn = true)
        for (action in main + manage) {
            assertTrue(action !in setOf(AppAction.APP_INFO, AppAction.UNINSTALL, AppAction.MARK_GAME, AppAction.MARK_APP))
        }
        assertEquals(
            listOf(AppAction.LAUNCH, AppAction.PLAY_WITH, AppAction.UNPIN, AppAction.MOVE_TO_FRONT, AppAction.MANAGE),
            main,
        )
        assertEquals(listOf(AppAction.CHANGE_ART, AppAction.HIDE), manage)
        assertEquals(listOf(AppAction.HIDE), page(manage = true, rom = true, game = true, gameArtOn = false))
    }

    /** Bug: a ROM's main page plus its side-by-side row runs off the 1080 px screen. */
    @Test fun romMainPageWithSideRowFits() {
        val pinned = page(manage = false, rom = true, game = true)
        assertEquals(5, pinned.size)
        val unpinned = page(manage = false, pinned = false, rom = true, game = true)
        assertEquals(4, unpinned.size)
        // The running-ROM row is added by the menu, so budget one more row than the page lists.
        assertTrue(menuHeight(pinned.size + 1, APP_MENU_SYSTEM_ROWS) < Metro.Dimens.DesignHeight)
        assertTrue(menuHeight(unpinned.size + 1, APP_MENU_SYSTEM_ROWS) < Metro.Dimens.DesignHeight)
    }

    /** Bug: Play with offered on an app, whose launch does not choose an emulator. */
    @Test fun playWithOnlyForRoms() {
        assertTrue(AppAction.PLAY_WITH in page(manage = false, rom = true, game = true))
        assertTrue(AppAction.PLAY_WITH !in page(manage = false, rom = false, game = true))
    }

    /** Play with resolves effective default from system default or first installed, and marks overrides accurately. */
    @Test fun playWithEffectiveDefaultAndOverride() {
        val eden = Emulator("eden", "dev.eden", "Eden")
        val kenji = Emulator("kenji", "org.kenjinx", "Kenji-NX")
        val sys = SystemDef("switch", "Switch", listOf("switch"), setOf(".nsp"), null, listOf("eden", "kenji"))

        val withExplicitDefault = RomSystemStatus(sys, games = 1, installed = listOf(eden, kenji), default = eden)
        val noOverride = playWithState(current = eden, system = withExplicitDefault)
        assertEquals(eden, noOverride.effectiveDefault)
        assertEquals("System default (Eden)", noOverride.defaultLabel)
        assertFalse(noOverride.hasOverride)

        val overridden = playWithState(current = kenji, system = withExplicitDefault)
        assertTrue(overridden.hasOverride)

        val fallbackDefault = RomSystemStatus(sys, games = 1, installed = listOf(eden, kenji), default = null)
        val fallback = playWithState(current = null, system = fallbackDefault)
        assertEquals(eden, fallback.effectiveDefault)
        assertEquals("System default (Eden)", fallback.defaultLabel)
        assertFalse(fallback.hasOverride)
    }
}
