package app.metro.launcher.core

import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

enum class ArtShape(val w: Int, val h: Int, val dimensions: String) {
    SQUARE(210, 210, "512x512,1024x1024"),
    WIDE(372, 210, "460x215,920x430"),
    HERO(858, 426, "920x430,460x215"),
}

data class ArtChoice(val id: Long, val thumbUrl: String, val url: String)

sealed interface ArtResult {
    data class Ok(val choices: List<ArtChoice>) : ArtResult
    data object NoKey : ArtResult
    data object BadKey : ArtResult
    data object Offline : ArtResult
    data object NotFound : ArtResult
}

/** Outcome of [GameArt.ensure]. [SAVED] and [NEVER] are terminal: the caller stops asking. */
enum class EnsureResult {
    /** The art is on disk. */
    SAVED,
    /** Will not be fetched automatically: no or refused key, reset to the icon, no match yet, or the client stopped. */
    NEVER,
    /** Not now (offline, metered network); ask again later. */
    LATER,
}

interface GameArt {
    val hasKey: StateFlow<Boolean>
    /** A tile reloads its art when its key is emitted. */
    val changed: SharedFlow<AppKey>
    /** Disk only, never network. */
    fun cached(key: AppKey, shape: ArtShape): File?
    /** Games only; automatic fetch. Skipped on a metered network; no match is negative-cached (7 d), offline (5 min). */
    suspend fun ensure(entry: AppEntry, shape: ArtShape): EnsureResult
    suspend fun choices(entry: AppEntry, shape: ArtShape): ArtResult
    suspend fun choose(key: AppKey, shape: ArtShape, choice: ArtChoice): Boolean
    /** Back to icon art; blocks auto-fetch for this app. */
    suspend fun reset(key: AppKey)
    /** noBackupFilesDir/sgdb.key; null deletes. */
    suspend fun setKey(key: String?)
    /** Art files and index; the key is kept. */
    suspend fun wipe()
    /** Deletes [key]'s art files without blocking a later automatic fetch (the app stopped counting as a game). */
    suspend fun forget(key: AppKey)

    /** The permanent feature-off state: no key, no art, nothing happens. */
    object Off : GameArt {
        override val hasKey: StateFlow<Boolean> = MutableStateFlow(false)
        override val changed: SharedFlow<AppKey> = MutableSharedFlow()
        override fun cached(key: AppKey, shape: ArtShape): File? = null
        override suspend fun ensure(entry: AppEntry, shape: ArtShape) = EnsureResult.NEVER
        override suspend fun choices(entry: AppEntry, shape: ArtShape): ArtResult = ArtResult.NoKey
        override suspend fun choose(key: AppKey, shape: ArtShape, choice: ArtChoice): Boolean = false
        override suspend fun reset(key: AppKey) {}
        override suspend fun setKey(key: String?) {}
        override suspend fun wipe() {}
        override suspend fun forget(key: AppKey) {}
    }
}

private val SGDB_KEY = Regex("^[A-Za-z0-9]{16,64}$")

fun sgdbKeyValid(s: String): Boolean = SGDB_KEY.matches(s)

private fun normaliseTitle(s: String): String =
    s.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), "").replace(Regex("\\s+"), " ").trim()

/** The first result whose name equals [label] after normalisation; never a fuzzy match. */
fun bestMatch(label: String, results: List<Pair<Long, String>>): Long? {
    val want = normaliseTitle(label)
    if (want.isEmpty()) return null
    return results.firstOrNull { normaliseTitle(it.second) == want }?.first
}
