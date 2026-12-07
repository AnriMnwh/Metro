package app.metro.core.io

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Directory of files capped at [maxBytes], evicting by last-access timestamp (persisted via mtime). */
class DiskLru(
    private val dir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val size: Long, var accessMs: Long)

    private var index: LinkedHashMap<String, Entry>? = null
    private var total = 0L

    val size: Long
        get() {
            index()
            return total
        }

    fun get(key: String): File? {
        val e = index()[key] ?: return null
        val f = File(dir, key)
        if (!f.isFile) {
            remove(key)
            return null
        }
        touch(f, e)
        return f
    }

    fun put(key: String, source: File): File {
        val idx = index()
        dir.mkdirs()
        val dest = File(dir, key)
        idx.remove(key)?.let { total -= it.size }
        Files.move(source.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        val e = Entry(dest.length(), 0)
        idx[key] = e
        total += e.size
        touch(dest, e)
        trim()
        return dest
    }

    fun remove(key: String) {
        index().remove(key)?.let { total -= it.size }
        File(dir, key).delete()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        index = LinkedHashMap()
        total = 0
    }

    private fun touch(f: File, e: Entry) {
        e.accessMs = clock()
        f.setLastModified(e.accessMs)
    }

    private fun trim() {
        val idx = index()
        if (total <= maxBytes) return
        val oldestFirst = idx.entries.sortedBy { it.value.accessMs }
        for ((key, e) in oldestFirst) {
            if (total <= maxBytes) break
            idx.remove(key)
            total -= e.size
            File(dir, key).delete()
        }
    }

    private fun index(): LinkedHashMap<String, Entry> {
        index?.let { return it }
        val idx = LinkedHashMap<String, Entry>()
        total = 0
        dir.listFiles()?.forEach { f ->
            if (f.isFile && !f.name.endsWith(TMP_SUFFIX)) {
                idx[f.name] = Entry(f.length(), f.lastModified())
                total += f.length()
            } else if (f.isFile) {
                f.delete()
            }
        }
        index = idx
        trim()
        return idx
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 50L * 1024 * 1024
        const val TMP_SUFFIX = ".part"
    }
}
