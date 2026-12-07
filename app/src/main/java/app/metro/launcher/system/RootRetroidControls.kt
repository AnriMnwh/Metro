package app.metro.launcher.system

import android.content.ContentResolver
import android.provider.Settings
import app.metro.launcher.core.RetroidControl
import app.metro.launcher.core.RetroidControls
import app.metro.launcher.core.RetroidSetting
import app.metro.launcher.core.RetroidValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Retroid handheld settings (docs/RETROID-CONTROLS.md). Every control is a plain `Settings.System` key that
 * `com.rp.settings` or `system_server` observes, so a root `settings put` of the stock tile's literals applies it.
 * Reads try the ContentResolver first (no process spawn) and fall back to a root `settings get` when the key is
 * restricted (Android 12+ throws [SecurityException] for hidden keys such as `peak_refresh_rate`).
 */
class RootRetroidControls(private val pserver: PServer, private val resolver: ContentResolver) : RetroidControls {
    private val _settings = MutableStateFlow<List<RetroidSetting>>(emptyList())
    override val settings: StateFlow<List<RetroidSetting>> = _settings.asStateFlow()

    override suspend fun refresh() {
        var rootTried = false
        var rootOk = false
        val values = RetroidControl.entries.map { c ->
            c to read(c) { ok ->
                rootTried = true
                rootOk = rootOk || ok
            }
        }
        if (!rootTried) rootOk = pserver.exec(PerfCommands.PROBE).isSuccess
        // Writes need root: without PServer nothing is offered.
        _settings.value = if (rootOk) values.map { (c, v) -> RetroidSetting(c, options(c), v) } else emptyList()
    }

    override suspend fun set(value: RetroidValue): Boolean {
        val wrote = PerfCommands.retroidWrite(value).all { pserver.exec(it).isSuccess }
        val now = read(value.control)
        _settings.update { list -> list.map { if (it.control == value.control) it.copy(current = now) else it } }
        return wrote && now == value
    }

    /** null when unreadable both ways. [onRoot] reports whether a PServer fallback answered. */
    private suspend fun read(c: RetroidControl, onRoot: (Boolean) -> Unit = {}): RetroidValue? {
        val local = withContext(Dispatchers.IO) {
            try {
                Result.success(Settings.System.getString(resolver, PerfCommands.retroidKey(c)))
            } catch (e: SecurityException) {
                Result.failure(e)
            }
        }
        if (local.isSuccess) return PerfCommands.parseRetroid(c, local.getOrNull())
        val root = pserver.exec(PerfCommands.retroidRead(c))
        onRoot(root.isSuccess)
        return root.fold({ PerfCommands.parseRetroid(c, it) }, { null })
    }

    private fun options(c: RetroidControl): List<RetroidValue> = RetroidValue.entries.filter { it.control == c }
}
