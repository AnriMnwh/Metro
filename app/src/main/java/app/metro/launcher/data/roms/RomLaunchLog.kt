package app.metro.launcher.data.roms

import app.metro.launcher.core.AppKey
import app.metro.launcher.core.RomLogRecord
import app.metro.launcher.core.RunningRom
import app.metro.launcher.core.runningLaunch
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Serialized, in-memory-cached owner of `filesDir/roms/launch.tsv`.
 * [snapshot] reads from memory so [AndroidRomLibrary.launch] never performs synchronous disk I/O on the main thread.
 */
internal class RomLaunchLog(private val logFile: File) {
    private val mutex = Mutex()

    @Volatile
    private var cached: List<RomLogRecord>? = null

    suspend fun preload() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                cached = RomLaunchLogFile.read(logFile)
            }
        }
    }

    fun snapshot(): List<RomLogRecord> = cached.orEmpty()

    fun clearCache() {
        cached = null
    }

    suspend fun append(record: RomLogRecord, nowMs: Long, isEnabled: () -> Boolean) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!isEnabled()) return@withLock
                runCatching {
                    RomLaunchLogFile.append(logFile, record, nowMs)
                    cached = RomLaunchLogFile.read(logFile)
                }
            }
        }
    }

    suspend fun running(packageName: String, bootMs: Long): RunningRom? = withContext(Dispatchers.IO) {
        val list = mutex.withLock {
            cached ?: RomLaunchLogFile.read(logFile).also { cached = it }
        }
        val launch = runningLaunch(packageName, list, bootMs) ?: return@withContext null
        RunningRom(AppKey(launch.romId), launch.title)
    }

    suspend fun launchesSince(ms: Long): List<RomLogRecord> = withContext(Dispatchers.IO) {
        val list = mutex.withLock {
            cached ?: RomLaunchLogFile.read(logFile).also { cached = it }
        }
        list.filter { it.atMs >= ms }
    }

    suspend fun wipe() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                cached = null
                runCatching { logFile.delete() }
            }
        }
    }
}
