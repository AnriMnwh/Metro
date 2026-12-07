package app.metro.launcher.data.media

import android.content.ComponentName
import android.content.Context
import app.metro.core.system.CoreSessionNowPlaying
import app.metro.launcher.core.NowPlaying
import app.metro.launcher.core.NowPlayingSource
import app.metro.launcher.system.MetroNotificationListener
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

class SessionNowPlaying(
    context: Context,
    lockedPackages: Flow<Set<String>> = flowOf(emptySet()),
) : NowPlayingSource {
    private val core = CoreSessionNowPlaying(
        context = context,
        listenerComponent = ComponentName(context.applicationContext, MetroNotificationListener::class.java),
        maxArtWidth = 758,
        maxArtHeight = 426,
    )

    override val state: Flow<NowPlaying?> = combine(core.state, lockedPackages) { np, locked ->
        if (np != null && np.packageName in locked) null else np
    }
    override fun playPause() = core.playPause()
    override fun next() = core.next()
    override fun previous() = core.previous()
    override fun open(): Boolean = core.open()
}
