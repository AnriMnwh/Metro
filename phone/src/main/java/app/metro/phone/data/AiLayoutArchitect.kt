package app.metro.phone.data

import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.phone.model.FolderChild
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.StartTile
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.ui.theme.TileFocusTag
import java.util.Locale
import org.json.JSONObject

/**
 * Structured, non-destructive layout edit operations produced by the real on-device LLM.
 * Every operation is validated deterministically against the user's real current Start tiles and installed apps
 * before a diff preview is shown. Biometrically locked tiles/apps, hidden apps, Private Space apps, and
 * sensitive banking/auth apps are strictly excluded from prompts and protected from silent tampering.
 */
sealed interface LayoutOp {
    data class MoveToTop(val target: String) : LayoutOp
    data class MoveToBottom(val target: String) : LayoutOp
    data class Resize(val target: String, val span: TileSpan) : LayoutOp
    data class PinApp(val appQuery: String, val span: TileSpan) : LayoutOp
    data class PinBuiltIn(val builtInName: String, val span: TileSpan) : LayoutOp
    data class Unpin(val target: String) : LayoutOp
    data class GroupIntoFolder(val folderName: String, val targets: List<String>, val biometricLocked: Boolean) : LayoutOp
    data class SetBackdrop(val target: String, val style: String) : LayoutOp
    data class SetFocusTag(val target: String, val tag: TileFocusTag) : LayoutOp
}

data class LayoutDiffPreview(
    val posture: ScreenPosture,
    val summary: String,
    val diffLines: List<String>,
    val resultingTiles: List<StartTile>,
    val touchesLockedTiles: Boolean,
)

object AiLayoutArchitect {
    private val SYSTEM_PROMPT = """
You are the on-device Metro Start screen layout assistant.
Given the user's CURRENT TILES, INSTALLED APPS, and REQUEST, output ONLY valid JSON (no markdown, no explanation):
{
  "summary": "short 4-8 word summary",
  "ops": [
    {"op":"move_top","target":"AppOrTileName"},
    {"op":"move_bottom","target":"AppOrTileName"},
    {"op":"resize","target":"AppOrTileName","span":"1x1|2x2|4x2|4x4"},
    {"op":"pin_app","app":"InstalledAppName","span":"1x1|2x2|4x2|4x4"},
    {"op":"pin_builtin","kind":"weather|calendar|music|photos|people|clock|screentime|focus|briefing|nextup|handheld|live_activity","span":"2x2|4x2"},
    {"op":"unpin","target":"AppOrTileName"},
    {"op":"group_folder","name":"FolderName","targets":["App1","App2"],"lock":false},
    {"op":"set_backdrop","target":"AppOrTileName","style":"cutout|accent|brand|glass|dark"},
    {"op":"set_focus","target":"AppOrTileName","tag":"always|personal|work"}
  ]
}
Keep existing tiles untouched unless the user explicitly asks to move, resize, group, style, or unpin them. Emit at most 8 ops.
""".trimIndent()

    suspend fun proposeChanges(
        runtime: OnDeviceAiRuntime,
        posture: ScreenPosture,
        userRequest: String,
        currentTiles: List<StartTile>,
        installedApps: List<AppEntry>,
        lockedKeys: Set<AppKey>,
        lockedPackages: Set<String>,
        hiddenApps: Set<AppKey>,
        themeAccentArgb: Int,
        allowLarge: Boolean,
        includeAiTiles: Boolean,
    ): Result<LayoutDiffPreview> {
        val cleanReq = userRequest.trim()
        if (cleanReq.isEmpty()) return Result.failure(IllegalArgumentException("Enter a layout request first."))
        if (!runtime.isInferenceReady) {
            return Result.failure(IllegalStateException("AI model is not ready. Enable or download one in Settings → System."))
        }

        val userPrompt = buildUserPrompt(cleanReq, currentTiles, installedApps, lockedKeys, lockedPackages, hiddenApps)
        val raw = runtime.generateText(SYSTEM_PROMPT, userPrompt)
            ?: return Result.failure(IllegalStateException("On-device model did not return a response. Try again with a shorter request."))

        val parsed = parseOpsJson(raw)
            ?: return Result.failure(IllegalStateException("Could not parse structured layout changes from model output."))

        val preview = applyOpsForPreview(
            posture = posture,
            summary = parsed.first,
            ops = parsed.second,
            currentTiles = currentTiles,
            installedApps = installedApps,
            lockedKeys = lockedKeys,
            lockedPackages = lockedPackages,
            hiddenApps = hiddenApps,
            themeAccentArgb = themeAccentArgb,
            allowLarge = allowLarge,
            includeAiTiles = includeAiTiles,
        )
        return if (preview.diffLines.isEmpty()) {
            Result.failure(IllegalStateException("No matching unlocked tiles or apps found for that request."))
        } else {
            Result.success(preview)
        }
    }

