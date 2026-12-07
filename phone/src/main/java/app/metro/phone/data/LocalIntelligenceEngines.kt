package app.metro.phone.data

import app.metro.core.io.AtomicFiles
import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.core.model.MetroNotification
import app.metro.core.model.NowPlaying
import app.metro.phone.model.FolderChild
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.QuickActionType
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.StartTile
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.ui.theme.TileFocusTag
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

// --- 1. On-Device Daily Briefing & Notification Digest (100% Local, Zero Cloud Calls) -----------------------------

data class DailyBriefingDigest(
    val headline: String,
    val detail: String,
    val badgeCount: Int,
    val excludedSensitiveCount: Int,
    val generatedByOnDeviceAi: Boolean = false,
)

object BriefingEngine {
    private val SENSITIVE_PKG_TOKENS = listOf(
        "bank", "chase", "citi", "wellsfargo", "bofa", "amex", "capitalone", "usbank", "discover",
        "sofi", "monzo", "paypal", "venmo", "cashapp", "zelle", "coinbase", "robinhood", "schwab",
        "fidelity", "stripe", "wise", "revolut", "kraken", "binance",
        "authenticator", "authy", "aegis", "ente", "freeotp", "bitwarden", "1password", "keepass",
        "dashlane", "protonpass", "lastpass", "okta", "duo", "yubico", "wallet", "gpay", "samsungpay",
    )

    fun isSensitivePackage(packageName: String): Boolean {
        val pkgLower = packageName.lowercase(Locale.US)
        return SENSITIVE_PKG_TOKENS.any { token -> pkgLower.contains(token) }
    }

    fun isSensitiveNotification(
        n: MetroNotification,
        lockedPackages: Set<String>,
        privateSpaceSerials: Set<Long> = emptySet(),
    ): Boolean {
        if (n.otpCode != null) return true
        if (n.packageName in lockedPackages) return true
        if (n.userSerial != 0L && n.userSerial in privateSpaceSerials) return true
        return isSensitivePackage(n.packageName)
    }

    /**
     * Builds a calm 2-line Selawik digest strictly on-device. Returns `null` immediately when AI features or Daily
     * Briefing are disabled via [PhonePrefs].
     */
    fun buildDigest(
        prefs: PhonePrefs,
        notifications: List<MetroNotification>,
        agenda: List<CalendarAgendaItem>,
        weather: WeatherSnapshot?,
        lockedPackages: Set<String>,
        hour24: Int,
    ): DailyBriefingDigest? {
        if (!prefs.aiFeaturesEnabled || !prefs.aiDailyBriefing) return null

        var excluded = 0
        val safeNotifs = ArrayList<MetroNotification>(notifications.size)
        for (n in notifications) {
            if (isSensitiveNotification(n, lockedPackages)) {
                excluded++
            } else {
                safeNotifs += n
            }
        }

        val greeting = when (hour24) {
            in 5..11 -> "morning brief"
            in 12..16 -> "afternoon brief"
            in 17..21 -> "evening brief"
            else -> "night brief"
        }

        val byApp = safeNotifs.groupBy { it.appLabel }
        val topAppEntry = byApp.entries.maxByOrNull { it.value.size }
        val nextEvent = agenda.firstOrNull()

        val headline = when {
            safeNotifs.isNotEmpty() && topAppEntry != null -> {
                val others = byApp.size - 1
                val tail = if (others > 0) " + $others more" else ""
                "${safeNotifs.size} updates · ${topAppEntry.key} (${topAppEntry.value.size})$tail"
            }
            nextEvent != null -> "next · ${nextEvent.title}"
            weather != null -> "$greeting · ${weather.tempDegrees}° ${weather.condition.label}"
            else -> "$greeting · all clear"
        }

        val detail = when {
            nextEvent != null && safeNotifs.isNotEmpty() -> {
                "next ${nextEvent.timeLabel}: ${nextEvent.title}"
            }
            safeNotifs.isNotEmpty() -> {
                val first = safeNotifs.first()
                if (prefs.hideNotificationBody) {
                    "${first.appLabel}: new message"
                } else {
                    val snippet = first.text.ifBlank { first.title }.take(56)
                    "${first.title.ifBlank { first.appLabel }} — $snippet"
                }
            }
            weather != null -> {
                "${weather.city} · H ${weather.highDegrees}° / L ${weather.lowDegrees}°"
            }
            excluded > 0 -> "$excluded private alert${if (excluded == 1) "" else "s"} kept hidden"
            else -> "no pending alerts or events"
        }

        return DailyBriefingDigest(
            headline = headline,
            detail = detail,
            badgeCount = safeNotifs.size,
            excludedSensitiveCount = excluded,
            generatedByOnDeviceAi = false,
        )
    }

