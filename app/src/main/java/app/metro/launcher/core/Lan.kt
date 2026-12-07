package app.metro.launcher.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

typealias QrMatrix = app.metro.core.lan.QrMatrix

sealed interface LanState {
    data object Idle : LanState
    data class Serving(val url: String, val qr: QrMatrix, val expiresAtMs: Long) : LanState
    data class Saved(val keySaved: Boolean, val sourcesSaved: Boolean) : LanState
    data object NoWifi : LanState
    data object Failed : LanState
}

interface LanSetup {
    val state: StateFlow<LanState>
    /** Binds, serves until cancelled / 5 min / first successful submit; always closes the socket. */
    suspend fun serve()

    /** The permanent feature-off state: never serves. */
    object Off : LanSetup {
        override val state: StateFlow<LanState> = MutableStateFlow(LanState.Idle)
        override suspend fun serve() {}
    }
}