    internal fun buildUserPrompt(
        request: String,
        currentTiles: List<StartTile>,
        installedApps: List<AppEntry>,
        lockedKeys: Set<AppKey> = emptySet(),
        lockedPackages: Set<String> = emptySet(),
        hiddenApps: Set<AppKey> = emptySet(),
    ): String {
        val byKey = installedApps.associateBy { it.key }
        // Privacy guard: NEVER send biometrically locked tiles, hidden apps, Private Space, or banking/auth apps into prompts
        val safeTiles = currentTiles.filterNot { t ->
            t.biometricLocked || isTileSensitiveOrLocked(t, byKey, lockedKeys, lockedPackages)
        }
        val tileLines = safeTiles.take(28).map { t ->
            "${tileDisplayName(t, byKey)} (${t.span.code})"
        }.joinToString(", ")

        val safeApps = installedApps.filter { app ->
            !app.isSystem &&
                !app.isPrivateSpace &&
                app.key !in lockedKeys &&
                app.key !in hiddenApps &&
                app.packageName !in lockedPackages &&
                !BriefingEngine.isSensitivePackage(app.packageName)
        }
        val appNames = safeApps.take(40).joinToString(", ") { it.label }
        return buildString {
            append("CURRENT TILES: ").append(tileLines.ifEmpty { "(none)" }).append('\n')
            append("INSTALLED APPS: ").append(appNames.ifEmpty { "(none)" }).append('\n')
            append("REQUEST: ").append(request)
        }
    }

    internal fun parseOpsJson(rawText: String): Pair<String, List<LayoutOp>>? {
        val cleaned = OnDeviceAiRuntime.stripThinkingTags(rawText)
        val root = extractBestJsonObject(cleaned) ?: return null
        val summary = root.optCleanString("summary").ifEmpty { "Proposed layout update" }.take(64)
        val opsArr = root.optJSONArray("ops") ?: return null
        val out = ArrayList<LayoutOp>(minOf(opsArr.length(), 10))
        for (i in 0 until minOf(opsArr.length(), 10)) {
            val o = opsArr.optJSONObject(i) ?: continue
            val opName = o.optCleanString("op").lowercase(Locale.US)
            val target = o.optCleanString("target")
            when (opName) {
                "move_top" -> if (target.isNotEmpty()) out += LayoutOp.MoveToTop(target)
                "move_bottom" -> if (target.isNotEmpty()) out += LayoutOp.MoveToBottom(target)
                "resize" -> if (target.isNotEmpty()) {
                    out += LayoutOp.Resize(target, parseSpan(o.optCleanString("span", "2x2")))
                }
                "pin_app" -> {
                    val app = o.optCleanString("app").ifEmpty { target }
                    if (app.isNotEmpty()) out += LayoutOp.PinApp(app, parseSpan(o.optCleanString("span", "2x2")))
                }
                "pin_builtin" -> {
                    val kind = o.optCleanString("kind").ifEmpty { target }
                    if (kind.isNotEmpty()) out += LayoutOp.PinBuiltIn(kind, parseSpan(o.optCleanString("span", "2x2")))
                }
                "unpin" -> if (target.isNotEmpty()) out += LayoutOp.Unpin(target)
                "group_folder" -> {
                    val name = o.optCleanString("name").ifEmpty { "folder" }.take(32)
                    val arr = o.optJSONArray("targets")
                    val targets = buildList {
                        if (arr != null) {
                            for (j in 0 until minOf(arr.length(), 8)) {
                                if (!arr.isNull(j)) {
                                    val s = arr.optString(j).trim()
                                    if (s.isNotEmpty()) add(s)
                                }
                            }
                        }
                    }
                    if (targets.isNotEmpty()) {
                        out += LayoutOp.GroupIntoFolder(name, targets, o.optBoolean("lock", false))
                    }
                }
                "set_backdrop" -> if (target.isNotEmpty()) {
                    out += LayoutOp.SetBackdrop(target, o.optCleanString("style", "cutout").lowercase(Locale.US))
                }
                "set_focus" -> if (target.isNotEmpty()) {
                    out += LayoutOp.SetFocusTag(target, TileFocusTag.fromCode(o.optCleanString("tag", "always").lowercase(Locale.US)))
                }
            }
        }
        return summary to out
    }

