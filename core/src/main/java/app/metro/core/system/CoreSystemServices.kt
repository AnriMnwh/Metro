package app.metro.core.system

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserManager
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.MediaStore
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.format.DateFormat
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.scale
import app.metro.core.model.Capture
import app.metro.core.model.LiveProgressNotification
import app.metro.core.model.MetroNotification
import app.metro.core.model.MetroNotificationAction
import app.metro.core.model.NowPlaying
import java.lang.reflect.Method
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reusable process-local state hub for `NotificationListenerService` subclasses in `:app` and `:phone`.
 */
class NotificationHub {
    private val _active = MutableStateFlow<List<StatusBarNotification>>(emptyList())
    val active: StateFlow<List<StatusBarNotification>> = _active.asStateFlow()

    @Volatile private var connected: NotificationListenerService? = null
    @Volatile private var selfUnbound = false

    fun onConnected(service: NotificationListenerService) {
        connected = service
        publish(service)
    }

    fun onDisconnected(service: NotificationListenerService) {
        if (connected === service) connected = null
        if (!selfUnbound) _active.value = emptyList()
    }

    fun onDestroyed(service: NotificationListenerService) {
        if (connected === service) {
            connected = null
            _active.value = emptyList()
        }
    }

    fun publish(service: NotificationListenerService? = connected) {
        val s = service ?: return
        selfUnbound = false
        _active.value = runCatching { s.activeNotifications?.toList() }.getOrNull().orEmpty()
    }

    fun unbindTemporarily(service: NotificationListenerService) {
        selfUnbound = true
        if (connected === service) connected = null
        runCatching { service.requestUnbind() }
    }

    fun cancel(key: String) {
        connected?.let { runCatching { it.cancelNotification(key) } }
    }

    fun cancelAll() {
        connected?.let { runCatching { it.cancelAllNotifications() } }
    }

    fun releaseCached() {
        if (connected == null) _active.value = emptyList()
    }
}

