package app.metro.launcher.system

import android.content.Context
import android.os.Bundle
import app.metro.core.system.CoreNotificationMapper
import app.metro.core.system.pendingIntentStartOptions as corePendingIntentStartOptions
import app.metro.launcher.core.MetroNotification
import app.metro.launcher.core.NotificationCenter
import app.metro.launcher.core.gate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

class AndroidNotificationCenter(
    context: Context,
    enabled: Flow<Boolean>,
    scope: CoroutineScope,
    lockedPackages: Flow<Set<String>> = flowOf(emptySet()),
) : NotificationCenter {
    private val app = context.applicationContext
    private val labels = HashMap<String, String>()

    override val hasAccess: Boolean get() = CoreNotificationMapper.hasAccess(app)

    override fun openAccessSettings() =
        CoreNotificationMapper.openAccessSettings(app, MetroNotificationListener::class.java)

    override val items: StateFlow<List<MetroNotification>> = gate(enabled, emptyList()) {
        combine(MetroNotificationListener.active, lockedPackages) { list, locked ->
            CoreNotificationMapper.mapActive(app, list, labels)
                .filterNot { it.packageName in locked }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override fun open(key: String): Boolean =
        CoreNotificationMapper.openNotification(app, MetroNotificationListener.hub, key)

    override fun dismiss(key: String) = MetroNotificationListener.cancel(key)

    override fun dismissAll() = MetroNotificationListener.cancelAll()
}

internal fun pendingIntentStartOptions(): Bundle? = corePendingIntentStartOptions()