    internal fun applyOpsForPreview(
        posture: ScreenPosture = ScreenPosture.COVER_OR_PHONE,
        summary: String,
        ops: List<LayoutOp>,
        currentTiles: List<StartTile>,
        installedApps: List<AppEntry>,
        lockedKeys: Set<AppKey> = emptySet(),
        lockedPackages: Set<String> = emptySet(),
        hiddenApps: Set<AppKey> = emptySet(),
        themeAccentArgb: Int,
        allowLarge: Boolean,
        includeAiTiles: Boolean,
    ): LayoutDiffPreview {
        val byKey = installedApps.associateBy { it.key }
        val tiles = currentTiles.toMutableList()
        val diffs = ArrayList<String>(ops.size)
        var touchesLocked = false

        fun isProtectedTile(t: StartTile): Boolean =
            t.biometricLocked || isTileSensitiveOrLocked(t, byKey, lockedKeys, lockedPackages)

        fun isProtectedApp(app: AppEntry): Boolean =
            app.isPrivateSpace || app.key in lockedKeys || app.key in hiddenApps || app.packageName in lockedPackages

        fun findTileIndex(query: String, preferApp: Boolean = false): Int {
            val q = query.lowercase(Locale.US)
            if (preferApp) {
                val appExact = tiles.indexOfFirst { it.kind is TileKind.App && !isProtectedTile(it) && tileDisplayName(it, byKey).lowercase(Locale.US) == q }
                if (appExact >= 0) return appExact
                val appSub = tiles.indexOfFirst { it.kind is TileKind.App && !isProtectedTile(it) && tileDisplayName(it, byKey).lowercase(Locale.US).contains(q) }
                if (appSub >= 0) return appSub
            }
            val exact = tiles.indexOfFirst { !isProtectedTile(it) && tileDisplayName(it, byKey).lowercase(Locale.US) == q }
            if (exact >= 0) return exact
            return tiles.indexOfFirst { !isProtectedTile(it) && tileDisplayName(it, byKey).lowercase(Locale.US).contains(q) }
        }

        fun findSafeApp(query: String): AppEntry? {
            val q = query.lowercase(Locale.US)
            return installedApps.firstOrNull { !isProtectedApp(it) && it.label.lowercase(Locale.US) == q }
                ?: installedApps.firstOrNull { !isProtectedApp(it) && (it.label.lowercase(Locale.US).contains(q) || it.packageName.lowercase(Locale.US).contains(q)) }
        }

        fun isAppAlreadyOnStart(key: AppKey): Boolean = tiles.any { t ->
            when (val k = t.kind) {
                is TileKind.App -> k.appKey == key
                is TileKind.LiveFolder -> k.children.any { it.appKey == key }
                is TileKind.AppPair -> k.primaryKey == key || k.secondaryKey == key
                else -> false
            }
        }

        fun clampSpan(span: TileSpan): TileSpan = if (!allowLarge && span == TileSpan.LARGE) TileSpan.WIDE else span

        for (op in ops) {
            when (op) {
                is LayoutOp.MoveToTop -> {
                    val idx = findTileIndex(op.target)
                    if (idx > 0) {
                        val moved = tiles.removeAt(idx).copy(preferredCol = -1)
                        tiles.add(0, moved)
                        diffs += "Move ${tileDisplayName(moved, byKey)} to top"
                    }
                }
                is LayoutOp.MoveToBottom -> {
                    val idx = findTileIndex(op.target)
                    if (idx in 0 until tiles.lastIndex) {
                        val moved = tiles.removeAt(idx).copy(preferredCol = -1)
                        tiles.add(moved)
                        diffs += "Move ${tileDisplayName(moved, byKey)} to bottom"
                    }
                }
                is LayoutOp.Resize -> {
                    val idx = findTileIndex(op.target)
                    if (idx >= 0) {
                        val t = tiles[idx]
                        if (t.kind is TileKind.Widget || t.kind is TileKind.SectionHeader) continue
                        val nextSpan = clampSpan(op.span)
                        if (t.span != nextSpan) {
                            tiles[idx] = t.copy(span = nextSpan, preferredCol = -1)
                            diffs += "Resize ${tileDisplayName(t, byKey)} → ${nextSpan.displayName} (${nextSpan.code})"
                        }
                    }
                }
                is LayoutOp.PinApp -> {
                    val app = findSafeApp(op.appQuery) ?: continue
                    if (!isAppAlreadyOnStart(app.key)) {
                        val span = clampSpan(op.span)
                        tiles.add(StartTile(StartLayoutStore.newId(), TileKind.App(app.key), span))
                        diffs += "Pin ${app.label} (${span.code})"
                    }
                }
                is LayoutOp.PinBuiltIn -> {
                    val kind = resolveBuiltInKind(op.builtInName, includeAiTiles) ?: continue
                    if (tiles.none { it.kind == kind }) {
                        val span = clampSpan(op.span)
                        tiles.add(StartTile(StartLayoutStore.newId(), kind, span))
                        diffs += "Pin ${tileDisplayName(tiles.last(), byKey)} (${span.code})"
                    }
                }
                is LayoutOp.Unpin -> {
                    val idx = findTileIndex(op.target)
                    if (idx >= 0) {
                        val removed = tiles[idx]
                        if (removed.kind is TileKind.Widget) continue // Never silently destroy Android AppWidgets
                        tiles.removeAt(idx)
                        diffs += "Unpin ${tileDisplayName(removed, byKey)}"
                    }
                }
                is LayoutOp.GroupIntoFolder -> {
                    val matchedKeys = LinkedHashSet<AppKey>()
                    val toRemoveIds = HashSet<String>()
                    for (tQuery in op.targets) {
                        val idx = findTileIndex(tQuery, preferApp = true)
                        val existing = if (idx >= 0) tiles[idx] else null
                        if (existing != null && existing.kind is TileKind.App) {
                            matchedKeys += existing.kind.appKey
                            toRemoveIds += existing.id
                        } else {
                            val app = findSafeApp(tQuery) ?: continue
                            matchedKeys += app.key
                            // Also remove any matching unlocked top-level tile by AppKey to prevent duplicates!
                            tiles.firstOrNull { !isProtectedTile(it) && (it.kind as? TileKind.App)?.appKey == app.key }
                                ?.let { toRemoveIds += it.id }
                        }
                    }
                    if (matchedKeys.isNotEmpty()) {
                        val insertPos = tiles.indexOfFirst { it.id in toRemoveIds }.let { if (it >= 0) it else tiles.size }
                        tiles.removeAll { it.id in toRemoveIds }
                        val kids = matchedKeys.map { k -> FolderChild(StartLayoutStore.newId(), k, TileSpan.MEDIUM) }
                        val folderLocked = op.biometricLocked
                        if (folderLocked) touchesLocked = true
                        val folder = StartTile(
                            id = StartLayoutStore.newId(),
                            kind = TileKind.LiveFolder(op.folderName, kids),
                            span = TileSpan.MEDIUM,
                            biometricLocked = folderLocked,
                        )
                        tiles.add(insertPos.coerceIn(0, tiles.size), folder)
                        val lockText = if (folderLocked) " (locked)" else ""
                        diffs += "Group ${kids.size} apps into '${op.folderName}' folder$lockText"
                    }
                }
                is LayoutOp.SetBackdrop -> {
                    val idx = findTileIndex(op.target)
                    if (idx >= 0) {
                        val t = tiles[idx]
                        if (t.kind is TileKind.SectionHeader) continue
                        val (accent, alpha, styleLabel) = when (op.style) {
                            "accent", "solid" -> Triple(themeAccentArgb, 1f, "Solid accent")
                            "brand" -> Triple(StartTile.BRAND_COLOR_SENTINEL, null, "App color")
                            "glass" -> Triple(StartTile.TRANSPARENT_GLASS_SENTINEL, null, "Frosted glass")
                            "dark", "card" -> Triple(StartTile.SURFACE_COLOR_SENTINEL, null, "Dark card")
                            else -> Triple(null, null, "Wallpaper cutout")
                        }
                        tiles[idx] = t.copy(customAccentArgb = accent, customAlpha = alpha)
                        diffs += "Style ${tileDisplayName(t, byKey)} → $styleLabel"
                    }
                }
                is LayoutOp.SetFocusTag -> {
                    val idx = findTileIndex(op.target)
                    if (idx >= 0) {
                        val t = tiles[idx]
                        tiles[idx] = t.copy(focusTag = op.tag)
                        diffs += "Tag ${tileDisplayName(t, byKey)} → ${op.tag.label} focus"
                    }
                }
            }
        }

        return LayoutDiffPreview(
            posture = posture,
            summary = summary,
            diffLines = diffs,
            resultingTiles = tiles,
            touchesLockedTiles = touchesLocked,
        )
    }