    private val BRIEFING_SYSTEM_PROMPT = """
You are an on-device Metro Daily Briefing writer.
Summarize the user's notifications, upcoming calendar, and weather into EXACTLY a compact JSON object:
{"headline":"max 42 chars calm lowercase summary","detail":"max 78 chars helpful second line"}
Never invent facts. Keep tone crisp, calm, and factual. Output JSON only.
""".trimIndent()

    internal fun buildSignature(
        prefs: PhonePrefs,
        notifications: List<MetroNotification>,
        agenda: List<CalendarAgendaItem>,
        weather: WeatherSnapshot?,
        lockedPackages: Set<String>,
        hour24: Int,
        privateSpaceSerials: Set<Long> = emptySet(),
    ): String {
        val safe = notifications.filterNot { isSensitiveNotification(it, lockedPackages, privateSpaceSerials) }
        val nSig = safe.take(8).joinToString("|") { "${it.key}:${it.postTime}" }
        val aSig = agenda.take(3).joinToString("|") { "${it.title}@${it.timeLabel}" }
        val wSig = weather?.let { "${it.city}:${it.tempDegrees}:${it.condition.name}" }.orEmpty()
        return "${prefs.hideNotificationBody}#${hour24 / 2}#$nSig#$aSig#$wSig"
    }

    internal fun parseLlmDigest(
        rawText: String,
        badgeCount: Int,
        excludedSensitiveCount: Int,
    ): DailyBriefingDigest? {
        val start = rawText.indexOf('{')
        val end = rawText.lastIndexOf('}')
        if (start >= 0 && end > start) {
            val obj = runCatching { JSONObject(rawText.substring(start, end + 1)) }.getOrNull()
            if (obj != null) {
                val h = obj.optString("headline").trim().take(56)
                val d = obj.optString("detail").trim().take(96)
                if (h.isNotEmpty()) {
                    return DailyBriefingDigest(
                        headline = h,
                        detail = d.ifEmpty { "on-device summary" },
                        badgeCount = badgeCount,
                        excludedSensitiveCount = excludedSensitiveCount,
                        generatedByOnDeviceAi = true,
                    )
                }
            }
        }
        val lines = rawText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val first = lines.firstOrNull()?.take(56) ?: return null
        val second = lines.getOrNull(1)?.take(96) ?: "on-device summary"
        return DailyBriefingDigest(
            headline = first,
            detail = second,
            badgeCount = badgeCount,
            excludedSensitiveCount = excludedSensitiveCount,
            generatedByOnDeviceAi = true,
        )
    }

    /**
     * Generates a genuine on-device LLM Daily Briefing via [OnDeviceAiRuntime] (Tier 1 Gemini Nano or Tier 2 LiteRT-LM).
     * Strictly excludes OTP codes, banking/auth apps, and biometrically locked packages BEFORE constructing the prompt.
     * Returns `null` when AI is disabled or no real on-device model is active.
     */
    suspend fun generateOnDeviceDigest(
        runtime: OnDeviceAiRuntime,
        prefs: PhonePrefs,
        notifications: List<MetroNotification>,
        agenda: List<CalendarAgendaItem>,
        weather: WeatherSnapshot?,
        lockedPackages: Set<String>,
        hour24: Int,
        privateSpaceSerials: Set<Long> = emptySet(),
    ): DailyBriefingDigest? {
        if (!prefs.aiFeaturesEnabled || !prefs.aiDailyBriefing || !runtime.isInferenceReady) return null

        var excluded = 0
        val safeNotifs = ArrayList<MetroNotification>(notifications.size)
        for (n in notifications) {
            if (isSensitiveNotification(n, lockedPackages, privateSpaceSerials)) excluded++ else safeNotifs += n
        }

        val prompt = buildString {
            append("TIME: ").append(hour24).append(":00\n")
            if (weather != null) {
                append("WEATHER: ").append(weather.city).append(' ')
                    .append(weather.tempDegrees).append("deg ").append(weather.condition.label)
                    .append(" (H ").append(weather.highDegrees).append(" / L ").append(weather.lowDegrees).append(")\n")
            }
            if (agenda.isNotEmpty()) {
                append("UPCOMING CALENDAR:\n")
                for (ev in agenda.take(3)) {
                    append("- ").append(ev.timeLabel).append(": ").append(ev.title.take(48)).append('\n')
                }
            }
            if (safeNotifs.isNotEmpty()) {
                append("NOTIFICATIONS (${safeNotifs.size}):\n")
                for (n in safeNotifs.take(8)) {
                    if (prefs.hideNotificationBody) {
                        append("- ").append(n.appLabel).append(": new update\n")
                    } else {
                        val body = n.text.ifBlank { n.title }.take(80)
                        append("- ").append(n.appLabel).append(" (").append(n.title.take(30)).append("): ").append(body).append('\n')
                    }
                }
            } else {
                append("NOTIFICATIONS: none\n")
            }
        }

        val raw = runtime.generateText(BRIEFING_SYSTEM_PROMPT, prompt, timeoutMs = 14_000L) ?: return null
        return parseLlmDigest(raw, safeNotifs.size, excluded)
    }
}

