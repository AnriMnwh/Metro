package app.metro.launcher.system

import android.content.Context
import app.metro.core.system.CoreClockBattery
import app.metro.launcher.core.NotificationCenter
import app.metro.launcher.core.StatusSource
import app.metro.launcher.core.SystemStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class AndroidStatusSource(
    context: Context,
    notifications: NotificationCenter,
    visible: StateFlow<Boolean>,
    scope: CoroutineScope,
) : StatusSource {
    private val core = CoreClockBattery(context, visible, scope)

    override val status: StateFlow<SystemStatus> = combine(
        core.snapshot,
        notifications.items.map { list -> list.map { it.packageName }.distinct() }.distinctUntilChanged(),
    ) { snap, pkgs ->
        SystemStatus(snap.timeText, snap.dateText, snap.batteryPercent, snap.charging, pkgs)
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        core.snapshot.value.let { SystemStatus(it.timeText, it.dateText, it.batteryPercent, it.charging, emptyList()) },
    )
}
