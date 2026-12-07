package app.metro.launcher.system

import app.metro.launcher.data.media.hasVisualMediaAccess
import app.metro.launcher.guide.MetroGuideService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformHardeningTest {

    @Test
    fun hasVisualMediaAccess_supportsPartialAccessOnApi34PlusOnly() {
        assertFalse(hasVisualMediaAccess(apiLevel = 33, imagesGranted = false, videoGranted = false, userSelectedGranted = true))
        assertFalse(hasVisualMediaAccess(apiLevel = 34, imagesGranted = true, videoGranted = false, userSelectedGranted = false))
        assertTrue(hasVisualMediaAccess(apiLevel = 33, imagesGranted = true, videoGranted = true, userSelectedGranted = false))
        assertTrue(hasVisualMediaAccess(apiLevel = 34, imagesGranted = false, videoGranted = false, userSelectedGranted = true))
        assertTrue(hasVisualMediaAccess(apiLevel = 37, imagesGranted = false, videoGranted = false, userSelectedGranted = true))
        assertFalse(hasVisualMediaAccess(apiLevel = 37, imagesGranted = false, videoGranted = false, userSelectedGranted = false))
    }

    @Test
    fun performGlobal_whenUnbound_returnsFalseSafely() {
        assertFalse(MetroGuideService.performGlobal(1))
    }
}
