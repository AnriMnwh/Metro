package app.metro.core.model

import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap

/** `ComponentName.flattenToShortString()` of a launchable activity (or `rom:<system>/<path>` in `:app`). */
@JvmInline
value class AppKey(val value: String)

/** A game file owned by the console launcher instead of PackageManager. */
data class RomRef(val system: String, val sizeBytes: Long, val emulatorPackage: String)

data class AppEntry(
    val key: AppKey,
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val isGame: Boolean,
    val firstInstallTime: Long,
    val lastUpdateTime: Long,
    /** Set on ROM entries in `:app`: packageName is empty and [runPackage] is the emulator. */
    val rom: RomRef? = null,
    /** User profile serial (0 for primary personal user; >0 for Work Profile or Android 15+ Private Space). */
    val userSerial: Long = 0L,
    val isWorkProfile: Boolean = false,
    val isPrivateSpace: Boolean = false,
)

const val ROM_KEY_PREFIX = "rom:"

val AppKey.isRom: Boolean get() = value.startsWith(ROM_KEY_PREFIX)

/** Stats/activity id: package for apps, key value for ROMs. */
val AppEntry.statsId: String get() = if (rom != null) key.value else packageName

/** Package whose process runs this entry. */
val AppEntry.runPackage: String get() = rom?.emulatorPackage ?: packageName

/**
 * Decoded tile art at the tile's pixel size: [background] covers the tile when present, otherwise [backgroundColor]
 * fills it; [foreground] is drawn unscaled and centred. [banner] replaces both on wide tiles when present.
 * [monochrome] holds the pure-white Android 13+ monochrome vector glyph when available (used by `:phone` cutout/accent tiles).
 */
class TileArt(
    val background: ImageBitmap?,
    val backgroundColor: Color,
    val foreground: ImageBitmap,
    val banner: ImageBitmap? = null,
    val monochrome: ImageBitmap? = null,
)

data class SystemStatus(
    val timeText: String,
    val dateText: String,
    val batteryPercent: Int,
    val charging: Boolean,
    val notificationPackages: List<String>,
)

data class MetroNotificationAction(
    val index: Int,
    val title: String,
    val hasRemoteInput: Boolean = false,
)

data class AppShortcutItem(
    val packageName: String,
    val shortcutId: String,
    val label: String,
)

/** Ongoing Android 16/17 Live Activity / progress / timer notification rendered directly on an app's Start tile. */
data class LiveProgressNotification(
    val key: String,
    val packageName: String,
    val title: String,
    val statusText: String,
    /** `0f..1f` when bounded progress is present, or `null` for chronometer/status-only ongoing events. */
    val progress: Float?,
    val postTime: Long,
    val userSerial: Long = 0L,
)

data class MetroNotification(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val clearable: Boolean,
    val otpCode: String? = null,
    val actions: List<MetroNotificationAction> = emptyList(),
    val userSerial: Long = 0L,
)

data class StorageInfo(val totalBytes: Long, val freeBytes: Long)

enum class UiSound { FOCUS, SELECT, BACK, PANE, FLYOUT_OPEN, FLYOUT_CLOSE, LAUNCH }

interface SoundPlayer {
    fun play(sound: UiSound)
}

data class Capture(val uri: Uri, val video: Boolean, val takenMs: Long)

data class NowPlaying(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val artist: String,
    val art: ImageBitmap?,
    val playing: Boolean,
)

private val SPACES = Regex("\\s+")

/** True if [s] contains tab, newline, carriage return, NUL, or any ASCII control character. */
fun hasControlOrTab(s: String): Boolean =
    s.any { it == '\t' || it == '\n' || it == '\r' || it == '\u0000' || it.code < 0x20 }

/** Strips control characters, collapses whitespace, trims, and caps length at [maxLen]. */
fun sanitizePersistedField(s: String, maxLen: Int = 256): String {
    if (s.isEmpty()) return ""
    val cleaned = buildString(minOf(s.length, maxLen)) {
        for (ch in s) {
            when {
                ch == '\t' || ch == '\n' || ch == '\r' -> append(' ')
                ch == '\u0000' || ch.code < 0x20 -> Unit
                else -> append(ch)
            }
        }
    }
    return SPACES.replace(cleaned, " ").trim().take(maxLen)
}
