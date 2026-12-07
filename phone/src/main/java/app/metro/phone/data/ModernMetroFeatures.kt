package app.metro.phone.data

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

// --- 2026 Digital Wellbeing / Screen Time Live Tile Source ---------------------------------------------------------

data class ScreenTimeSnapshot(
    val totalMinutesToday: Int,
    val formattedTotal: String,
    val topApps: List<Pair<String, String>>, // label to formatted duration
)

class ScreenTimeSource(private val context: Context) {
    private val app = context.applicationContext

    val hasAccess: Boolean
        get() {
            val ops = app.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }

    fun openUsageAccessSettings() {
        runCatching {
            app.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private val _snapshot = MutableStateFlow<ScreenTimeSnapshot?>(null)
    val snapshot: StateFlow<ScreenTimeSnapshot?> = _snapshot.asStateFlow()

    suspend fun refresh() {
        if (!hasAccess) {
            _snapshot.value = null
            return
        }
        _snapshot.value = withContext(Dispatchers.IO) { queryToday() }
    }

    private fun queryToday(): ScreenTimeSnapshot? = runCatching {
        val usm = app.getSystemService(UsageStatsManager::class.java) ?: return null
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfDay = cal.timeInMillis
        val now = System.currentTimeMillis()
        val stats = usm.queryAndAggregateUsageStats(startOfDay, now)
        val pm = app.packageManager
        val selfPkg = app.packageName

        val byApp = stats.values
            .filter { it.packageName != selfPkg && it.totalTimeInForeground >= 60_000L }
            .sortedByDescending { it.totalTimeInForeground }

        val totalMs = byApp.sumOf { it.totalTimeInForeground }
        val totalMin = (totalMs / 60_000L).toInt()
        val top = byApp.take(2).map { u ->
            val label = try {
                pm.getApplicationLabel(pm.getApplicationInfo(u.packageName, 0)).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                u.packageName.substringAfterLast('.')
            }
            label to formatMinutes((u.totalTimeInForeground / 60_000L).toInt())
        }
        ScreenTimeSnapshot(
            totalMinutesToday = totalMin,
            formattedTotal = formatMinutes(totalMin),
            topApps = top,
        )
    }.getOrNull()

    companion object {
        fun formatMinutes(mins: Int): String {
            val h = mins / 60
            val m = mins % 60
            return if (h > 0) "${h}h ${m}m" else "${m}m"
        }
    }
}
