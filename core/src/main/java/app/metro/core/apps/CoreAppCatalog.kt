package app.metro.core.apps

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import app.metro.core.io.AtomicFiles
import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.core.model.AppShortcutItem
import app.metro.core.model.hasControlOrTab
import app.metro.core.model.sanitizePersistedField
import java.io.File
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object AppLabelCache {
    const val FILE_NAME = "app_labels.tsv"
    private const val MAX_BYTES = 512 * 1024
    private const val LOCALE_PREFIX = "#locale="

    data class Entry(val lastUpdateTime: Long, val label: String)

    private fun currentLocale(): String = Locale.getDefault().toLanguageTag()

    fun read(file: File): Map<String, Entry> {
        val text = AtomicFiles.readTextCapped(file, MAX_BYTES) ?: return emptyMap()
        val lines = text.lineSequence().iterator()
        if (!lines.hasNext()) return emptyMap()
        val header = lines.next()
        if (!header.startsWith(LOCALE_PREFIX) || header.removePrefix(LOCALE_PREFIX) != currentLocale()) {
            return emptyMap()
        }
        val out = HashMap<String, Entry>()
        while (lines.hasNext()) {
            val f = lines.next().split('\t')
            if (f.size != 3) continue
            val key = f[0]
            val updateMs = f[1].toLongOrNull() ?: continue
            val label = sanitizePersistedField(f[2], 128)
            if (key.isEmpty() || label.isEmpty() || hasControlOrTab(key)) continue
            out[key] = Entry(updateMs, label)
        }
        return out
    }

    fun write(file: File, map: Map<String, Entry>) {
        val text = buildString {
            append(LOCALE_PREFIX).append(currentLocale()).append('\n')
            for ((key, entry) in map.entries.sortedBy { it.key }) {
                if (key.isEmpty() || hasControlOrTab(key)) continue
                val safeLabel = sanitizePersistedField(entry.label, 128)
                if (safeLabel.isEmpty()) continue
                append(key).append('\t').append(entry.lastUpdateTime).append('\t').append(safeLabel).append('\n')
            }
        }
        AtomicFiles.writeAtomic(file, text)
    }
}

private val collator: Collator = Collator.getInstance().apply { strength = Collator.SECONDARY }

val AppEntryComparator: Comparator<AppEntry> =
    Comparator<AppEntry> { a, b -> collator.compare(a.label, b.label) }.thenBy { it.key.value }

fun applyPackageChange(current: List<AppEntry>, pkg: String, fresh: List<AppEntry>): List<AppEntry> {
    val result = ArrayList<AppEntry>(current.size + fresh.size)
    for (e in current) if (e.packageName != pkg) result.add(e)
    for (e in fresh) if (e.packageName == pkg) result.add(e)
    result.sortWith(AppEntryComparator)
    return result
}

data class ManagedProfileState(
    val workProfilePresent: Boolean = false,
    val workQuietMode: Boolean = false,
    val privateSpacePresent: Boolean = false,
    val privateSpaceLocked: Boolean = false,
)

/**
 * Parses `AppKey` formatted as `pkg/cls` (primary profile) or `pkg/cls#u<serial>` (Work / Private Space profile).
 */
fun parseAppKeyComponentAndSerial(key: AppKey): Pair<ComponentName, Long>? {
    val raw = key.value
    val hashIdx = raw.indexOf("#u")
    val compPart = if (hashIdx >= 0) raw.substring(0, hashIdx) else raw
    val serial = if (hashIdx >= 0) raw.substring(hashIdx + 2).toLongOrNull() ?: 0L else 0L
    val cn = ComponentName.unflattenFromString(compPart) ?: return null
    return cn to serial
}

/**
 * Shared `LauncherApps` catalog supporting multi-profile discovery (`Personal`, `Work Profile`, and Android 15+
 * `Private Space` when [includeAllProfiles] is true) while staying 100% compatible with single-profile `:app`.
 */
