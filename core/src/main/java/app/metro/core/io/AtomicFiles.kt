package app.metro.core.io

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Atomic file write and size-capped read helpers shared across `:app` and `:phone` stores. */
object AtomicFiles {
    fun writeAtomic(file: File, text: String) {
        writeAtomic(file) { tmp ->
            tmp.writeText(text)
            true
        }
    }

    fun writeAtomic(file: File, write: (File) -> Boolean): Boolean {
        val parent = file.parentFile
        parent?.mkdirs()
        val tmp = File(parent, "${file.name}.tmp")
        var moved = false
        return try {
            if (!write(tmp)) return false
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            moved = true
            true
        } finally {
            if (!moved) runCatching { tmp.delete() }
        }
    }

    fun readTextCapped(file: File, maxBytes: Int): String? {
        if (!file.isFile) return null
        val len = file.length()
        if (len > maxBytes) return null
        return try {
            val bytes = file.inputStream().use { input ->
                val cap = if (len > 0) minOf(len.toInt(), maxBytes) else 4096
                val buf = ByteArray(8192)
                val out = ByteArrayOutputStream(cap)
                var total = 0
                while (true) {
                    val n = input.read(buf, 0, minOf(buf.size, maxBytes + 1 - total))
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            String(bytes, Charsets.UTF_8)
        } catch (_: IOException) {
            null
        }
    }
}
