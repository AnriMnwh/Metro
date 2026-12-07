package app.metro.launcher.data.prefs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import app.metro.launcher.core.ProfileStore
import app.metro.launcher.core.SettingsStore
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The local profile picture: centre-cropped to a 256x256 JPEG in filesDir. */
class ProfileFileStore(
    private val context: Context,
    private val settings: SettingsStore,
) : ProfileStore {
    override val pictureFile: File = File(context.filesDir, "profile.jpg")

    override suspend fun importPicture(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val tmp = File(pictureFile.parentFile, pictureFile.name + ".tmp")
        try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // Scale so the short side is SIDE, then crop the centred square (crop is in target coordinates).
                val w = info.size.width
                val h = info.size.height
                val s = SIDE / minOf(w, h).toFloat()
                val tw = max(SIDE, (w * s).roundToInt())
                val th = max(SIDE, (h * s).roundToInt())
                decoder.setTargetSize(tw, th)
                val left = (tw - SIDE) / 2
                val top = (th - SIDE) / 2
                decoder.crop = Rect(left, top, left + SIDE, top + SIDE)
            }
            try {
                tmp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            } finally {
                bitmap.recycle()
            }
            Files.move(tmp.toPath(), pictureFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            settings.update { it.copy(profilePictureVersion = it.profilePictureVersion + 1) }
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }

    override suspend fun clearPicture() {
        withContext(Dispatchers.IO) { pictureFile.delete() }
        settings.update { it.copy(profilePictureVersion = it.profilePictureVersion + 1) }
    }

    private companion object {
        const val SIDE = 256
    }
}