class CoreAppCatalog(
    private val context: Context,
    private val scope: CoroutineScope,
    private val visible: StateFlow<Boolean> = MutableStateFlow(true),
    private val includeAllProfiles: Boolean = false,
    private val onPackageChanged: (String) -> Unit = {},
    private val onAppsSnapshot: suspend (List<AppEntry>) -> Unit = {},
    private val onAppLaunched: suspend (AppKey) -> Unit = {},
) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val primaryUser: UserHandle = Process.myUserHandle()
    private val primarySerial: Long = userManager?.getSerialNumberForUser(primaryUser) ?: 0L
    private val labelCacheFile = File(context.cacheDir, AppLabelCache.FILE_NAME)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val _profileState = MutableStateFlow(ManagedProfileState())
    val profileState: StateFlow<ManagedProfileState> = _profileState.asStateFlow()

    private val _settled = MutableStateFlow(false)
    val settled: StateFlow<Boolean> = _settled.asStateFlow()

    private var callbackRegistered = false
    private var loadedOnce = false
    private val queryMutex = Mutex()

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) = refreshAll(listOf(packageName))
        override fun onPackageChanged(packageName: String, user: UserHandle) = refreshAll(listOf(packageName))
        override fun onPackageRemoved(packageName: String, user: UserHandle) = refreshAll(listOf(packageName))
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            refreshAll(packageNames.toList())
        }
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            refreshAll(packageNames.toList())
        }
    }

    init {
        scope.launch {
            val (initialApps, initialProfiles) = queryMutex.withLock {
                withContext(Dispatchers.Default) { queryAll() }
            }
            _apps.value = initialApps
            _profileState.value = initialProfiles
            loadedOnce = true
            _settled.value = true
            launch {
                var lastVisible = visible.value
                var firstCollect = true
                try {
                    visible.collect { isVisible ->
                        val becameVisible = isVisible && !firstCollect && !lastVisible
                        firstCollect = false
                        lastVisible = isVisible
                        if (isVisible) {
                            if (!callbackRegistered) {
                                launcherApps.registerCallback(callback, mainHandler)
                                callbackRegistered = true
                            }
                            if (becameVisible && loadedOnce) {
                                val prev = _apps.value
                                val (fresh, profs) = queryMutex.withLock {
                                    withContext(Dispatchers.Default) { queryAll() }
                                }
                                _profileState.value = profs
                                if (fresh != prev) {
                                    _apps.value = fresh
                                    val changedPkgs = (prev.mapTo(HashSet()) { it.packageName } union fresh.mapTo(HashSet()) { it.packageName })
                                    for (pkg in changedPkgs) {
                                        val prevEntry = prev.firstOrNull { it.packageName == pkg }
                                        val nextEntry = fresh.firstOrNull { it.packageName == pkg }
                                        if (prevEntry != nextEntry) onPackageChanged(pkg)
                                    }
                                }
                            }
                        } else if (callbackRegistered) {
                            runCatching { launcherApps.unregisterCallback(callback) }
                            callbackRegistered = false
                        }
                    }
                } finally {
                    if (callbackRegistered) {
                        runCatching { launcherApps.unregisterCallback(callback) }
                        callbackRegistered = false
                    }
                }
            }
            _apps.collect { list -> onAppsSnapshot(list) }
        }
    }

    fun refreshNow() {
        scope.launch {
            val (fresh, profs) = queryMutex.withLock {
                withContext(Dispatchers.Default) { queryAll() }
            }
            _profileState.value = profs
            if (fresh != _apps.value) _apps.value = fresh
        }
    }

    private fun refreshAll(changedPkgs: List<String>) {
        scope.launch {
            val (fresh, profs) = queryMutex.withLock {
                withContext(Dispatchers.Default) { queryAll() }
            }
            _profileState.value = profs
            _apps.value = fresh
            for (pkg in changedPkgs) onPackageChanged(pkg)
        }
    }

    private fun activeProfiles(): List<UserHandle> {
        if (!includeAllProfiles) return listOf(primaryUser)
        val list = runCatching { launcherApps.profiles }.getOrNull()
        return if (list.isNullOrEmpty()) listOf(primaryUser) else list
    }

    private fun classifyProfile(handle: UserHandle): Pair<Boolean, Boolean> {
        if (handle == primaryUser) return false to false
        if (Build.VERSION.SDK_INT >= 35) {
            val userType = runCatching { launcherApps.getLauncherUserInfo(handle)?.userType }.getOrNull()
            if (userType == UserManager.USER_TYPE_PROFILE_PRIVATE) return false to true
            if (userType == "android.os.usertype.profile.CLONE") return false to false
            if (userType == UserManager.USER_TYPE_PROFILE_MANAGED) return true to false
        }
        return true to false
    }

    private fun resolveUserForSerial(serial: Long): UserHandle {
        if (serial == 0L || serial == primarySerial) return primaryUser
        return userManager?.getUserForSerialNumber(serial) ?: primaryUser
    }

    private fun updateTimesByPackage(): Map<String, Long> =
        runCatching {
            context.packageManager.getInstalledPackages(0).associate { it.packageName to it.lastUpdateTime }
        }.getOrDefault(emptyMap())

    private fun queryAll(): Pair<List<AppEntry>, ManagedProfileState> {
        val updateTimes = updateTimesByPackage()
        val cached = AppLabelCache.read(labelCacheFile)
        val nextCache = HashMap<String, AppLabelCache.Entry>(cached.size)
        var dirty = false

        var hasWork = false
        var workQuiet = false
        var hasPrivate = false
        var privateQuiet = false

        val allEntries = ArrayList<AppEntry>(128)
        for (profile in activeProfiles()) {
            val serial = userManager?.getSerialNumberForUser(profile) ?: 0L
            val effectiveSerial = if (profile == primaryUser) 0L else serial
            val (isWork, isPriv) = classifyProfile(profile)
            val isQuiet = if (profile != primaryUser) {
                runCatching { userManager?.isQuietModeEnabled(profile) == true }.getOrDefault(false)
            } else {
                false
            }
            if (isWork) {
                hasWork = true
                workQuiet = isQuiet
            }
            if (isPriv) {
                hasPrivate = true
                privateQuiet = isQuiet
                // When Private Space is locked, hide its apps from All Apps just like Pixel Launcher
                if (isQuiet) continue
            }

            val activities = runCatching { launcherApps.getActivityList(null, profile) }.getOrDefault(emptyList())
            for (info in activities) {
                val entry = toEntry(info, effectiveSerial, isWork, isPriv, updateTimes, cached) ?: continue
                nextCache[entry.key.value] = AppLabelCache.Entry(entry.lastUpdateTime, entry.label)
                if (cached[entry.key.value] != nextCache[entry.key.value]) dirty = true
                allEntries += entry
            }
        }
        allEntries.sortWith(AppEntryComparator)
        if (dirty || nextCache.size != cached.size) {
            runCatching { AppLabelCache.write(labelCacheFile, nextCache) }
        }
        return allEntries to ManagedProfileState(
            workProfilePresent = hasWork,
            workQuietMode = workQuiet,
            privateSpacePresent = hasPrivate,
            privateSpaceLocked = privateQuiet,
        )
    }

    private fun toEntry(
        info: LauncherActivityInfo,
        effectiveSerial: Long,
        isWork: Boolean,
        isPrivate: Boolean,
        updateTimes: Map<String, Long>,
        cached: Map<String, AppLabelCache.Entry>,
    ): AppEntry? {
        val pkg = info.componentName.packageName
        if (pkg == context.packageName && effectiveSerial == 0L) return null
        val appInfo = info.applicationInfo
        val update = updateTimes[pkg] ?: info.firstInstallTime
        val baseComp = info.componentName.flattenToShortString()
        val keyStr = if (effectiveSerial == 0L) baseComp else "$baseComp#u$effectiveSerial"
        val label = cached[keyStr]?.takeIf { it.lastUpdateTime == update }?.label ?: info.label.toString()
        return AppEntry(
            key = AppKey(keyStr),
            packageName = pkg,
            label = label,
            isSystem = appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            isGame = appInfo.category == ApplicationInfo.CATEGORY_GAME,
            firstInstallTime = info.firstInstallTime,
            lastUpdateTime = update,
            userSerial = effectiveSerial,
            isWorkProfile = isWork,
            isPrivateSpace = isPrivate,
        )
    }

    /** Toggles Work Profile pause (`quietMode`) or Android 15+ Private Space lock/unlock. */
    fun setSecondaryProfileQuiet(targetPrivateSpace: Boolean, enableQuiet: Boolean): Boolean {
        val um = userManager ?: return false
        val target = activeProfiles().firstOrNull { h ->
            val (isW, isP) = classifyProfile(h)
            if (targetPrivateSpace) isP else isW
        } ?: return false
        return runCatching {
            val ok = um.requestQuietModeEnabled(enableQuiet, target)
            refreshNow()
            ok
        }.getOrDefault(false)
    }

    fun launch(key: AppKey, options: Bundle? = null): Boolean {
        val (cn, serial) = parseAppKeyComponentAndSerial(key) ?: return false
        val targetUser = resolveUserForSerial(serial)
        return try {
            launcherApps.startMainActivity(cn, targetUser, null, options ?: ActivityOptions.makeBasic().toBundle())
            scope.launch { onAppLaunched(key) }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun launchAdjacent(key: AppKey): Boolean {
        val (cn, serial) = parseAppKeyComponentAndSerial(key) ?: return false
        if (serial != 0L) return launch(key)
        return try {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            context.startActivity(intent)
            scope.launch { onAppLaunched(key) }
            true
        } catch (_: Exception) {
            launch(key)
        }
    }

    fun queryShortcuts(packageName: String, limit: Int = 4): List<AppShortcutItem> {
        if (!launcherApps.hasShortcutHostPermission()) return emptyList()
        return runCatching {
            val q = LauncherApps.ShortcutQuery()
                .setPackage(packageName)
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST,
                )
            launcherApps.getShortcuts(q, primaryUser).orEmpty()
                .filter { it.isEnabled }
                .sortedBy { it.rank }
                .take(limit)
                .mapNotNull { info ->
                    val lbl = (info.shortLabel ?: info.longLabel)?.toString()?.trim().orEmpty()
                    if (lbl.isEmpty()) null else AppShortcutItem(info.`package`, info.id, lbl)
                }
        }.getOrDefault(emptyList())
    }

    fun launchShortcut(shortcut: AppShortcutItem): Boolean =
        launchShortcutById(shortcut.packageName, shortcut.shortcutId)

    fun launchShortcutById(packageName: String, shortcutId: String): Boolean = runCatching {
        launcherApps.startShortcut(packageName, shortcutId, null, null, primaryUser)
        true
    }.getOrDefault(false)

    fun openAppInfo(key: AppKey) {
        val (cn, serial) = parseAppKeyComponentAndSerial(key) ?: return
        runCatching { launcherApps.startAppDetailsActivity(cn, resolveUserForSerial(serial), null, null) }
    }

    fun requestUninstall(key: AppKey) {
        val (cn, _) = parseAppKeyComponentAndSerial(key) ?: return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.fromParts("package", cn.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
