package app.metro.launcher.system.snap

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.AppRepository
import app.metro.launcher.core.LibraryStore
import app.metro.launcher.core.SnapController
import app.metro.launcher.core.SnapSupport
import app.metro.launcher.core.UsageSource
import app.metro.launcher.core.resolvePreviousAppEntry
import app.metro.launcher.core.runPackage
import app.metro.launcher.core.snapMainKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Snap through the translucent [SnapActivity] trampoline (docs/SNAP.md, mechanism A): a 1/2 + 1/2 split on the RP6.
 * Built only while Feature SNAP is on; holds no listeners.
 */
class AndroidSnapController(
    context: Context,
    private val apps: AppRepository,
    private val usage: UsageSource,
    private val library: LibraryStore,
) : SnapController {
    private val app = context.applicationContext

    override val support: SnapSupport
        get() = if (isSnapSupported(app)) SnapSupport.HALF else SnapSupport.NONE

    /**
     * Resizable, non-hidden launcher apps, pins first, without Metro and without [excludePackage], or without the app
     * Snap would pair with by default when it is null. ROMs are never candidates: the second app is started with a
     * plain launcher intent.
     */
    override suspend fun candidates(excludePackage: String?): List<AppEntry> {
        if (support == SnapSupport.NONE) return emptyList()
        val all = loadedApps()
        val pins = library.pins.first()
        val hidden = library.hidden.first()
        val main = excludePackage ?: defaultMainPackage(all)
        val pm = app.packageManager
        return withContext(Dispatchers.Default) {
            val usable = all.filter {
                it.rom == null && it.runPackage != app.packageName && it.runPackage != main &&
                    it.key !in hidden && isResizable(pm, it.key)
            }
            val byKey = usable.associateBy { it.key }
            val pinned = pins.distinct().mapNotNull(byKey::get)
            val pinnedKeys = pinned.mapTo(HashSet()) { it.key }
            pinned + usable.filter { it.key !in pinnedKeys }
        }
    }

    override suspend fun snap(side: AppKey, main: AppKey?): Boolean {
        if (support == SnapSupport.NONE) return false
        val all = loadedApps()
        // A ROM main maps to its emulator's launcher entry, so the ROM intent is never re-sent to a running emulator.
        val mainKey = (if (main != null) snapMainKey(main, all) else defaultMain(all)) ?: return false
        if (mainKey.value.substringBefore('/') == side.value.substringBefore('/')) return false
        return try {
            app.startActivity(
                Intent(app, SnapActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(SnapActivity.EXTRA_SIDE, side.value)
                    .putExtra(SnapActivity.EXTRA_MAIN, mainKey.value),
            )
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "SnapActivity start failed", e)
            false
        }
    }

    /** The app list, waiting briefly for the first load (the Guide service's process may not have read it yet). */
    private suspend fun loadedApps(): List<AppEntry> =
        apps.apps.value.ifEmpty { withTimeoutOrNull(LOAD_WAIT_MS) { apps.apps.first { it.isNotEmpty() } }.orEmpty() }

    private suspend fun defaultMainPackage(all: List<AppEntry>): String? =
        defaultMain(all)?.value?.substringBefore('/')

    /** The app in front before Metro (usage access), else the newest launch Metro recorded, as the split's main key. */
    private suspend fun defaultMain(all: List<AppEntry>): AppKey? {
        val recents = library.recents.first()
        val pkg = usage.lastForegroundApp(excludingPackage = app.packageName)
        val entry = resolvePreviousAppEntry(all, recents, pkg, runningRomKey = null)
        return entry?.key?.let { snapMainKey(it, all) }
    }

    private fun isResizable(pm: PackageManager, key: AppKey): Boolean {
        val cn = ComponentName.unflattenFromString(key.value) ?: return false
        val info = try {
            pm.getActivityInfo(cn, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        if (info.applicationInfo.targetSdkVersion < Build.VERSION_CODES.N) return false
        // resizeMode is hidden; an unreadable value counts as resizable.
        val mode = runCatching { RESIZE_MODE_FIELD?.getInt(info) }.getOrNull() ?: return true
        return mode != RESIZE_MODE_UNRESIZEABLE
    }
}

private const val TAG = "MetroSnap"
private const val LOAD_WAIT_MS = 3_000L
private const val RESIZE_MODE_UNRESIZEABLE = 0
private val RESIZE_MODE_FIELD by lazy {
    runCatching { ActivityInfo::class.java.getDeclaredField("resizeMode").apply { isAccessible = true } }.getOrNull()
}

internal fun isSnapSupported(context: Context): Boolean =
    context.getSystemService(ActivityManager::class.java)?.isLowRamDevice != true
