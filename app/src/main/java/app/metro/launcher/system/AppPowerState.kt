package app.metro.launcher.system

import app.metro.launcher.core.PowerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Visibility as reported by the activity's onStart/onStop, plus the in-game Guide overlay's attach state. The status
 * source and notification listener watch [visible]; device controls watch [uiActive]; all stop their receivers,
 * observers and tickers while theirs is false. [onRelease] frees the graph's caches (tile art, sound pool, kept
 * notifications).
 */
class AppPowerState(private val onRelease: () -> Unit) : PowerState {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private val _visible = MutableStateFlow(false)
    override val visible: StateFlow<Boolean> = _visible.asStateFlow()

    private val _overlayVisible = MutableStateFlow(false)
    override val overlayVisible: StateFlow<Boolean> = _overlayVisible.asStateFlow()

    // Unconfined: the combine resumes on the setter's thread with no dispatch, so no Main-thread hop is needed.
    override val uiActive: StateFlow<Boolean> =
        combine(_visible, _overlayVisible) { v, o -> v || o }.stateIn(scope, SharingStarted.Eagerly, false)

    override fun setVisible(v: Boolean) {
        _visible.value = v
    }

    override fun setOverlayVisible(v: Boolean) {
        _overlayVisible.value = v
    }

    override fun releaseMemory() = onRelease()
}
