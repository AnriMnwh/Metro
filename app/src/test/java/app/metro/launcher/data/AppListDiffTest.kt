package app.metro.launcher.data

import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.data.apps.applyPackageChange
import org.junit.Assert.assertEquals
import org.junit.Test

class AppListDiffTest {
    private fun e(pkg: String, label: String, cls: String = "Main", update: Long = 0) =
        AppEntry(AppKey("$pkg/.$cls"), pkg, label, false, false, 0, update)

    private val base = listOf(e("a", "Alpha"), e("b", "Bravo"), e("c", "Charlie"))

    @Test fun uninstallRemovesEveryActivityOfPackage() {
        val cur = base + e("b", "Bravo 2", "Second")
        assertEquals(listOf("a", "c"), applyPackageChange(cur, "b", emptyList()).map { it.packageName })
    }

    @Test fun updateReplacesInsteadOfDuplicating() {
        val r = applyPackageChange(base, "b", listOf(e("b", "Bravo", update = 9)))
        assertEquals(3, r.size)
        assertEquals(9L, r.single { it.packageName == "b" }.lastUpdateTime)
    }

    @Test fun relabelAndInstallKeepCollatorOrder() {
        val r = applyPackageChange(base, "a", listOf(e("a", "zulu")))
        assertEquals(listOf("Bravo", "Charlie", "zulu"), r.map { it.label })
        val added = applyPackageChange(base, "d", listOf(e("d", "bravissimo"), e("x", "ignored")))
        assertEquals(listOf("Alpha", "bravissimo", "Bravo", "Charlie"), added.map { it.label })
    }
}
