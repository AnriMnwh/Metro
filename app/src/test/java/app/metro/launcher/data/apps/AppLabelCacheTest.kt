package app.metro.launcher.data.apps

import app.metro.core.apps.AppLabelCache
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppLabelCacheTest {
    @Test fun roundTripsAndSanitizesControlChars() {
        val dir = Files.createTempDirectory("metro-label-cache").toFile()
        try {
            val file = File(dir, AppLabelCache.FILE_NAME)
            val input = mapOf(
                "com.example.a/.Main" to AppLabelCache.Entry(100L, "Alpha\tGame\nTitle"),
                "com.example.b/.Main" to AppLabelCache.Entry(200L, "Beta"),
                "bad\tkey/.Main" to AppLabelCache.Entry(300L, "Bad"),
            )
            AppLabelCache.write(file, input)
            val read = AppLabelCache.read(file)
            assertEquals(2, read.size)
            assertEquals(AppLabelCache.Entry(100L, "Alpha Game Title"), read["com.example.a/.Main"])
            assertEquals(AppLabelCache.Entry(200L, "Beta"), read["com.example.b/.Main"])
            assertNull(read["bad\tkey/.Main"])
        } finally {
            dir.deleteRecursively()
        }
    }
}
