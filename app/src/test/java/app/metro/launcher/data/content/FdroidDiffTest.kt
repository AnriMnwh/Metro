package app.metro.launcher.data.content

import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.SourceKind
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FdroidDiffTest {
    private val since = 1_796_000_000_000L
    private val izzy = ContentSource("izzy", SourceKind.IZZY, "IzzyOnDroid", "https://apt.izzysoft.de/fdroid/repo")

    // Shapes taken from a real IzzyOnDroid index-v2 diff (2026-12-01).
    private val diff = """
{"repo": {"timestamp": 1796151096000},
 "packages": {
  "com.gone.app": null,
  "rocks.new.app": {
    "metadata": {"added": 1796092584000, "lastUpdated": 1796092584000,
      "name": {"de": "Neue App", "en-US": "New &amp; Shiny"},
      "summary": {"en-US": "Brand new"},
      "icon": {"en-US": {"name": "/rocks.new.app/en-US/icon.png", "sha256": "ab", "size": 10}},
      "featureGraphic": null},
    "versions": {
      "0915ea": null,
      "e2028c": {"added": 1796092584000, "file": {"name": "/rocks.new.app_153.apk", "size": 3},
                 "manifest": {"versionName": "1.7.1", "versionCode": 153, "usesSdk": {"minSdkVersion": 24},
                              "usesPermission": [{"name": "android.permission.WAKE_LOCK"}, {"name": "x\"y\\z\u00e9"}]}}
    }
  },
  "com.androidvip.sysctlgui": {
    "metadata": {"added": 1788226585000, "lastUpdated": 1796092388000},
    "versions": {
      "977e01": null,
      "aa": {"manifest": {"versionName": "3.3.9", "versionCode": 25}},
      "ee2355": {"added": 1796092388000, "manifest": {"versionName": "3.4.0", "versionCode": 26}},
      "f8a12d": {"releaseChannels": ["Beta"]}
    }
  },
  "app.fluffy": {"metadata": {"added": 1791482094000}, "versions": []},
  "org.unknown.updated": {"metadata": {"lastUpdated": 1796092000000, "icon": {"en-US": {"sha256": "cd", "size": 9}}}}
 }
}"""

    private fun parse() = parseFdroidDiff(StringReader(diff), since, 30, listOf("en-US")) { pkg ->
        if (pkg == "com.androidvip.sysctlgui") "SysCtl GUI" else null
    }

    /** Bug: a removed package (`null` merge patch) crashes the parse or shows up as an item. */
    @Test
    fun removedPackagesAreSkippedAndTheRestStillParse() {
        val pkgs = parse().map { it.packageName }
        assertFalse("com.gone.app" in pkgs)
        assertTrue("rocks.new.app" in pkgs)
    }

    /**
     * Bug: a hostile, deeply nested entry.json (within the 256 KB cap) overflows the stack and crashes the app. Android's
     * org.json has no depth limit, so entry.json must be read with a depth cap; nesting past it means "no diff".
     */
    @Test
    fun deeplyNestedEntryJsonIsRejectedWithoutCrashing() {
        val sha = "a".repeat(64)
        val junk = "[".repeat(100) + "]".repeat(100)
        val deep = """{"timestamp": 2, "junk": $junk, "diffs": {"1": {"name": "/diff/1.json", "sha256": "$sha", "size": 10}}}"""
        assertEquals(DiffRef("/diff/1.json", sha, 10, 1, 2), pickDiff(deep.replace(junk, "[[]]"), 1L shl 20))
        assertNull(pickDiff(deep, 1L shl 20))
        assertNull(pickDiff("""{"timestamp": 1, "diffs": {"1": """ + "[".repeat(200_000), 1L shl 20))
    }

    /** Bug: an updated app is listed as "New" (or a re-dated old app shows at all). */
    @Test
    fun updatedAppsAreNotListedAsNew() {
        val apps = parse().associateBy { it.packageName }
        // org.unknown.updated has no name anywhere; app.fluffy only had its old `added` re-dated.
        assertEquals(setOf("rocks.new.app", "com.androidvip.sysctlgui"), apps.keys)

        val fresh = apps.getValue("rocks.new.app")
        assertTrue(fresh.isNew)
        assertEquals("New & Shiny", fresh.name)
        val freshItem = fdroidItem(fresh, izzy)
        assertEquals("New · IzzyOnDroid", freshItem.subtitle)
        assertEquals("https://apt.izzysoft.de/fdroid/repo/rocks.new.app/en-US/icon.png", freshItem.imageUrl)
        assertEquals("https://apt.izzysoft.de/fdroid/index/apk/rocks.new.app", freshItem.link)

        // Old `added`, new `lastUpdated`: updated, named by the lookup (the patch carries no name), newest version.
        val updated = apps.getValue("com.androidvip.sysctlgui")
        assertFalse(updated.isNew)
        assertEquals("SysCtl GUI", updated.name)
        assertEquals(1_796_092_388_000L, updated.dateMs)
        assertEquals("Updated 3.4.0", fdroidItem(updated, izzy).subtitle)
    }

    @Test
    fun unsafeRepoPathsAreRejected() {
        val sha = "a".repeat(64)
        val traversal = """{"timestamp": 2, "diffs": {"1": {"name": "/../secret.json?x=1", "sha256": "$sha", "size": 10}}}"""
        assertNull(pickDiff(traversal, 1L shl 20))
        val badIcon = FdroidApp("com.ex", "Ex", null, "/../../icon.png", null, 1L, "1.0", true)
        assertNull(fdroidItem(badIcon, izzy).imageUrl)
    }
}
