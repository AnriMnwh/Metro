package app.metro.launcher.data.media

import android.content.Context
import android.provider.MediaStore
import androidx.compose.ui.graphics.ImageBitmap
import app.metro.core.system.CoreMediaStore
import app.metro.core.system.CoreMediaStore.hasVisualMediaAccess as coreHasAccess
import app.metro.launcher.core.Capture
import app.metro.launcher.core.CaptureSource
import kotlinx.coroutines.flow.Flow

class MediaStoreCaptures(context: Context) : CaptureSource {
    private val app = context.applicationContext

    override val permissions: Array<String> = CoreMediaStore.visualMediaPermissions(includeVideo = true)

    override val hasAccess: Boolean
        get() = app.coreHasAccess(includeVideo = true)

    override fun recent(video: Boolean, limit: Int): Flow<List<Capture>> {
        val path = MediaStore.MediaColumns.RELATIVE_PATH
        val (selection, args) = if (video) {
            "$path LIKE ? OR $path LIKE ?" to arrayOf("%Screen recordings%", "%Movies%")
        } else {
            "$path LIKE ?" to arrayOf("%Screenshots%")
        }
        return CoreMediaStore.observeMedia(app, video = video, limit = limit, selection = selection, selectionArgs = args)
    }

    override suspend fun thumbnail(c: Capture, widthPx: Int, heightPx: Int): ImageBitmap? =
        CoreMediaStore.loadThumbnail(app, c.uri, widthPx, heightPx)

    override fun open(c: Capture): Boolean = CoreMediaStore.openMedia(app, c)
}

internal fun visualMediaPermissions(includeVideo: Boolean): Array<String> =
    CoreMediaStore.visualMediaPermissions(includeVideo)

internal fun Context.hasVisualMediaAccess(includeVideo: Boolean): Boolean =
    coreHasAccess(includeVideo)

internal fun hasVisualMediaAccess(
    apiLevel: Int,
    imagesGranted: Boolean,
    videoGranted: Boolean = true,
    userSelectedGranted: Boolean,
): Boolean = CoreMediaStore.hasVisualMediaAccess(apiLevel, imagesGranted, videoGranted, userSelectedGranted)
