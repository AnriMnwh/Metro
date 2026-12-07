package app.metro.launcher.data.apps

import android.content.Context
import app.metro.core.apps.CoreAppCatalog
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.AppRepository
import app.metro.launcher.core.LibraryStore
import app.metro.launcher.core.isRom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class LauncherAppRepository(
    context: Context,
    private val library: LibraryStore,
    scope: CoroutineScope,
    visible: StateFlow<Boolean> = MutableStateFlow(true),
    onPackageChanged: (String) -> Unit = {},
) : AppRepository {
    private val catalog = CoreAppCatalog(
        context = context,
        scope = scope,
        visible = visible,
        onPackageChanged = onPackageChanged,
        onAppsSnapshot = { list ->
            val installed = list.mapTo(HashSet(list.size)) { it.key }
            library.prune { it.isRom || it in installed }
        },
        onAppLaunched = { key -> library.recordLaunch(key) },
    )

    override val apps: StateFlow<List<AppEntry>> = catalog.apps

    override fun launch(key: AppKey): Boolean = catalog.launch(key, options = null)

    override fun openAppInfo(key: AppKey) = catalog.openAppInfo(key)

    override fun requestUninstall(key: AppKey) = catalog.requestUninstall(key)
}
