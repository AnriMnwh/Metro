package app.metro.launcher.data.backdrop

import android.content.Context
import android.graphics.Bitmap
import app.metro.launcher.core.BackdropStore
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Paints each backdrop once per accent into `cacheDir/backdrops/<id>_<accent>_v<N>.webp` and keeps no pixels in
 * memory. Generating a design for a new accent deletes that design's files for other accents.
 */
class BackdropFileStore(context: Context) : BackdropStore {
    private val dir = File(context.cacheDir, "backdrops")
    private val designs = BackdropPainter.Design.entries
    private val lock = Mutex()

    override val count: Int get() = designs.size

    override fun name(index: Int): String = designs[index].title

    override suspend fun file(index: Int, accentArgb: Int): File {
        val design = designs[index]
        val file = File(dir, "${design.id}_%08x_v${BackdropPainter.VERSION}.webp".format(accentArgb))
        if (file.isFile) return file
        return lock.withLock {
            if (file.isFile) return@withLock file
            withContext(Dispatchers.Default) {
                val px = BackdropPainter.paint(design, accentArgb)
                val bmp = Bitmap.createBitmap(px, BackdropPainter.WIDTH, BackdropPainter.HEIGHT, Bitmap.Config.ARGB_8888)
                withContext(Dispatchers.IO) {
                    dir.mkdirs()
                    val tmp = File(dir, file.name + ".tmp")
                    try {
                        tmp.outputStream().use { check(bmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, it)) }
                    } finally {
                        bmp.recycle()
                    }
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    dir.listFiles { f -> f.name.startsWith("${design.id}_") && f.name != file.name }?.forEach { it.delete() }
                }
            }
            file
        }
    }

    private companion object {
        const val QUALITY = 92
    }
}
