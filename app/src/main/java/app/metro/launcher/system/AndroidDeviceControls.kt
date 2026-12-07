package app.metro.launcher.system

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.metro.core.system.CoreSystemActions
import app.metro.launcher.core.DeviceControls
import app.metro.launcher.core.StoreSlot
import app.metro.launcher.guide.MetroGuideService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

class AndroidDeviceControls(context: Context, visible: StateFlow<Boolean>, scope: CoroutineScope) : DeviceControls {
    private val app = context.applicationContext
    private val pm = app.packageManager
    private val actions = CoreSystemActions(context, visible, scope)

    override val canWriteSettings: Boolean get() = actions.canWriteSettings
    override fun requestWriteSettings() = actions.requestWriteSettings()
    override val brightness: StateFlow<Float> = actions.brightness
    override fun setBrightness(v: Float) = actions.setBrightness(v)
    override val volume: StateFlow<Float> = actions.volume
    override fun setVolume(v: Float) = actions.setVolume(v)
    override fun openWifiPanel() = actions.openWifiPanel()
    override fun openBluetooth() = actions.openBluetooth()
    override fun openAndroidSettings() = actions.openAndroidSettings()
    override fun openHomeSettings() = actions.openHomeSettings()

    override fun expandNotifications(): Boolean =
        MetroGuideService.performGlobal(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) ||
            actions.expandStatusBarNotifications()

    override fun expandQuickSettings(): Boolean =
        MetroGuideService.performGlobal(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) ||
            actions.expandStatusBarQuickSettings()

    override fun isDefaultHome(): Boolean = actions.isDefaultHome()
    override fun requestDefaultHome(activity: Activity) = actions.requestDefaultHome(activity)

    override fun openStore(slot: StoreSlot): Boolean = storeIntent(slot)?.let(actions::start) ?: false

    override fun storeSlots(): List<StoreSlot> = StoreSlot.entries.filter { slot ->
        storeIntent(slot)?.let { pm.resolveActivity(it, 0) } != null
    }

    private fun storeIntent(slot: StoreSlot): Intent? = when (slot) {
        StoreSlot.HOME -> pm.getLaunchIntentForPackage(PLAY_PACKAGE)
        StoreSlot.GAMES -> play("https://play.google.com/store/games")
        StoreSlot.APPS -> play("https://play.google.com/store/apps")
        StoreSlot.REDEEM -> play("https://play.google.com/redeem")
        StoreSlot.MOVIES_TV -> pm.getLaunchIntentForPackage(VIDEOS_PACKAGE)
        StoreSlot.MUSIC -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
        StoreSlot.SEARCH -> play("https://play.google.com/store/search")
    }

    private fun play(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(PLAY_PACKAGE)

    private companion object {
        const val PLAY_PACKAGE = "com.android.vending"
        const val VIDEOS_PACKAGE = "com.google.android.videos"
    }
}