/**
 * Private 100% on-device launcher app-launch frequency store keyed by `(AppKey, 4-hour bucket, weekend)`.
 * Powers real habit-learned Contextual Next Up recommendations (never records locked apps).
 */
class AppLaunchHistoryStore(
    filesDir: File,
    private val scope: CoroutineScope,
) {
    private val file = File(filesDir, "phone/launch_history.json")
    private val mutex = Mutex()
    private val counts = HashMap<String, Int>()
    private val _snapshot = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val raw = AtomicFiles.readTextCapped(file, 128 * 1024) ?: return@withLock
                val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return@withLock
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optInt(k, 0)
                    if (v > 0) counts[k] = v
                }
                _snapshot.value = counts.toMap()
                _version.value++
            }
        }
    }

    fun recordLaunch(appKey: AppKey, nowCal: Calendar = Calendar.getInstance()) {
        val hour = nowCal.get(Calendar.HOUR_OF_DAY)
        val weekend = nowCal.get(Calendar.DAY_OF_WEEK).let { it == Calendar.SATURDAY || it == Calendar.SUNDAY }
        val slotKey = slotKey(appKey, hour, weekend)
        val totalKey = "all|${appKey.value}"
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                counts[slotKey] = (counts[slotKey] ?: 0) + 1
                counts[totalKey] = (counts[totalKey] ?: 0) + 1
                if (counts.size > 320) {
                    val keep = counts.entries.sortedByDescending { it.value }.take(240).associate { it.toPair() }
                    counts.clear()
                    counts.putAll(keep)
                }
                val immutable = counts.toMap()
                val json = JSONObject()
                immutable.forEach { (k, v) -> json.put(k, v) }
                AtomicFiles.writeAtomic(file, json.toString())
                _snapshot.value = immutable
                _version.value++
            }
        }
    }

    /** Lock-free read over the latest immutable snapshot published under [mutex]. */
    fun scoresFor(hour24: Int, isWeekend: Boolean): Map<AppKey, Float> {
        val bucket = hour24 / 4
        val prefix = "${if (isWeekend) "we" else "wd"}$bucket|"
        val snap = _snapshot.value
        if (snap.isEmpty()) return emptyMap()
        val out = HashMap<AppKey, Float>()
        for ((k, v) in snap) {
            if (k.startsWith(prefix)) {
                val appKey = AppKey(k.removePrefix(prefix))
                out[appKey] = (out[appKey] ?: 0f) + v * 3.0f
            } else if (k.startsWith("all|")) {
                val appKey = AppKey(k.removePrefix("all|"))
                out[appKey] = (out[appKey] ?: 0f) + v * 0.4f
            }
        }
        return out
    }

    private fun slotKey(appKey: AppKey, hour24: Int, isWeekend: Boolean): String =
        "${if (isWeekend) "we" else "wd"}${hour24 / 4}|${appKey.value}"
}

// --- 2. On-Device Contextual "Next Up" Morphing Tile (100% Local Heuristics) --------------------------------------

sealed interface NextUpTarget {
    data class SingleApp(val app: AppEntry) : NextUpTarget
    data class LaunchPair(val primary: AppEntry, val secondary: AppEntry, val label: String) : NextUpTarget
    data object OpenMusicHub : NextUpTarget
}

data class NextUpRecommendation(
    val title: String,
    val reasonTag: String,
    val target: NextUpTarget,
    val primaryKey: AppKey?,
)

