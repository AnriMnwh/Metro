package app.metro.launcher.ui.components

import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An installed package's launcher icon at [size]; a faint square while loading or when the package is unknown. */
@Composable
fun PackageIcon(packageName: String, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val cacheKey = "$packageName@$px"
    val icon by produceState(PackageIcons.get(cacheKey), cacheKey) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.Default) {
            runCatching {
                context.packageManager.getApplicationIcon(packageName).toBitmap(px, px).asImageBitmap()
            }.getOrNull()
        }?.also { PackageIcons.put(cacheKey, it) }
    }
    val bitmap = icon
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = null, modifier = modifier.size(size))
    } else {
        Box(modifier.size(size).background(Color(0x33FFFFFF)))
    }
}

/** Drops every cached package icon (memory release while a game runs). Composed icons keep theirs until disposed. */
fun clearPackageIcons() = PackageIcons.evictAll()

private object PackageIcons : LruCache<String, ImageBitmap>(32)
