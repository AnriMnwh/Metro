package app.metro.launcher.data.art

import app.metro.launcher.core.ArtResult
import app.metro.launcher.core.EnsureResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class GameArtStoreTest {
    /**
     * Bug: a small file declaring huge dimensions passes the sampled-output check (20000² sampled by 32 is 0.4 MP),
     * so the decoder walks 400 MP of source on the art mutex.
     */
    @Test fun oversizeSourceIsRejectedBeforeDecoding() {
        assertFalse(decodeWithinBudget(20_000, 20_000, 32, 920, 430))
        assertFalse(decodeWithinBudget(64_001, 1_000, 64, 920, 430))
    }

    /**
     * Bug: ensure gives no terminal answer for a game reset to its icon or with no match, so its tile keeps observing
     * the strip scroll and re-enters ensure on every pass; an offline attempt is the only one worth retrying.
     */
    @Test fun resetAndNoMatchAreDoNotRetry() {
        val now = 1_000_000L
        assertEquals(EnsureResult.NEVER, ensureBlocked(Mark(reset = true), clientStopped = false, nowMs = now))
        assertEquals(EnsureResult.NEVER, ensureBlocked(Mark(noMatchUntilMs = now + 1), clientStopped = false, nowMs = now))
        assertNull(ensureBlocked(Mark(noMatchUntilMs = now - 1), clientStopped = false, nowMs = now))
        assertEquals(EnsureResult.NEVER, ensureOutcome(ArtResult.NotFound, clientStopped = false))
        assertEquals(EnsureResult.NEVER, ensureOutcome(ArtResult.Offline, clientStopped = true))
        assertEquals(EnsureResult.LATER, ensureOutcome(ArtResult.Offline, clientStopped = false))
    }
}
