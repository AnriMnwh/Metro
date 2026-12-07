package app.metro.launcher.data.prefs

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import app.metro.core.io.ImageImporter
import app.metro.launcher.core.BackgroundStore
import app.metro.launcher.core.SettingsStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class BackgroundFileStore(
    private val context: Context,
    private val settings: SettingsStore,
) : BackgroundStore {
    override val file: File = File(context.filesDir, "background.jpg")

    override suspend fun listFolder(): List<Uri> = withContext(Dispatchers.IO) {
        try {
            val out = ArrayList<Uri>()
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("Pictures/Metro/Backgrounds%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (c.moveToNext()) {
                    out.add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(idCol)))
                }
            }
            out
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    override suspend fun import(uri: Uri): Boolean {
        if (!ImageImporter.importJpeg(context, uri, file, maxWidth = 2560, maxHeight = 2560)) return false
        settings.update { it.copy(hasBackground = true, oled = false, backgroundVersion = it.backgroundVersion + 1) }
        return true
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) { file.delete() }
        settings.update { it.copy(hasBackground = false, backgroundVersion = it.backgroundVersion + 1) }
    }
}
