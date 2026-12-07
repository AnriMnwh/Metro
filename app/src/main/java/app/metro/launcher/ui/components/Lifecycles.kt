package app.metro.launcher.ui.components

import androidx.lifecycle.Lifecycle
import app.metro.core.ui.whileAtLeast as coreWhileAtLeast
import kotlinx.coroutines.CoroutineScope

suspend fun Lifecycle.whileAtLeast(state: Lifecycle.State, block: suspend CoroutineScope.() -> Unit) =
    coreWhileAtLeast(state, block)