object CoreNotificationMapper {
    private val OTP_KEYWORDS = Regex(
        """\b(code|otp|passcode|pin|verification|verify|security|auth|authentication|authenticator|2fa|mfa|one[- ]time|login)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val OTP_DIGITS = Regex("""(?<!\d)(\d{3}[- ]\d{3}|\d{4,8})(?!\d)""")

    /** Extracts a 4–8 digit 2FA/OTP verification code, preferring the digit token after the verification keyword. */
    fun extractOtpCode(title: String, text: String): String? {
        val combined = "$title $text"
        val kwMatch = OTP_KEYWORDS.find(combined) ?: return null
        val raw = OTP_DIGITS.find(combined, startIndex = kwMatch.range.last + 1)?.groupValues?.getOrNull(1)
            ?: OTP_DIGITS.find(combined)?.groupValues?.getOrNull(1)
            ?: return null
        return raw.filter { it.isDigit() }
    }

    fun hasAccess(context: Context): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    fun openAccessSettings(context: Context, listenerClass: Class<out NotificationListenerService>) {
        val app = context.applicationContext
        val component = ComponentName(app, listenerClass).flattenToString()
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
        startActivitySafe(app, detail) || startActivitySafe(app, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    fun mapActive(
        context: Context,
        raw: List<StatusBarNotification>,
        labelCache: MutableMap<String, String>,
    ): List<MetroNotification> {
        val selfPkg = context.packageName
        val pm = context.packageManager
        val um = context.getSystemService(UserManager::class.java)
        val primarySerial = runCatching { um?.getSerialNumberForUser(Process.myUserHandle()) ?: 0L }.getOrDefault(0L)
        return raw
            .filter { sbn ->
                !sbn.isOngoing &&
                    sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                    sbn.packageName != selfPkg
            }
            .sortedByDescending { it.postTime }
            .map { sbn ->
                val rawSerial = runCatching { um?.getSerialNumberForUser(sbn.user) ?: 0L }.getOrDefault(0L)
                val normalizedSerial = if (rawSerial == primarySerial) 0L else rawSerial
                val extras = sbn.notification.extras
                val appLabel = labelCache.getOrPut(sbn.packageName) {
                    try {
                        pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
                    } catch (_: PackageManager.NameNotFoundException) {
                        sbn.packageName
                    }
                }
                val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = (extras?.getCharSequence(Notification.EXTRA_TEXT)
                    ?: extras?.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
                val actions = sbn.notification.actions.orEmpty().mapIndexedNotNull { idx, act ->
                    val actTitle = act?.title?.toString()?.trim().orEmpty()
                    val hasReply = act?.remoteInputs?.any { ri ->
                        !ri.resultKey.isNullOrBlank() && ri.allowFreeFormInput
                    } == true
                    if (actTitle.isEmpty() || act?.actionIntent == null) {
                        null
                    } else {
                        MetroNotificationAction(idx, actTitle, hasRemoteInput = hasReply)
                    }
                }.take(3)
                MetroNotification(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    appLabel = appLabel,
                    title = title,
                    text = text,
                    postTime = sbn.postTime,
                    clearable = sbn.isClearable,
                    otpCode = extractOtpCode(title, text),
                    actions = actions,
                    userSerial = normalizedSerial,
                )
            }
    }

    fun openNotification(context: Context, hub: NotificationHub, key: String): Boolean {
        val sbn = hub.active.value.firstOrNull { it.key == key } ?: return false
        val intent = sbn.notification.contentIntent ?: return false
        try {
            intent.send(context.applicationContext, 0, null, null, null, null, pendingIntentStartOptions())
        } catch (_: Exception) {
            return false
        }
        if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) hub.cancel(key)
        return true
    }

    fun triggerAction(context: Context, hub: NotificationHub, key: String, actionIndex: Int): Boolean {
        val sbn = hub.active.value.firstOrNull { it.key == key } ?: return false
        val action = sbn.notification.actions?.getOrNull(actionIndex) ?: return false
        val pi = action.actionIntent ?: return false
        return try {
            pi.send(context.applicationContext, 0, null, null, null, null, pendingIntentStartOptions())
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Sends an inline RemoteInput direct reply for messaging notifications directly from a Metro Tile Shutter or Hub. */
    fun sendDirectReply(
        context: Context,
        hub: NotificationHub,
        key: String,
        actionIndex: Int,
        replyText: String,
    ): Boolean {
        val clean = replyText.trim()
        if (clean.isEmpty()) return false
        val sbn = hub.active.value.firstOrNull { it.key == key } ?: return false
        val action = sbn.notification.actions?.getOrNull(actionIndex) ?: return false
        val pi = action.actionIntent ?: return false
        if (pi.isImmutable) return false
        val remoteInputs = action.remoteInputs
        if (remoteInputs.isNullOrEmpty()) return false
        val primary = remoteInputs.firstOrNull { it.allowFreeFormInput && !it.resultKey.isNullOrBlank() }
            ?: remoteInputs.firstOrNull { !it.resultKey.isNullOrBlank() }
            ?: return false
        return try {
            val fillIn = Intent()
            val results = Bundle().apply {
                putCharSequence(primary.resultKey, clean)
            }
            RemoteInput.addResultsToIntent(arrayOf(primary), fillIn, results)
            pi.send(context.applicationContext, 0, fillIn, null, null, null, pendingIntentStartOptions())
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Maps ongoing progress / chronometer / Android 16–17 Live Update notifications per package (excluding media
     * transport notifications, which belong to `CoreSessionNowPlaying`).
     */
    fun mapOngoingProgress(context: Context, raw: List<StatusBarNotification>): Map<String, LiveProgressNotification> {
        val selfPkg = context.packageName
        val um = context.getSystemService(UserManager::class.java)
        val primarySerial = runCatching { um?.getSerialNumberForUser(Process.myUserHandle()) ?: 0L }.getOrDefault(0L)
        val out = HashMap<String, LiveProgressNotification>()
        for (sbn in raw) {
            if (sbn.packageName == selfPkg) continue
            val notif = sbn.notification
            if (notif.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            val extras = notif.extras ?: continue
            if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) continue

            val maxProg = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val curProg = extras.getInt(Notification.EXTRA_PROGRESS, 0)
            val indet = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
            val showChrono = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
            val hasBoundedProgress = maxProg > 0 && !indet

            if (!hasBoundedProgress && !showChrono) continue
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val sub = (extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
            if (title.isEmpty() && sub.isEmpty()) continue

            val rawSerial = runCatching { um?.getSerialNumberForUser(sbn.user) ?: 0L }.getOrDefault(0L)
            val normalizedSerial = if (rawSerial == primarySerial) 0L else rawSerial
            val mapKey = "${sbn.packageName}#$normalizedSerial"
            val frac = if (hasBoundedProgress) (curProg.toFloat() / maxProg.toFloat()).coerceIn(0f, 1f) else null
            val existing = out[mapKey]
            if (existing == null || sbn.postTime >= existing.postTime) {
                out[mapKey] = LiveProgressNotification(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    title = title,
                    statusText = sub,
                    progress = frac,
                    postTime = sbn.postTime,
                    userSerial = normalizedSerial,
                )
            }
        }
        return out
    }

    private fun startActivitySafe(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) {
        false
    }
}

/** From Android 14 a sender must opt in for its foreground status to let a PendingIntent start an activity. */
fun pendingIntentStartOptions(): Bundle? = when {
    Build.VERSION.SDK_INT >= 36 -> ActivityOptions.makeBasic()
        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
        .toBundle()
    Build.VERSION.SDK_INT >= 34 -> @Suppress("DEPRECATION") ActivityOptions.makeBasic()
        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        .toBundle()
    else -> null
}

/**
 * Shared `MediaSessionManager` + `MediaStyle` notification tracker used by `:app` and `:phone`'s Music Live Tile.
 * Automatically re-attaches via [refreshTrigger] when Notification Access is granted after startup, watches ALL active
 * controllers (prioritizing currently PLAYING sessions over stale paused tabs), supports URI/icon album art, and
 * falls back to active `MediaStyle` notifications (`EXTRA_MEDIA_SESSION`) when needed!
 */
class CoreSessionNowPlaying(
    context: Context,
    private val listenerComponent: ComponentName,
    private val maxArtWidth: Int = 758,
    private val maxArtHeight: Int = 426,
    private val refreshTrigger: Flow<Int> = flowOf(0),
    private val activeNotifications: StateFlow<List<StatusBarNotification>>? = null,
    private val visible: StateFlow<Boolean>? = null,
) {
    private val app = context.applicationContext
    private val sessions: MediaSessionManager? = app.getSystemService(MediaSessionManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private data class RawSession(
        val packageName: String,
        val metadata: MediaMetadata?,
        val playing: Boolean,
        val fallbackTitle: String = "",
        val fallbackArtist: String = "",
        val fallbackArt: Bitmap? = null,
    )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val gateFlow: Flow<Int> = if (visible == null) {
        refreshTrigger
    } else {
        kotlinx.coroutines.flow.combine(visible, refreshTrigger) { vis, tick -> if (vis) tick else -1 }
            .distinctUntilChanged()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val sessionRaws: Flow<RawSession?> = gateFlow.flatMapLatest { gate ->
        if (gate < 0) return@flatMapLatest flowOf<RawSession?>(null)
        callbackFlow<RawSession?> {
            val watched = LinkedHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()

            fun emitBest(controllers: List<MediaController>?) {
                val chosen = pickBestController(controllers.orEmpty())
                trySend(chosen?.let(::toRaw))
            }

            fun syncControllers(controllers: List<MediaController>?) {
                val list = controllers.orEmpty().take(8)
                val nextTokens = list.mapTo(HashSet()) { it.sessionToken }
                val toRemove = watched.keys.filter { it !in nextTokens }
                for (tok in toRemove) {
                    watched.remove(tok)?.let { (ctrl, cb) -> runCatching { ctrl.unregisterCallback(cb) } }
                }
                for (ctrl in list) {
                    if (ctrl.sessionToken !in watched) {
                        val cb = object : MediaController.Callback() {
                            override fun onPlaybackStateChanged(state: PlaybackState?) {
                                emitBest(watched.values.map { it.first })
                            }

                            override fun onMetadataChanged(metadata: MediaMetadata?) {
                                emitBest(watched.values.map { it.first })
                            }

                            override fun onSessionDestroyed() {
                                watched.remove(ctrl.sessionToken)?.let { (c, cCb) -> runCatching { c.unregisterCallback(cCb) } }
                                emitBest(watched.values.map { it.first })
                            }
                        }
                        runCatching { ctrl.registerCallback(cb, main) }
                        watched[ctrl.sessionToken] = ctrl to cb
                    }
                }
                emitBest(list)
            }

            val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { syncControllers(it) }
            var registered = false
            try {
                val sm = sessions
                if (sm == null) {
                    trySend(null)
                } else {
                    sm.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, main)
                    registered = true
                    syncControllers(sm.getActiveSessions(listenerComponent))
                }
            } catch (_: SecurityException) {
                trySend(null)
            }
            awaitClose {
                if (registered) runCatching { sessions?.removeOnActiveSessionsChangedListener(sessionsListener) }
                for ((ctrl, cb) in watched.values) runCatching { ctrl.unregisterCallback(cb) }
                watched.clear()
            }
        }
    }.flowOn(Dispatchers.Main)

    private val combinedRaws: Flow<RawSession?> = if (activeNotifications == null) {
        sessionRaws
    } else {
        kotlinx.coroutines.flow.combine(sessionRaws, activeNotifications) { sess, sbns ->
            if (sess != null && hasAnyTitle(sess)) {
                sess
            } else {
                extractFromMediaNotification(sbns) ?: sess
            }
        }
    }

    val state: Flow<NowPlaying?> = flow {
        val labels = HashMap<String, String>()
        var artCacheKey: String? = null
        var artOut: ImageBitmap? = null
        emitAll(
            combinedRaws.map { r ->
                if (r == null) {
                    artCacheKey = null
                    artOut = null
                    return@map null
                }
                val m = r.metadata
                val title = (m?.getText(MediaMetadata.METADATA_KEY_TITLE)
                    ?: m?.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))
                    ?.toString()?.trim().orEmpty().ifEmpty { r.fallbackTitle }
                if (title.isEmpty()) {
                    artCacheKey = null
                    artOut = null
                    return@map null
                }
                val artist = (m?.getText(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: m?.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                    ?: m?.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                    ?: m?.getText(MediaMetadata.METADATA_KEY_ALBUM))
                    ?.toString()?.trim().orEmpty().ifEmpty { r.fallbackArtist }

                val bmpSrc = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                    ?: r.fallbackArt
                val artUriStr = if (bmpSrc == null) {
                    (m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                        ?: m?.getString(MediaMetadata.METADATA_KEY_ART_URI)
                        ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI))
                        ?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }

                val stableArtKey = when {
                    bmpSrc != null -> "${r.packageName}|$title|$artist|bmp:${bmpSrc.width}x${bmpSrc.height}:${bmpSrc.byteCount}"
                    artUriStr != null -> "${r.packageName}|$title|$artist|uri:$artUriStr"
                    else -> null
                }
                val art = if (stableArtKey != null && stableArtKey == artCacheKey) {
                    artOut
                } else {
                    artCacheKey = stableArtKey
                    val decoded = when {
                        bmpSrc != null -> downscaleArt(bmpSrc)
                        artUriStr != null -> kotlinx.coroutines.withContext(Dispatchers.IO) { loadArtFromContentUri(artUriStr) }
                        else -> null
                    }
                    decoded.also { artOut = it }
                }
                val label = labels.getOrPut(r.packageName) { appLabel(r.packageName) }
                NowPlaying(r.packageName, label, title, artist, art, r.playing)
            },
        )
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    private fun hasAnyTitle(r: RawSession): Boolean {
        val m = r.metadata
        val t = (m?.getText(MediaMetadata.METADATA_KEY_TITLE)
            ?: m?.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))?.toString()?.trim().orEmpty()
        return t.isNotEmpty() || r.fallbackTitle.isNotEmpty()
    }

    private fun isActiveState(state: Int?): Boolean =
        state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

    private fun isInactiveDeadState(state: Int?): Boolean =
        state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_NONE || state == PlaybackState.STATE_ERROR

    private fun pickBestController(controllers: List<MediaController>): MediaController? {
        if (controllers.isEmpty()) return null
        fun hasTitle(c: MediaController): Boolean {
            val m = c.metadata ?: return false
            return !m.getText(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() ||
                !m.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).isNullOrBlank()
        }
        val alive = controllers.filterNot { isInactiveDeadState(it.playbackState?.state) }
        val pool = alive.ifEmpty { return null }
        return pool.firstOrNull { isActiveState(it.playbackState?.state) && hasTitle(it) }
            ?: pool.firstOrNull { isActiveState(it.playbackState?.state) }
            ?: pool.firstOrNull { hasTitle(it) }
            ?: pool.firstOrNull()
    }

    private fun extractFromMediaNotification(sbns: List<StatusBarNotification>): RawSession? {
        val mediaSbn = sbns.firstOrNull { sbn ->
            val n = sbn.notification
            val extras = n.extras ?: return@firstOrNull false
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION) || n.category == Notification.CATEGORY_TRANSPORT
        } ?: return null

        val extras = mediaSbn.notification.extras ?: return null
        @Suppress("DEPRECATION")
        val token = if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        }
        val ctrl = token?.let { runCatching { MediaController(app, it) }.getOrNull() }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val artist = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT))?.toString()?.trim().orEmpty()
        val largeIconBmp = runCatching {
            val d = mediaSbn.notification.getLargeIcon()?.loadDrawable(app) ?: return@runCatching null
            if (d is BitmapDrawable && d.bitmap != null) {
                d.bitmap
            } else {
                val w = d.intrinsicWidth.coerceIn(64, 512)
                val h = d.intrinsicHeight.coerceIn(64, 512)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                    val c = Canvas(b)
                    d.setBounds(0, 0, w, h)
                    d.draw(c)
                }
            }
        }.getOrNull()

        return RawSession(
            packageName = mediaSbn.packageName,
            metadata = ctrl?.metadata,
            playing = ctrl?.playbackState?.state?.let(::isActiveState) ?: mediaSbn.isOngoing,
            fallbackTitle = title,
            fallbackArtist = artist,
            fallbackArt = largeIconBmp,
        )
    }

    private fun toRaw(c: MediaController) = RawSession(
        packageName = c.packageName,
        metadata = c.metadata,
        playing = isActiveState(c.playbackState?.state),
    )

    private fun loadArtFromContentUri(uriStr: String): ImageBitmap? {
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return null
        if (uri.scheme != "content" && uri.scheme != "android.resource") return null
        return runCatching {
            val probe = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, probe) }
            if (probe.outWidth <= 0 || probe.outHeight <= 0) return@runCatching null
            val targetMax = maxOf(maxArtWidth, maxArtHeight)
            var sample = 1
            while (maxOf(probe.outWidth, probe.outHeight) / (sample * 2) >= targetMax) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return@runCatching null
            val scaled = downscaleArt(decoded)
            decoded.recycle()
            scaled
        }.getOrNull()
    }

    private fun downscaleArt(src: Bitmap): ImageBitmap? {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
        return runCatching {
            val k = min(1f, min(maxArtWidth.toFloat() / src.width, maxArtHeight.toFloat() / src.height))
            val scaled = if (k < 1f) {
                src.scale((src.width * k).roundToInt().coerceAtLeast(1), (src.height * k).roundToInt().coerceAtLeast(1))
            } else {
                src.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            }
            scaled.asImageBitmap()
        }.getOrNull()
    }

    private fun appLabel(pkg: String): String = try {
        val pm = app.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun topController(): MediaController? {
        val fromSessions = try {
            sessions?.getActiveSessions(listenerComponent)?.let(::pickBestController)
        } catch (_: SecurityException) {
            null
        }
        if (fromSessions != null) return fromSessions
        // Fallback to MediaSession.Token attached to active MediaStyle notification
        val sbns = activeNotifications?.value.orEmpty()
        val sbn = sbns.firstOrNull { it.notification.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true } ?: return null
        @Suppress("DEPRECATION")
        val token = if (Build.VERSION.SDK_INT >= 33) {
            sbn.notification.extras?.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            sbn.notification.extras?.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        } ?: return null
        return runCatching { MediaController(app, token) }.getOrNull()
    }

    fun playPause() {
        val c = topController() ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() {
        topController()?.transportControls?.skipToNext()
    }

    fun previous() {
        topController()?.transportControls?.skipToPrevious()
    }

    fun open(): Boolean {
        val c = topController() ?: return false
        c.sessionActivity?.let { pi ->
            try {
                pi.send(app, 0, null, null, null, null, pendingIntentStartOptions())
                return true
            } catch (_: Exception) {
                // Fall back to package launch intent.
            }
        }
        val launch = app.packageManager.getLaunchIntentForPackage(c.packageName) ?: return false
        return try {
            app.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Shared `MediaStore` photo/video source: supports filtered folders (Screenshots/Movies in `:app`) and general
 * photo slideshows (Photos Live Tile in `:phone`).
 */
object CoreMediaStore {
    fun visualMediaPermissions(includeVideo: Boolean): Array<String> = buildList {
        add(Manifest.permission.READ_MEDIA_IMAGES)
        if (includeVideo) add(Manifest.permission.READ_MEDIA_VIDEO)
        if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }.toTypedArray()

    fun hasVisualMediaAccess(
        apiLevel: Int,
        imagesGranted: Boolean,
        videoGranted: Boolean = true,
        userSelectedGranted: Boolean,
    ): Boolean = (imagesGranted && videoGranted) || (apiLevel >= 34 && userSelectedGranted)

    fun Context.hasVisualMediaAccess(includeVideo: Boolean): Boolean = hasVisualMediaAccess(
        apiLevel = Build.VERSION.SDK_INT,
        imagesGranted = checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED,
        videoGranted = !includeVideo || checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED,
        userSelectedGranted = Build.VERSION.SDK_INT >= 34 &&
            checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED,
    )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeMedia(
        context: Context,
        video: Boolean = false,
        limit: Int = 16,
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        refreshTrigger: Flow<Int> = flowOf(0),
    ): Flow<List<Capture>> = refreshTrigger.flatMapLatest {
        flow {
            val app = context.applicationContext
            if (!app.hasVisualMediaAccess(includeVideo = video) || limit <= 0) {
                emit(emptyList())
            } else {
                emitAll(
                    callbackFlow {
                        val resolver = app.contentResolver
                        val uri = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        val changed = Channel<Unit>(Channel.CONFLATED).apply { trySend(Unit) }
                        val observer = object : ContentObserver(null) {
                            override fun onChange(selfChange: Boolean) {
                                changed.trySend(Unit)
                            }
                        }
                        resolver.registerContentObserver(uri, true, observer)
                        launch { for (u in changed) send(queryMedia(resolver, uri, video, limit, selection, selectionArgs)) }
                        awaitClose {
                            resolver.unregisterContentObserver(observer)
                            changed.close()
                        }
                    },
                )
            }
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun queryMedia(
        resolver: ContentResolver,
        uri: Uri,
        video: Boolean,
        limit: Int,
        selection: String?,
        selectionArgs: Array<String>?,
    ): List<Capture> {
        val queryArgs = Bundle().apply {
            if (selection != null) putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            if (selectionArgs != null) putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns.DATE_ADDED))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        return try {
            resolver.query(uri, projection, queryArgs, null)?.use { c ->
                val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val taken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
                val added = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val out = ArrayList<Capture>(c.count.coerceAtMost(limit))
                while (c.moveToNext() && out.size < limit) {
                    val ms = if (c.isNull(taken)) c.getLong(added) * 1000 else c.getLong(taken)
                    out += Capture(ContentUris.withAppendedId(uri, c.getLong(id)), video, ms)
                }
                out
            }.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    suspend fun loadThumbnail(context: Context, uri: Uri, widthPx: Int, heightPx: Int): ImageBitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(
                    uri,
                    Size(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1)),
                    null,
                ).asImageBitmap()
            }.getOrNull()
        }

    fun openMedia(context: Context, capture: Capture): Boolean = try {
        val type = if (capture.video) "video/*" else "image/*"
        context.applicationContext.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(capture.uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    } catch (_: Exception) {
        false
    }
}

data class ClockBatterySnapshot(
    val timeText: String,
    val dateText: String,
    val dayOfWeek: String,
    val dayOfMonth: String,
    val monthText: String,
    val batteryPercent: Int,
    val charging: Boolean,
)

/**
 * Shared `visible`-gated clock and battery monitor. Unregisters receivers and stops its minute ticker when hidden.
 */
class CoreClockBattery(
    context: Context,
    visible: StateFlow<Boolean>,
    scope: CoroutineScope,
) {
    private val app = context.applicationContext

    private val _snapshot = MutableStateFlow(readInitial())
    val snapshot: StateFlow<ClockBatterySnapshot> = _snapshot.asStateFlow()

    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshClock()
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshBattery(intent)
    }

    init {
        scope.launch {
            visible.collectLatest { if (it) runLive() }
        }
    }

    private suspend fun runLive() {
        var clockReg = false
        var batteryReg = false
        try {
            ContextCompat.registerReceiver(
                app,
                clockReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_TIME_TICK)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                    addAction(Intent.ACTION_LOCALE_CHANGED)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            clockReg = true
            ContextCompat.registerReceiver(app, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
                ?.let(::refreshBattery)
            batteryReg = true
            refreshClock()
            while (true) {
                delay(MINUTE_MS - System.currentTimeMillis() % MINUTE_MS)
                refreshClock()
            }
        } finally {
            if (clockReg) runCatching { app.unregisterReceiver(clockReceiver) }
            if (batteryReg) runCatching { app.unregisterReceiver(batteryReceiver) }
        }
    }

    private fun readInitial(): ClockBatterySnapshot {
        val sticky = ContextCompat.registerReceiver(app, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        val (pct, chg) = sticky?.let(::parseBattery) ?: (0 to false)
        return buildClock(pct, chg)
    }

    private fun refreshClock() {
        val cur = _snapshot.value
        _snapshot.value = buildClock(cur.batteryPercent, cur.charging)
    }

    private fun refreshBattery(intent: Intent) {
        val (pct, chg) = parseBattery(intent)
        _snapshot.value = _snapshot.value.copy(batteryPercent = pct, charging = chg)
    }

    private fun buildClock(batteryPercent: Int, charging: Boolean): ClockBatterySnapshot {
        val now = Date()
        val locale = Locale.getDefault()
        val datePattern = DateFormat.getBestDateTimePattern(locale, "EEEEMMMMd")
        return ClockBatterySnapshot(
            timeText = DateFormat.getTimeFormat(app).format(now),
            dateText = DateFormat.format(datePattern, now).toString(),
            dayOfWeek = DateFormat.format("EEEE", now).toString(),
            dayOfMonth = DateFormat.format("d", now).toString(),
            monthText = DateFormat.format("MMMM", now).toString(),
            batteryPercent = batteryPercent,
            charging = charging,
        )
    }

    private fun parseBattery(intent: Intent): Pair<Int, Boolean> {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else 0
        val chg = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to chg
    }

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}

/**
 * Shared system controls for `:app` and `:phone`: Home role check/prompt, notification/quick-settings shade pull-down,
 * brightness & volume observers, Wi-Fi/Bluetooth/Settings panels, and rear-camera flashlight toggle.
 */
class CoreSystemActions(
    context: Context,
    visible: StateFlow<Boolean>,
    scope: CoroutineScope,
) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val audio = app.getSystemService(AudioManager::class.java)
    private val cameraManager = app.getSystemService(CameraManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    val canWriteSettings: Boolean get() = Settings.System.canWrite(app)

    fun requestWriteSettings() {
        start(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${app.packageName}")))
    }

    private val _brightness = MutableStateFlow(readBrightness())
    val brightness: StateFlow<Float> = _brightness.asStateFlow()

    private val _volume = MutableStateFlow(readVolume())
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _torchOn = MutableStateFlow(false)
    val torchOn: StateFlow<Boolean> = _torchOn.asStateFlow()

    /** Connected external audio route (e.g. Bluetooth earbuds/headphones or USB DAC), null when on built-in speaker. */
    private val _audioRoute = MutableStateFlow<String?>(readExternalAudioRoute())
    val audioRoute: StateFlow<String?> = _audioRoute.asStateFlow()

    private val _ringerMode = MutableStateFlow(audio.ringerMode)
    val ringerMode: StateFlow<Int> = _ringerMode.asStateFlow()

    private val rearFlashCameraId: String? by lazy {
        runCatching {
            cameraManager?.cameraIdList?.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val lens = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && (lens == null || lens == CameraCharacteristics.LENS_FACING_BACK)
            }
        }.getOrNull()
    }

    val hasTorch: Boolean get() = rearFlashCameraId != null

    private val brightnessObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            _brightness.value = readBrightness()
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            _volume.value = readVolume()
            _ringerMode.value = audio.ringerMode
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            _audioRoute.value = readExternalAudioRoute()
        }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            _audioRoute.value = readExternalAudioRoute()
        }
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == rearFlashCameraId) _torchOn.value = enabled
        }
    }

    init {
        scope.launch {
            visible.collectLatest { if (it) observe() }
        }
    }

    private suspend fun observe() {
        var brightReg = false
        var volReg = false
        var audioReg = false
        var torchReg = false
        try {
            resolver.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, brightnessObserver)
            brightReg = true
            ContextCompat.registerReceiver(
                app,
                volumeReceiver,
                IntentFilter().apply {
                    addAction(VOLUME_CHANGED_ACTION)
                    addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            volReg = true
            audio.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
            audioReg = true
            if (rearFlashCameraId != null) {
                torchReg = runCatching { cameraManager?.registerTorchCallback(torchCallback, mainHandler); true }.getOrDefault(false)
            }
            _brightness.value = readBrightness()
            _volume.value = readVolume()
            _ringerMode.value = audio.ringerMode
            _audioRoute.value = readExternalAudioRoute()
            awaitCancellation()
        } finally {
            if (brightReg) runCatching { resolver.unregisterContentObserver(brightnessObserver) }
            if (volReg) runCatching { app.unregisterReceiver(volumeReceiver) }
            if (audioReg) runCatching { audio.unregisterAudioDeviceCallback(audioDeviceCallback) }
            if (torchReg) runCatching { cameraManager?.unregisterTorchCallback(torchCallback) }
        }
    }

    private fun readBrightness(): Float =
        (Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, BRIGHTNESS_MAX) / BRIGHTNESS_MAX.toFloat()).coerceIn(0f, 1f)

    fun setBrightness(v: Float) {
        if (!canWriteSettings) return
        val raw = (v.coerceIn(0f, 1f) * BRIGHTNESS_MAX).roundToInt()
        runCatching {
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, raw)
        }.onSuccess { _brightness.value = raw / BRIGHTNESS_MAX.toFloat() }
    }

    private fun readVolume(): Float {
        val min = audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= min) return 0f
        return (audio.getStreamVolume(AudioManager.STREAM_MUSIC) - min) / (max - min).toFloat()
    }

    fun setVolume(v: Float) {
        val min = audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val index = min + (v.coerceIn(0f, 1f) * (max - min)).roundToInt()
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0) }
        _volume.value = readVolume()
    }

    fun toggleTorch(): Boolean {
        val id = rearFlashCameraId ?: return false
        val next = !_torchOn.value
        return runCatching {
            cameraManager?.setTorchMode(id, next)
            _torchOn.value = next
            true
        }.getOrDefault(false)
    }

    fun cycleRingerMode(): Boolean {
        val next = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        return runCatching {
            audio.ringerMode = next
            _ringerMode.value = audio.ringerMode
            true
        }.getOrElse {
            start(Intent(Settings.ACTION_SOUND_SETTINGS))
        }
    }

    fun launchAssistant(): Boolean =
        start(Intent(Intent.ACTION_VOICE_COMMAND)) || start(Intent(Intent.ACTION_ASSIST))

    private fun readExternalAudioRoute(): String? = runCatching {
        val outs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val ext = outs.firstOrNull { d ->
            d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                d.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET
        } ?: return@runCatching null
        ext.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() && !it.equals(Build.MODEL, ignoreCase = true) }
            ?: "Headphones"
    }.getOrNull()

    fun openWifiPanel() {
        start(Intent(Settings.Panel.ACTION_WIFI)) || start(Intent(Settings.ACTION_WIFI_SETTINGS))
    }

    fun openBluetooth() {
        start(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    fun openAndroidSettings() {
        start(Intent(Settings.ACTION_SETTINGS))
    }

    fun openHomeSettings() {
        start(Intent(Settings.ACTION_HOME_SETTINGS)) || start(Intent(Settings.ACTION_SETTINGS))
    }

    fun expandStatusBarNotifications(): Boolean = invokeStatusBar(EXPAND_NOTIFICATIONS)

    fun expandStatusBarQuickSettings(): Boolean = invokeStatusBar(EXPAND_SETTINGS)

    private fun invokeStatusBar(methodName: String): Boolean = runCatching {
        val sb = app.getSystemService(STATUS_BAR_SERVICE) ?: return false
        val m: Method = sb.javaClass.getMethod(methodName)
        m.invoke(sb)
        true
    }.getOrDefault(false)

    fun isDefaultHome(): Boolean {
        val roles = app.getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) return roles.isRoleHeld(RoleManager.ROLE_HOME)
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return app.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == app.packageName
    }

    fun requestDefaultHome(activity: Activity) {
        val roles = activity.getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
            val launched = try {
                @Suppress("DEPRECATION")
                activity.startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), REQUEST_HOME_ROLE)
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
            if (launched) return
        }
        try {
            activity.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            openAndroidSettings()
        }
    }

    fun start(intent: Intent): Boolean = try {
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    companion object {
        private const val BRIGHTNESS_MAX = 255
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val STATUS_BAR_SERVICE = "statusbar"
        private const val EXPAND_NOTIFICATIONS = "expandNotificationsPanel"
        private const val EXPAND_SETTINGS = "expandSettingsPanel"
        private const val REQUEST_HOME_ROLE = 0x4D45
    }
}

/**
 * Precision LRA Haptic Composition helper (`VibratorManager` on Android 13+) for tactile corner-tilt micro-ticks,
 * grid drag-snap clicks, and Turnstile launch rises.
 */
class MetroHaptics(context: Context) {
    private val vibrator = context.applicationContext.getSystemService(VibratorManager::class.java)?.defaultVibrator

    fun tiltPress() = playPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale = 0.55f)

    fun gridSnap() = playPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale = 0.75f)

    fun turnstileLaunch() = playPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, scale = 0.65f)

    private fun playPrimitive(primitiveId: Int, scale: Float) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        runCatching {
            if (v.areAllPrimitivesSupported(primitiveId)) {
                v.vibrate(VibrationEffect.startComposition().addPrimitive(primitiveId, scale).compose())
            } else {
                v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            }
        }
    }
}
