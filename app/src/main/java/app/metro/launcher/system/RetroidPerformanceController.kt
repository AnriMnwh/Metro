package app.metro.launcher.system

import app.metro.launcher.core.FanMode
import app.metro.launcher.core.PerfMode
import app.metro.launcher.core.PerfSupport
import app.metro.launcher.core.PerformanceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Performance profile and fan mode through `Settings.System` keys written as root via [PServer]. Works on the RP6
 * and other Moorechip handhelds with `PServerBinder`; [support] starts at [PerfSupport.NONE] and becomes DIRECT once
 * [refresh] reads a valid `performance_mode`, staying NONE on devices without `PServerBinder`.
 */
class RetroidPerformanceController(
    private val exec: suspend (PerfCommands) -> Result<String?>,
    private val openPanel: () -> Boolean,
    private val scope: CoroutineScope,
) : PerformanceController {
    constructor(
        pserver: PServer,
        device: AndroidDeviceControls,
        scope: CoroutineScope,
    ) : this(pserver::exec, device::expandQuickSettings, scope)

    private val _support = MutableStateFlow(PerfSupport.NONE)
    override val support: StateFlow<PerfSupport> = _support.asStateFlow()

    private val _mode = MutableStateFlow<PerfMode?>(null)
    override val mode: StateFlow<PerfMode?> = _mode.asStateFlow()

    private val _fanMode = MutableStateFlow<FanMode?>(null)
    override val fanMode: StateFlow<FanMode?> = _fanMode.asStateFlow()

    init {
        scope.launch { refresh() }
    }

    override suspend fun refresh() {
        val m = readMode()
        _mode.value = m
        _fanMode.value = if (m != null) readFan() else null
        _support.value = if (m != null) PerfSupport.DIRECT else PerfSupport.NONE
    }

    override suspend fun set(mode: PerfMode): Boolean {
        val wrote = exec(PerfCommands.write(mode)).isSuccess
        val now = readMode()
        _mode.value = now
        if (now != null) {
            _support.value = PerfSupport.DIRECT
            // The firmware re-picks the fan mode for each profile (e.g. Standard → Quiet), asynchronously and with
            // unknown latency. Poll briefly and stop at the first change instead of sampling once.
            val before = readFan()
            _fanMode.value = before
            scope.launch {
                repeat(FAN_SETTLE_POLLS) {
                    delay(FAN_POLL_MS)
                    val f = readFan() ?: return@launch
                    if (f != before) {
                        _fanMode.value = f
                        return@launch
                    }
                }
            }
        }
        return wrote && now == mode
    }

    override suspend fun setFan(mode: FanMode): Boolean {
        val wrote = exec(PerfCommands.write(mode)).isSuccess
        val now = readFan()
        _fanMode.value = now
        return wrote && now == mode
    }

    override fun openVendorUi(): Boolean = openPanel()

    private suspend fun readMode(): PerfMode? =
        PerfCommands.parseMode(exec(PerfCommands.READ_MODE).getOrNull())

    private suspend fun readFan(): FanMode? =
        PerfCommands.parseFan(exec(PerfCommands.READ_FAN).getOrNull())

    private companion object {
        const val FAN_POLL_MS = 500L
        const val FAN_SETTLE_POLLS = 5
    }
}