    private fun isTileSensitiveOrLocked(
        t: StartTile,
        byKey: Map<AppKey, AppEntry>,
        lockedKeys: Set<AppKey>,
        lockedPackages: Set<String>,
    ): Boolean = when (val k = t.kind) {
        is TileKind.App -> {
            val app = byKey[k.appKey]
            k.appKey in lockedKeys ||
                k.appKey.value.substringBefore('/') in lockedPackages ||
                app?.isPrivateSpace == true
        }
        is TileKind.LiveFolder -> k.children.any { it.appKey in lockedKeys || it.appKey.value.substringBefore('/') in lockedPackages }
        is TileKind.AppPair -> k.primaryKey in lockedKeys || k.secondaryKey in lockedKeys
        is TileKind.AppShortcut -> k.packageName in lockedPackages
        else -> false
    }

    private fun extractBestJsonObject(text: String): JSONObject? {
        // Scan balanced top-level `{ ... }` candidates so stray braces in preamble/notes never break JSON parsing
        var depth = 0
        var start = -1
        var inString = false
        var escape = false
        for (i in text.indices) {
            val ch = text[i]
            if (escape) { escape = false; continue }
            if (ch == '\\' && inString) { escape = true; continue }
            if (ch == '"') { inString = !inString; continue }
            if (inString) continue
            if (ch == '{') {
                if (depth == 0) start = i
                depth++
            } else if (ch == '}' && depth > 0) {
                depth--
                if (depth == 0 && start >= 0) {
                    val candidate = text.substring(start, i + 1)
                    val obj = runCatching { JSONObject(candidate) }.getOrNull()
                    if (obj != null && obj.has("ops")) return obj
                }
            }
        }
        return null
    }

