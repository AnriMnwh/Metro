package app.metro.core

import app.metro.core.system.DeviceProfileDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileDetectorTest {

    @Test
    fun matchesKnownHandheld_detectsGamingHandheldsAndRejectsPhones() {
        assertTrue(DeviceProfileDetector.matchesKnownHandheld("Retroid", "Retroid", "Retroid Pocket 6", "rp6"))
        assertTrue(DeviceProfileDetector.matchesKnownHandheld("AYN", "AYN", "Odin2", "odin2"))
        assertTrue(DeviceProfileDetector.matchesKnownHandheld("AYANEO", "AYANEO", "Pocket S", "pockets"))
        assertTrue(DeviceProfileDetector.matchesKnownHandheld("Anbernic", "Anbernic", "RG556", "rg556"))
        assertTrue(DeviceProfileDetector.matchesKnownHandheld("Logitech", "Logitech", "GR0006", "gcloud"))

        assertFalse(DeviceProfileDetector.matchesKnownHandheld("Google", "google", "Pixel 9 Pro", "caiman"))
        assertFalse(DeviceProfileDetector.matchesKnownHandheld("samsung", "samsung", "SM-F956U", "q6q"))
        assertFalse(DeviceProfileDetector.matchesKnownHandheld("OnePlus", "OnePlus", "CPH2583", "OP594DL1"))
        // Regression: codenames containing short substrings like "ayn" in "wayne" must NOT trigger false positives!
        assertFalse(DeviceProfileDetector.matchesKnownHandheld("Xiaomi", "Xiaomi", "Mi 6X", "wayne"))
    }
}
