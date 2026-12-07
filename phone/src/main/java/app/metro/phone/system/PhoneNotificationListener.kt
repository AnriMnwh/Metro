package app.metro.phone.system

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.metro.core.system.NotificationHub
import kotlinx.coroutines.flow.StateFlow

class PhoneNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() = hub.onConnected(this)

    override fun onListenerDisconnected() = hub.onDisconnected(this)

    override fun onDestroy() {
        hub.onDestroyed(this)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = hub.publish(this)

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = hub.publish(this)

    companion object {
        val hub = NotificationHub()
        val active: StateFlow<List<StatusBarNotification>> = hub.active
    }
}