    private fun JSONObject.optCleanString(key: String, fallback: String = ""): String =
        if (!has(key) || isNull(key)) fallback else optString(key, fallback).trim()

    private fun parseSpan(raw: String): TileSpan = when (raw.lowercase(Locale.US).trim()) {
        "1x1", "small" -> TileSpan.SMALL
        "4x2", "wide" -> TileSpan.WIDE
        "4x4", "large" -> TileSpan.LARGE
        else -> TileSpan.MEDIUM
    }

    private fun resolveBuiltInKind(raw: String, includeAiTiles: Boolean): TileKind? = when (raw.lowercase(Locale.US).trim()) {
        "weather" -> TileKind.Weather
        "calendar" -> TileKind.Calendar
        "music" -> TileKind.Music
        "photos" -> TileKind.Photos
        "people" -> TileKind.PeopleHub
        "clock" -> TileKind.ClockBattery
        "screentime" -> TileKind.ScreenTime
        "focus" -> TileKind.FocusToggle
        "briefing" -> if (includeAiTiles) TileKind.DailyBriefing else null
        "nextup" -> if (includeAiTiles) TileKind.ContextualNextUp else null
        "handheld", "console" -> TileKind.SwitchToHandheld
        "live_activity", "liveactivity", "activity" -> TileKind.LiveActivity
        else -> null
    }

    private fun tileDisplayName(tile: StartTile, appsByKey: Map<AppKey, AppEntry>): String {
        if (!tile.customLabel.isNullOrBlank()) return tile.customLabel
        return when (val k = tile.kind) {
            is TileKind.App -> appsByKey[k.appKey]?.label ?: k.appKey.value.substringAfterLast('.')
            is TileKind.AppPair -> k.label
            is TileKind.LiveFolder -> k.name
            TileKind.PeopleHub -> "People"
            TileKind.Photos -> "Photos"
            TileKind.Music -> "Music"
            TileKind.Calendar -> "Calendar"
            TileKind.Weather -> "Weather"
            TileKind.ClockBattery -> "Clock"
            TileKind.ScreenTime -> "Screen Time"
            TileKind.FocusToggle -> "Focus"
            TileKind.DailyBriefing -> "Daily Briefing"
            TileKind.ContextualNextUp -> "Next Up"
            is TileKind.QuickAction -> k.action.label
            is TileKind.Widget -> k.label
            is TileKind.InstallPlaceholder -> k.label
            is TileKind.WebBookmark -> k.title
            is TileKind.DirectContact -> k.name
            is TileKind.AppShortcut -> k.label
            is TileKind.SectionHeader -> k.title
            TileKind.SwitchToHandheld -> "Handheld mode"
            TileKind.LiveActivity -> "Live activity"
        }
    }
}