object ContextualNextUpEngine {
    /**
     * Picks the single most relevant app or App Pair right now using purely local device signals (time of day,
     * unfolded posture, connected Bluetooth audio, active media session, pinned pairs). Returns `null` immediately
     * when AI features or Next Up are disabled.
     */
    fun resolve(
        prefs: PhonePrefs,
        hour24: Int,
        isWeekend: Boolean,
        posture: ScreenPosture,
        audioRoute: String?,
        nowPlaying: NowPlaying?,
        apps: List<AppEntry>,
        tiles: List<StartTile>,
        lockedPackages: Set<String>,
        launchScores: Map<AppKey, Float> = emptyMap(),
        aiReady: Boolean = true,
    ): NextUpRecommendation? {
        if (!prefs.aiFeaturesEnabled || !prefs.aiNextUpTile || !aiReady) return null
        if (apps.isEmpty()) return null

        val unlockedApps = apps.filter {
            it.packageName !in lockedPackages &&
                !it.isPrivateSpace &&
                !BriefingEngine.isSensitivePackage(it.packageName)
        }
        if (unlockedApps.isEmpty()) return null

        fun findByKeywords(vararg kws: String): AppEntry? = unlockedApps.firstOrNull { a ->
            kws.any { kw -> a.packageName.contains(kw, ignoreCase = true) || a.label.contains(kw, ignoreCase = true) }
        }

        // 1. Connected Bluetooth earbuds / headphones or active audio session -> Music / Podcasts
        if (audioRoute != null || nowPlaying?.playing == true) {
            val mediaApp = nowPlaying?.packageName?.let { pkg -> unlockedApps.firstOrNull { it.packageName == pkg } }
                ?: findByKeywords("spotify", "music", "pocketcasts", "podcast", "audible", "soundcloud", "tidal", "ytmusic")
            if (mediaApp != null) {
                return NextUpRecommendation(
                    title = mediaApp.label,
                    reasonTag = if (audioRoute != null) "${audioRoute.take(14).lowercase()} connected" else "now playing",
                    target = NextUpTarget.SingleApp(mediaApp),
                    primaryKey = mediaApp.key,
                )
            }
            return NextUpRecommendation(
                title = "Music",
                reasonTag = audioRoute?.lowercase() ?: "audio active",
                target = NextUpTarget.OpenMusicHub,
                primaryKey = null,
            )
        }

        // 2. Unfolded Z Fold inner screen -> prefer a pinned App Pair or productivity/reader app
        if (posture == ScreenPosture.UNFOLDED_INNER) {
            val byKey = unlockedApps.associateBy { it.key }
            val pinnedPair = tiles.mapNotNull { it.kind as? TileKind.AppPair }.firstOrNull { pair ->
                byKey[pair.primaryKey] != null && byKey[pair.secondaryKey] != null
            }
            if (pinnedPair != null) {
                val p1 = byKey[pinnedPair.primaryKey]!!
                val p2 = byKey[pinnedPair.secondaryKey]!!
                return NextUpRecommendation(
                    title = pinnedPair.label,
                    reasonTag = "unfolded pair",
                    target = NextUpTarget.LaunchPair(p1, p2, pinnedPair.label),
                    primaryKey = p1.key,
                )
            }
            val tabletApp = findByKeywords("obsidian", "notion", "docs", "kindle", "reader", "youtube", "chrome", "browser")
            if (tabletApp != null) {
                return NextUpRecommendation(
                    title = tabletApp.label,
                    reasonTag = "unfolded view",
                    target = NextUpTarget.SingleApp(tabletApp),
                    primaryKey = tabletApp.key,
                )
            }
        }

        // 3. Learned on-device launch habits for this time-of-day / weekend bucket
        if (launchScores.isNotEmpty()) {
            val learnedBest = unlockedApps
                .mapNotNull { app -> launchScores[app.key]?.let { score -> app to score } }
                .filter { it.second >= 2.0f }
                .maxByOrNull { it.second }
                ?.first
            if (learnedBest != null) {
                val slotTag = when {
                    hour24 in 5..11 -> "morning habit"
                    hour24 in 12..16 -> "midday habit"
                    hour24 in 17..20 -> "evening habit"
                    else -> "night habit"
                }
                return NextUpRecommendation(
                    title = learnedBest.label,
                    reasonTag = slotTag,
                    target = NextUpTarget.SingleApp(learnedBest),
                    primaryKey = learnedBest.key,
                )
            }
        }

        // 4. Cold-start time-of-day heuristics (only before local habits accumulate)
        val (kws, tag) = when {
            !isWeekend && hour24 in 7..10 -> listOf("mail", "gmail", "outlook", "slack", "teams", "calendar") to "weekday am"
            !isWeekend && hour24 in 11..16 -> listOf("slack", "teams", "notes", "keep", "docs", "chrome") to "workday"
            hour24 in 17..20 -> listOf("maps", "waze", "messages", "whatsapp", "telegram", "camera") to "commute & pm"
            hour24 >= 21 || hour24 < 6 -> listOf("clock", "alarm", "kindle", "audible", "youtube", "reddit") to "late night"
            else -> listOf("camera", "photos", "maps", "spotify", "chrome") to "weekend"
        }

        val matched = findByKeywords(*kws.toTypedArray()) ?: unlockedApps.firstOrNull { !it.isSystem } ?: unlockedApps.first()
        return NextUpRecommendation(
            title = matched.label,
            reasonTag = tag,
            target = NextUpTarget.SingleApp(matched),
            primaryKey = matched.key,
        )
    }
}

