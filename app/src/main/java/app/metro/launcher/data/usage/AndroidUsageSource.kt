package app.metro.launcher.data.usage

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import app.metro.launcher.core.ForegroundSession
import app.metro.launcher.core.RecentAppRecord
import app.metro.launcher.core.StorageInfo
import app.metro.launcher.core.UsageEvt
import app.metro.launcher.core.UsageKind
import app.metro.launcher.core.UsageSource
import app.metro.launcher.core.currentSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidUsageSource(private val context: Context) : UsageSource {
    override val hasAccess: Boolean
        get() {
            val ops = context.getSystemService(AppOpsManager::class.java)
            val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }

    override fun openAccessSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override suspend fun lastForegroundApp(excludingPackage: String): String? {
        if (!hasAccess) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val launchable = launchablePackages(excludingPackage)
                val now = System.currentTimeMillis()
                // The previous app almost always ran minutes ago: scan the short window first, the day only as a fallback.
                lastResumed(launchable, now, SHORT_WINDOW_MS) ?: lastResumed(launchable, now, DAY_MS)
            }.getOrNull()
        }
    }

    override suspend fun recentForegroundApps(excludingPackage: String, limit: Int): List<RecentAppRecord> {
        if (!hasAccess || limit <= 0) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                val launchable = launchablePackages(excludingPackage)
                val now = System.currentTimeMillis()
                val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(now - DAY_MS, now)
                    ?: return@runCatching emptyList()
                val latest = HashMap<String, Long>()
                val e = UsageEvents.Event()
                while (events.hasNextEvent()) {
                    events.getNextEvent(e)
                    val pkg = e.packageName
                    if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED && pkg != null && pkg in launchable) {
                        val prev = latest[pkg]
                        if (prev == null || e.timeStamp > prev) latest[pkg] = e.timeStamp
                    }
                }
                val pm = context.packageManager
                latest.entries
                    .sortedByDescending { it.value }
                    .take(limit)
                    .map { (pkg, atMs) ->
                        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
                            .getOrDefault(pkg)
                        RecentAppRecord(packageName = pkg, lastUsedMs = atMs, label = label)
                    }
            }.getOrDefault(emptyList())
        }
    }

    /**
     * Only apps the user can launch: Recents/Overview, permission dialogs and launchers the package filter hides from
     * us also resume, and "previous app" must never resolve to them. Built once per lookup.
     */
    private fun launchablePackages(excludingPackage: String): Set<String> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = pm.queryIntentActivities(launcher, 0).mapTo(HashSet()) { it.activityInfo.packageName }
        launchable.remove(excludingPackage)
        launchable.remove(context.packageName)
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        pm.queryIntentActivities(home, 0).forEach { launchable.remove(it.activityInfo.packageName) }
        return launchable
    }

    private fun lastResumed(launchable: Set<String>, now: Long, windowMs: Long): String? {
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(now - windowMs, now)
        val e = UsageEvents.Event()
        var last: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED && e.packageName in launchable) last = e.packageName
        }
        return last
    }

    override suspend fun appSizeBytes(packageName: String): Long? {
        if (!hasAccess) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val s = context.getSystemService(StorageStatsManager::class.java)
                    .queryStatsForPackage(StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle())
                s.appBytes + s.dataBytes + s.cacheBytes
            }.getOrNull()
        }
    }

    override suspend fun storage(): StorageInfo? {
        if (!hasAccess) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val fs = StatFs(Environment.getDataDirectory().path)
                StorageInfo(fs.totalBytes, fs.availableBytes)
            }.getOrNull()
        }
    }

    /** One query of the last 12 h, made when the in-game Guide opens; nothing runs while playing. */
    override suspend fun foregroundSession(): ForegroundSession? {
        if (!hasAccess) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val now = System.currentTimeMillis()
                val pm = context.packageManager
                // Recents (Overview) belongs to the stock launcher, which is a HOME package too.
                val ignore = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                    .mapTo(HashSet()) { it.activityInfo.packageName }
                ignore += context.packageName
                val session = currentSession(sessionEvents(now - SESSION_WINDOW_MS, now), ignore) ?: return@runCatching null
                val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(session.id, 0)).toString() }
                    .getOrDefault(session.id)
                ForegroundSession(session.id, label, session.sinceMs)
            }.getOrNull()
        }
    }

    private fun sessionEvents(since: Long, until: Long): List<UsageEvt> {
        val out = ArrayList<UsageEvt>()
        val stream = context.getSystemService(UsageStatsManager::class.java).queryEvents(since, until) ?: return out
        val e = UsageEvents.Event()
        while (stream.hasNextEvent()) {
            stream.getNextEvent(e)
            val kind = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> UsageKind.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED -> UsageKind.PAUSED
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> UsageKind.SCREEN_OFF
                UsageEvents.Event.DEVICE_SHUTDOWN -> UsageKind.SHUTDOWN
                else -> null
            } ?: continue
            out += UsageEvt(e.timeStamp, e.packageName.orEmpty(), kind)
        }
        return out
    }

    private companion object {
        const val SHORT_WINDOW_MS = 10L * 60 * 1000
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val SESSION_WINDOW_MS = 12L * 60 * 60 * 1000
    }
}
