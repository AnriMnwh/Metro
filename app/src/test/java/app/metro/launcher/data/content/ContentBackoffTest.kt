package app.metro.launcher.data.content

import app.metro.launcher.core.CONTENT_STALE_MS
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentBackoffTest {
    /** Bug caught (FablePerf 6): a failing source is refetched on every pane open, while Refresh must still fetch it. */
    @Test fun failingSourceWaitsForItsBackoffButRefreshBypassesIt() {
        val now = 10 * CONTENT_STALE_MS
        val once = FetchAttempt(now - 4 * 60_000L, failures = 1)
        assertFalse(dueForFetch(force = false, fetchedMs = 0L, attempt = once, nowMs = now))
        assertTrue(dueForFetch(force = true, fetchedMs = 0L, attempt = once, nowMs = now))
        assertTrue(dueForFetch(force = false, fetchedMs = 0L, attempt = once.copy(atMs = now - 5 * 60_000L), nowMs = now))
        // Doubling, capped at 1 h: 3 failures wait 20 min; 20 failures wait exactly 1 h.
        assertFalse(dueForFetch(false, 0L, FetchAttempt(now - 19 * 60_000L, 3), now))
        assertFalse(dueForFetch(false, 0L, FetchAttempt(now - 59 * 60_000L, 20), now))
        assertTrue(dueForFetch(false, 0L, FetchAttempt(now - 60 * 60_000L, 20), now))
    }
}
