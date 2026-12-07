package app.metro.launcher.system

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.metro.core.system.NotificationHub
import app.metro.launcher.MetroApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MetroNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watch: Job? = null

    override fun onListenerConnected() {
        hub.onConnected(this)
        val app = application as MetroApp
        watch?.cancel()
        watch = scope.launch {
            app.unifiedVisible.first { !it }
            hub.unbindTemporarily(this@MetroNotificationListener)
        }
    }

    override fun onListenerDisconnected() {
        watch?.cancel()
        hub.onDisconnected(this)
    }

    override fun onDestroy() {
        scope.cancel()
        hub.onDestroyed(this)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = hub.publish(this)

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = hub.publish(this)

    companion object {
        val hub = NotificationHub()
        val active: StateFlow<List<StatusBarNotification>> = hub.active
        fun cancel(key: String) = hub.cancel(key)
        fun cancelAll() = hub.cancelAll()
        fun releaseCached() = hub.releaseCached()
    }
}
