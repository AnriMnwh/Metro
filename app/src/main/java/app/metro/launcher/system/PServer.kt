package app.metro.launcher.system

import android.annotation.SuppressLint
import android.os.IBinder
import android.os.Parcel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Client for the Moorechip firmware's `PServerBinder`, which runs shell commands as root for ordinary apps.
 * Protocol: transaction 0, `writeStringArray([cmd, "1"])`, reply is a byte array holding the command output.
 */
class PServer {
    private val mutex = Mutex()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var binder: IBinder? = null
    @Volatile private var probedAbsent = false

    /** True while a transact that outlived its timeout is still blocked; later calls fail fast until it returns. */
    @Volatile private var stuck = false

    /** Runs [command] as root. Failure when the binder is absent, the transact throws, or it takes over 3 s. */
    internal suspend fun exec(command: PerfCommands): Result<String?> = mutex.withLock {
        if (stuck) return Result.failure(IllegalStateException("PServer call still hung"))
        val call = io.async { transact(command.text) }
        val result = withTimeoutOrNull(TIMEOUT_MS) { call.await() }
        if (result == null) {
            // Binder transactions cannot be interrupted; let it finish in the background.
            stuck = true
            call.invokeOnCompletion { stuck = false }
            Result.failure(IllegalStateException("PServer timed out"))
        } else {
            result
        }
    }

    private fun transact(cmd: String): Result<String?> {
        val b = service() ?: return Result.failure(IllegalStateException("PServerBinder not available"))
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeStringArray(arrayOf(cmd, "1"))
            b.transact(0, data, reply, 0)
            Result.success(
                reply.createByteArray()?.toString(Charsets.UTF_8)?.trim()?.takeUnless { it == "null" },
            )
        } catch (t: Throwable) {
            binder = null
            Result.failure(t)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun service(): IBinder? {
        binder?.takeIf { it.isBinderAlive }?.let { return it }
        if (probedAbsent) return null
        val resolved = runCatching {
            Class.forName("android.os.ServiceManager")
                .getDeclaredMethod("getService", String::class.java)
                .invoke(null, SERVICE_NAME) as IBinder?
        }.getOrNull()
        if (resolved == null) probedAbsent = true else binder = resolved
        return resolved
    }

    private companion object {
        const val SERVICE_NAME = "PServerBinder"
        const val TIMEOUT_MS = 3_000L
    }
}
