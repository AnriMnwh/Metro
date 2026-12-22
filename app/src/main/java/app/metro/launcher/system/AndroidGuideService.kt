package app.metro.launcher.system

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import app.metro.launcher.core.GuideService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

/**
 * Launcher-side state of the in-game Guide: whether Metro's accessibility service is enabled, the launcher's resumed
 * flag the service consults on a long press, and the root "Close game". Needs no app list, so a service-only process
 * start stays cheap.
 */
class AndroidGuideService(context: Context, private val pserver: PServer) : GuideService {
    private val app = context.applicationContext
    private val component = ComponentName(app, SERVICE_CLASS)

    /**
     * Bound and running, not merely listed in ENABLED_ACCESSIBILITY_SERVICES: turning the feature Off disables the
     * component while bound, which the system records as a crash and does not rebind after On, although the setting
     * still lists it. The bound list excludes crashed services, so the "Set up Quick settings over games" row reappears.
     */
    override val isEnabled: Boolean
        get() = app.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.let { s -> s.packageName == component.packageName && s.name == component.className } == true }

    override fun openSettings() {
        // ACTION_ACCESSIBILITY_DETAILS_SETTINGS is a @SystemApi constant, and Settings may guard it with a
        // signature permission, so an ordinary app can get a SecurityException: fall back to the Accessibility list.
        val details = Intent(ACTION_ACCESSIBILITY_DETAILS_SETTINGS)
            .putExtra(Intent.EXTRA_COMPONENT_NAME, component.flattenToString())
        if (!start(details)) start(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun start(intent: Intent): Boolean = try {
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    @Volatile private var resumed = false
    override val launcherResumed: Boolean get() = resumed

    override fun setLauncherResumed(resumed: Boolean) {
        this.resumed = resumed
    }

    private val requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val launcherRequests: SharedFlow<Unit> = requests.asSharedFlow()

    override fun requestLauncherGuide() {
        requests.tryEmit(Unit)
    }

    private val switcherRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val launcherSwitcherRequests: SharedFlow<Unit> = switcherRequests.asSharedFlow()

    override fun requestLauncherSwitcher() {
        switcherRequests.tryEmit(Unit)
    }

    override suspend fun canCloseApps(): Boolean = pserver.exec(PerfCommands.PROBE).isSuccess

    /**
     * Root force-stop, only for an installed, non-system app whose name passes [PerfCommands.forceStop] and that is
     * none of: Metro, a home app, the default keyboard, an enabled accessibility service.
     */
    override suspend fun closeApp(packageName: String): Boolean {
        val command = PerfCommands.forceStop(packageName) ?: return false
        if (packageName == app.packageName) return false
        val allowed = withContext(Dispatchers.IO) {
            val pm = app.packageManager
            val info = try {
                pm.getApplicationInfo(packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                return@withContext false
            }
            if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) return@withContext false
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            if (pm.queryIntentActivities(home, 0).any { it.activityInfo.packageName == packageName }) return@withContext false
            val resolver = app.contentResolver
            val ime = Settings.Secure.getString(resolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            if (ime != null && ComponentName.unflattenFromString(ime)?.packageName == packageName) return@withContext false
            val services = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            services.split(':').none { ComponentName.unflattenFromString(it)?.packageName == packageName }
        }
        return allowed && pserver.exec(command).isSuccess
    }

    private companion object {
        const val SERVICE_CLASS = "app.metro.launcher.guide.MetroGuideService"
        const val ACTION_ACCESSIBILITY_DETAILS_SETTINGS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    }
}