// --- 3. Local Natural-Language "Start Architect" (100% Rule-Based On-Device Parser) -------------------------------

data class ArchitectResult(
    val summary: String,
    val tiles: List<StartTile>,
)

object LocalStartArchitect {
    /**
     * Arranges a fresh Start layout locally from a plain-English user prompt (zero cloud API calls!).
     * Supports intents like:
     * - "minimal" / "clean" / "focus"
     * - "bottom" / "one-handed" / "thumb" (places key communications lower for reachability)
     * - "work" / "productivity" (tags work apps, pairs browser+notes)
     * - "creator" / "media" / "photo" (highlights Photos 4x4, Music, Camera, Video)
     * - "lock finance" / "private" (biometrically locks banking/finance/messaging apps)
     */
    fun generate(
        prompt: String,
        posture: ScreenPosture,
        apps: List<AppEntry>,
        includeAiTiles: Boolean,
    ): ArchitectResult {
        val p = prompt.lowercase(Locale.US)
        val wideInner = posture == ScreenPosture.UNFOLDED_INNER
        val wantsMinimal = listOf("minimal", "clean", "calm", "simple", "essential").any { it in p }
        val wantsThumb = listOf("bottom", "thumb", "one-hand", "one hand", "reach").any { it in p }
        val wantsWork = listOf("work", "office", "focus", "productiv", "business").any { it in p }
        val wantsMedia = listOf("media", "creator", "photo", "music", "entertain").any { it in p }
        val wantsLockSensitive = listOf("lock", "bank", "finance", "private", "secure").any { it in p }

        val used = HashSet<AppKey>()
        fun pick(vararg kws: String): AppEntry? {
            val found = apps.firstOrNull { e ->
                e.key !in used && kws.any { kw ->
                    e.packageName.contains(kw, ignoreCase = true) || e.label.contains(kw, ignoreCase = true)
                }
            }
            if (found != null) used += found.key
            return found
        }

        val phone = pick("dialer", "telecom", "phone")
        val messages = pick("messaging", "messages", "whatsapp", "telegram", "signal")
        val mail = pick("gmail", "outlook", "mail", "proton")
        val browser = pick("chrome", "sbrowser", "firefox", "brave", "edge", "browser")
        val camera = pick("camera")
        val maps = pick("apps.maps", "maps", "waze")
        val notes = pick("notes", "keep", "obsidian", "notion")
        val workChat = pick("slack", "teams", "discord", "zoom", "meet")
        val financeApps = apps.filter { e ->
            listOf("bank", "chase", "paypal", "venmo", "wallet", "revolut", "wise", "coinbase", "authenticator")
                .any { kw -> e.packageName.contains(kw, ignoreCase = true) || e.label.contains(kw, ignoreCase = true) }
        }.take(4)
        financeApps.forEach { used += it.key }

        val out = ArrayList<StartTile>(24)
        val g2 = if (wideInner) 1 else 0

        fun add(
            kind: TileKind,
            span: TileSpan,
            group: Int = 0,
            locked: Boolean = false,
            tag: TileFocusTag = TileFocusTag.ALWAYS,
        ) {
            out += StartTile(
                id = StartLayoutStore.newId(),
                kind = kind,
                span = span,
                foldGroup = group,
                biometricLocked = locked,
                focusTag = tag,
            )
        }

        // Top section: Hero Live Tiles
        if (wantsThumb) {
            // Put glanceable read-only tiles at the top so interactive comms sit lower in the thumb zone
            add(TileKind.Weather, TileSpan.WIDE, group = 0)
            add(TileKind.ClockBattery, TileSpan.MEDIUM, group = 0)
            add(TileKind.Calendar, TileSpan.WIDE, group = 0)
            if (includeAiTiles) add(TileKind.DailyBriefing, TileSpan.WIDE, group = 0)
        } else {
            if (includeAiTiles) add(TileKind.DailyBriefing, TileSpan.WIDE, group = 0)
            add(TileKind.Calendar, TileSpan.WIDE, group = 0)
            add(TileKind.Weather, TileSpan.MEDIUM, group = 0)
        }

        // Primary Communications
        if (phone != null) add(TileKind.App(phone.key), TileSpan.MEDIUM, group = 0)
        if (messages != null) add(TileKind.App(messages.key), TileSpan.MEDIUM, group = 0)
        if (!wantsMinimal) add(TileKind.PeopleHub, TileSpan.MEDIUM, group = 0)

        // Work / Productivity emphasis
        if (wantsWork) {
            if (mail != null) add(TileKind.App(mail.key), TileSpan.WIDE, group = g2, tag = TileFocusTag.WORK)
            if (workChat != null) add(TileKind.App(workChat.key), TileSpan.MEDIUM, group = g2, tag = TileFocusTag.WORK)
            if (browser != null && notes != null) {
                add(
                    TileKind.AppPair(browser.key, notes.key, "${browser.label.take(6)} + ${notes.label.take(6)}"),
                    TileSpan.WIDE,
                    group = g2,
                    tag = TileFocusTag.WORK,
                )
            }
            add(TileKind.FocusToggle, TileSpan.MEDIUM, group = g2)
        }

        // Media / Creator emphasis
        if (wantsMedia) {
            add(TileKind.Photos, TileSpan.LARGE, group = g2, tag = TileFocusTag.PERSONAL)
            add(TileKind.Music, TileSpan.WIDE, group = g2, tag = TileFocusTag.PERSONAL)
            if (camera != null) add(TileKind.App(camera.key), TileSpan.MEDIUM, group = 0)
        } else if (!wantsMinimal) {
            add(TileKind.Music, TileSpan.WIDE, group = g2)
            add(TileKind.Photos, if (wideInner) TileSpan.LARGE else TileSpan.MEDIUM, group = g2)
        }

        // Core Utilities & Controls
        if (browser != null && !wantsWork) add(TileKind.App(browser.key), TileSpan.MEDIUM, group = 0)
        if (maps != null && !wantsMinimal) add(TileKind.App(maps.key), TileSpan.MEDIUM, group = 0)
        if (includeAiTiles && !wantsMinimal) add(TileKind.ContextualNextUp, TileSpan.MEDIUM, group = g2)

        if (!wantsThumb) add(TileKind.ClockBattery, TileSpan.MEDIUM, group = g2)
        if (!wantsWork) add(TileKind.FocusToggle, TileSpan.SMALL, group = g2)
        add(TileKind.QuickAction(QuickActionType.TORCH), TileSpan.SMALL, group = g2)
        add(TileKind.QuickAction(QuickActionType.WIFI), TileSpan.SMALL, group = g2)
        add(TileKind.QuickAction(QuickActionType.SETTINGS), TileSpan.SMALL, group = g2)

        // Finance / Privacy folder
        if (financeApps.isNotEmpty()) {
            val kids = financeApps.map { FolderChild(StartLayoutStore.newId(), it.key, TileSpan.MEDIUM) }
            add(
                TileKind.LiveFolder("vault", kids),
                TileSpan.MEDIUM,
                group = g2,
                locked = wantsLockSensitive,
            )
        }

        if (!wantsMinimal) {
            add(TileKind.ScreenTime, TileSpan.WIDE, group = g2)
            val extras = apps.filter { !it.isSystem && it.key !in used }.take(if (wideInner) 6 else 3)
            extras.forEachIndexed { idx, app ->
                add(TileKind.App(app.key), TileSpan.MEDIUM, group = if (wideInner) idx % 2 else 0)
            }
        }

        val traits = buildList {
            if (wantsMinimal) add("minimal")
            if (wantsThumb) add("thumb-zone")
            if (wantsWork) add("work focus")
            if (wantsMedia) add("creator media")
            if (wantsLockSensitive) add("vault locked")
            if (isEmpty()) add("balanced grid")
        }.joinToString(" · ")

        return ArchitectResult(
            summary = "Arranged ${out.size} tiles ($traits)",
            tiles = out,
        )
    }
}
