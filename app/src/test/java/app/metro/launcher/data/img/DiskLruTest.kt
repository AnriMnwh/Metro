package app.metro.launcher.data.img

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskLruTest {
    private val root = File("build/tmp/DiskLruTest").apply { deleteRecursively() }
    private val dir = File(root, "img")
    private var now = 1_800_000_000_000L
    private val clock = { now }

    private fun blob(name: String, bytes: Int): File =
        File(root, "$name.part").apply { parentFile?.mkdirs(); writeBytes(ByteArray(bytes)) }

    private fun put(lru: DiskLru, key: String, bytes: Int) {
        now += 1_000
        lru.put(key, blob(key, bytes))
    }

    /** Bug: the cache grows past its cap (50 MB in production; 1000 bytes here). */
    @Test
    fun neverHoldsMoreThanTheCap() {
        val lru = DiskLru(dir, maxBytes = 1_000, clock = clock)
        repeat(12) { put(lru, "k$it", 300) }
        assertTrue("size ${lru.size}", lru.size <= 1_000)
        val onDisk = dir.listFiles()!!.sumOf { it.length() }
        assertTrue("on disk $onDisk", onDisk <= 1_000)
        // An entry bigger than the cap is not kept either.
        put(lru, "huge", 5_000)
        assertNull(lru.get("huge"))
        assertTrue(dir.listFiles()!!.sumOf { it.length() } <= 1_000)
    }

    /** Bug: the newest (or just-read) entry is evicted instead of the least recently used, also after a restart. */
    @Test
    fun evictsTheLeastRecentlyUsed() {
        val lru = DiskLru(dir, maxBytes = 1_000, clock = clock)
        put(lru, "a", 400)
        put(lru, "b", 400)
        now += 1_000
        assertNotNull(lru.get("a")) // a is now more recent than b
        put(lru, "c", 400)
        assertNull("b was least recently used", lru.get("b"))
        assertNotNull(lru.get("a"))
        now += 1_000
        assertNotNull(lru.get("c"))

        // Access order survives a new instance (mtime): c was read after a, so a goes first.
        val reopened = DiskLru(dir, maxBytes = 1_000, clock = clock)
        put(reopened, "d", 400)
        assertNull(reopened.get("a"))
        assertNotNull(reopened.get("c"))
        assertNotNull(reopened.get("d"))
        assertEquals(800L, reopened.size)
    }
}
