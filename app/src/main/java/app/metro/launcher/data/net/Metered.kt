package app.metro.launcher.data.net

import android.content.Context
import app.metro.core.io.onMeteredNetwork as coreOnMeteredNetwork

internal fun Context.onMeteredNetwork(): Boolean = coreOnMeteredNetwork()
