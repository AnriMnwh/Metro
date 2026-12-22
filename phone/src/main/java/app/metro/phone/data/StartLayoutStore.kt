package app.metro.phone.data

import app.metro.core.io.AtomicFiles
import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.core.model.sanitizePersistedField
import app.metro.phone.model.FolderChild
import app.metro.phone.model.GridPacker
import app.metro.phone.model.LayoutSnapshot
import app.metro.phone.model.QuickActionType
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.StartTile
import app.metro.phone.model.TileIconStyle
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.ui.theme.FocusProfile
import app.metro.phone.ui.theme.TileFocusTag
import java.io.File
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class StartLayoutStore(
    private val filesDir: File,
    private val scope: CoroutineScope,
) {
    private val coverFile = File(filesDir, "phone/start_cover.json")
    private val innerFile = File(filesDir, "phone/start_inner.json")
    private val hiddenFile = File(filesDir, "phone/hidden_apps.txt")
    private val snapshotsFile = File(filesDir, "phone/layout_snapshots.json")
    private val mutex = Mutex()

    private val _coverTiles = MutableStateFlow<List<StartTile>>(emptyList())
    val coverTiles: StateFlow<List<StartTile>> = _coverTiles.asStateFlow()

    private val _innerTiles = MutableStateFlow<List<StartTile>>(emptyList())
    val innerTiles: StateFlow<List<StartTile>> = _innerTiles.asStateFlow()

    private val _hiddenApps = MutableStateFlow<Set<AppKey>>(emptySet())
    val hiddenApps: StateFlow<Set<AppKey>> = _hiddenApps.asStateFlow()

    private val _snapshots = MutableStateFlow<List<LayoutSnapshot>>(emptyList())
    val snapshots: StateFlow<List<LayoutSnapshot>> = _snapshots.asStateFlow()

    private data class UndoEntry(
        val cover: List<StartTile>,
        val inner: List<StartTile>,
        val hidden: Set<AppKey>,
    )

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val undoStack = ArrayDeque<UndoEntry>()
    private val pendingDeletedWidgets = HashSet<Int>()

    private val _canUndoArchitect = MutableStateFlow(false)
    val canUndoArchitect: StateFlow<Boolean> = _canUndoArchitect.asStateFlow()
    private var architectUndoPosture: ScreenPosture? = null
    private var architectUndoSnapshot: List<StartTile>? = null

    @Volatile private var loadedFromDisk = false
    @Volatile private var coverExistsOnDisk = false
    @Volatile private var innerExistsOnDisk = false
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val coverRaw = AtomicFiles.readTextCapped(coverFile, MAX_JSON_BYTES)
                val innerRaw = AtomicFiles.readTextCapped(innerFile, MAX_JSON_BYTES)
                if (coverRaw != null) {
                    _coverTiles.value = decodeTiles(coverRaw)
                    coverExistsOnDisk = true
                }
                if (innerRaw != null) {
                    _innerTiles.value = decodeTiles(innerRaw)
                    innerExistsOnDisk = true
                }
                val hiddenRaw = AtomicFiles.readTextCapped(hiddenFile, MAX_JSON_BYTES)
                if (hiddenRaw != null) {
                    _hiddenApps.value = hiddenRaw.lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .map(::AppKey)
                        .toSet()
                }
                val snapRaw = AtomicFiles.readTextCapped(snapshotsFile, MAX_SNAPSHOTS_BYTES)
                if (snapRaw != null) {
                    _snapshots.value = decodeSnapshots(snapRaw)
                }
                loadedFromDisk = true
                _loaded.value = true
            }
        }
    }

    fun tilesFor(posture: ScreenPosture): StateFlow<List<StartTile>> =
        if (posture == ScreenPosture.UNFOLDED_INNER) innerTiles else coverTiles

    suspend fun ensureSeeded(installedApps: List<AppEntry>) {
        if (installedApps.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!loadedFromDisk) {
                    val coverRaw = AtomicFiles.readTextCapped(coverFile, MAX_JSON_BYTES)
                    val innerRaw = AtomicFiles.readTextCapped(innerFile, MAX_JSON_BYTES)
                    if (coverRaw != null) {
                        _coverTiles.value = decodeTiles(coverRaw)
                        coverExistsOnDisk = _coverTiles.value.isNotEmpty()
                    }
                    if (innerRaw != null) {
                        _innerTiles.value = decodeTiles(innerRaw)
                        innerExistsOnDisk = _innerTiles.value.isNotEmpty()
                    }
                    loadedFromDisk = true
                    _loaded.value = true
                }
                if (!coverExistsOnDisk && _coverTiles.value.isEmpty()) {
                    val seededCover = buildStarterLayout(installedApps, wideInner = false)
                    _coverTiles.value = seededCover
                    AtomicFiles.writeAtomic(coverFile, encodeTiles(seededCover))
                    coverExistsOnDisk = true
                }
                if (!innerExistsOnDisk && _innerTiles.value.isEmpty()) {
                    val seededInner = buildStarterLayout(installedApps, wideInner = true)
                    _innerTiles.value = seededInner
                    AtomicFiles.writeAtomic(innerFile, encodeTiles(seededInner))
                    innerExistsOnDisk = true
                }
            }
        }
    }

    private fun pushUndoLocked() {
        if (undoStack.size >= MAX_UNDO_DEPTH) undoStack.removeFirst()
        undoStack.addLast(UndoEntry(_coverTiles.value, _innerTiles.value, _hiddenApps.value))
        _canUndo.value = undoStack.isNotEmpty()
    }

    private fun clearUndoLocked(onWidgetRemoved: (Int) -> Unit = {}) {
        undoStack.clear()
        _canUndo.value = false
        flushOrphanedResourcesLocked(onWidgetRemoved)
    }

    private fun flushOrphanedResourcesLocked(onWidgetRemoved: (Int) -> Unit = {}) {
        val referencedWidgets = HashSet<Int>()
        val referencedTileIds = HashSet<String>()
        fun collect(list: List<StartTile>) {
            for (t in list) {
                referencedTileIds += t.id
                (t.kind as? TileKind.Widget)?.let { referencedWidgets += it.appWidgetId }
            }
        }
        collect(_coverTiles.value)
        collect(_innerTiles.value)
        architectUndoSnapshot?.let(::collect)
        for (u in undoStack) {
            collect(u.cover)
            collect(u.inner)
        }
        val toDeleteWidgets = pendingDeletedWidgets.filter { it !in referencedWidgets }
        for (wid in toDeleteWidgets) {
            pendingDeletedWidgets.remove(wid)
            onWidgetRemoved(wid)
        }
        // Prune orphaned per-tile artwork files only once no current layout or undo entry references that tile ID
        val artDir = File(filesDir, "phone/tile_art")
        if (artDir.isDirectory) {
            artDir.listFiles()?.forEach { f ->
                val stem = f.nameWithoutExtension
                if (stem !in referencedTileIds) runCatching { f.delete() }
            }
        }
    }

    suspend fun mutate(
        posture: ScreenPosture,
        recordUndo: Boolean = true,
        onWidgetRemoved: (Int) -> Unit = {},
        transform: (List<StartTile>) -> List<StartTile>,
    ) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val flow = if (posture == ScreenPosture.UNFOLDED_INNER) _innerTiles else _coverTiles
                val file = if (posture == ScreenPosture.UNFOLDED_INNER) innerFile else coverFile
                val prev = flow.value
                val next = transform(prev)
                if (next == prev) return@withLock
                if (recordUndo) pushUndoLocked()
                flow.value = next
                AtomicFiles.writeAtomic(file, encodeTiles(next))
                flushOrphanedResourcesLocked(onWidgetRemoved)
            }
        }
    }

    suspend fun undoLastChange(onWidgetRemoved: (Int) -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entry = if (undoStack.isNotEmpty()) undoStack.removeLast() else return@withLock false
            _canUndo.value = undoStack.isNotEmpty()
            _coverTiles.value = entry.cover
            _innerTiles.value = entry.inner
            _hiddenApps.value = entry.hidden
            AtomicFiles.writeAtomic(coverFile, encodeTiles(entry.cover))
            AtomicFiles.writeAtomic(innerFile, encodeTiles(entry.inner))
            AtomicFiles.writeAtomic(hiddenFile, entry.hidden.joinToString("\n") { it.value })
            flushOrphanedResourcesLocked(onWidgetRemoved)
            true
        }
    }

    /** Replaces [posture]'s Start layout via Start Architect while saving a 1-tap per-posture Undo snapshot! */
    suspend fun applyArchitectLayout(
        posture: ScreenPosture,
        generated: List<StartTile>,
        onWidgetRemoved: (Int) -> Unit = {},
    ) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                // Clean up widgets only from any PREVIOUSLY overwritten architect undo snapshot (never the one we're saving now!)
                val supersededUndoWidgets = architectUndoSnapshot
                    ?.mapNotNull { (it.kind as? TileKind.Widget)?.appWidgetId }
                    ?.toSet()
                    .orEmpty()
                val flow = if (posture == ScreenPosture.UNFOLDED_INNER) _innerTiles else _coverTiles
                val file = if (posture == ScreenPosture.UNFOLDED_INNER) innerFile else coverFile
                val prev = flow.value
                architectUndoPosture = posture
                architectUndoSnapshot = prev
                _canUndoArchitect.value = true
                flow.value = generated
                AtomicFiles.writeAtomic(file, encodeTiles(generated))
                val stillReferenced = (_coverTiles.value + _innerTiles.value + prev)
                    .mapNotNull { (it.kind as? TileKind.Widget)?.appWidgetId }
                    .toSet()
                for (wid in supersededUndoWidgets - stillReferenced) onWidgetRemoved(wid)
            }
        }
    }

    suspend fun undoArchitectLayout(expectedPosture: ScreenPosture? = null): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val targetPosture = architectUndoPosture ?: return@withLock false
            if (expectedPosture != null && targetPosture != expectedPosture) return@withLock false
            val prev = architectUndoSnapshot ?: return@withLock false
            val flow = if (targetPosture == ScreenPosture.UNFOLDED_INNER) _innerTiles else _coverTiles
            val file = if (targetPosture == ScreenPosture.UNFOLDED_INNER) innerFile else coverFile
            flow.value = prev
            AtomicFiles.writeAtomic(file, encodeTiles(prev))
            architectUndoPosture = null
            architectUndoSnapshot = null
            _canUndoArchitect.value = false
            true
        }
    }

    suspend fun pinTile(posture: ScreenPosture, kind: TileKind, span: TileSpan = TileSpan.MEDIUM, foldGroup: Int = 0) {
        mutate(posture) { current ->
            val alreadyPinned = current.any { existing ->
                when {
                    existing.kind is TileKind.App && kind is TileKind.App -> existing.kind.appKey == kind.appKey
                    existing.kind is TileKind.AppPair && kind is TileKind.AppPair ->
                        existing.kind.primaryKey == kind.primaryKey && existing.kind.secondaryKey == kind.secondaryKey
                    existing.kind::class == kind::class &&
                        kind !is TileKind.LiveFolder && kind !is TileKind.Widget && kind !is TileKind.QuickAction &&
                        kind !is TileKind.App && kind !is TileKind.AppPair && kind !is TileKind.InstallPlaceholder &&
                        kind !is TileKind.WebBookmark && kind !is TileKind.DirectContact &&
                        kind !is TileKind.AppShortcut && kind !is TileKind.SectionHeader -> true
                    existing.kind is TileKind.AppShortcut && kind is TileKind.AppShortcut ->
                        existing.kind.packageName == kind.packageName && existing.kind.shortcutId == kind.shortcutId
                    existing.kind is TileKind.QuickAction && kind is TileKind.QuickAction -> existing.kind.action == kind.action
                    else -> false
                }
            }
            val lockedKeys = lockedAppKeysFor(_coverTiles.value, _innerTiles.value)
            val lockedPkgs = lockedPackagesFor(_coverTiles.value, _innerTiles.value)
            val inheritLock = when (kind) {
                is TileKind.App -> kind.appKey in lockedKeys || kind.appKey.value.substringBefore('/').substringBefore("#u") in lockedPkgs
                is TileKind.AppPair -> kind.primaryKey in lockedKeys || kind.secondaryKey in lockedKeys
                is TileKind.AppShortcut -> kind.packageName in lockedPkgs
                is TileKind.LiveFolder -> kind.children.any { it.appKey in lockedKeys || it.appKey.value.substringBefore('/').substringBefore("#u") in lockedPkgs }
                else -> false
            }
            if (alreadyPinned) current else current + StartTile(
                id = newId(),
                kind = kind,
                span = span,
                foldGroup = foldGroup,
                biometricLocked = inheritLock,
            )
        }
    }

    suspend fun pinMultipleApps(
        posture: ScreenPosture,
        appKeys: List<AppKey>,
        span: TileSpan = TileSpan.MEDIUM,
        foldGroup: Int = 0,
    ): Int {
        if (appKeys.isEmpty()) return 0
        var added = 0
        mutate(posture) { current ->
            val lockedKeys = lockedAppKeysFor(_coverTiles.value, _innerTiles.value)
            val lockedPkgs = lockedPackagesFor(_coverTiles.value, _innerTiles.value)
            val existingApps = current.mapNotNull { (it.kind as? TileKind.App)?.appKey }.toHashSet()
            val toAdd = appKeys.distinct().filter { it !in existingApps }
            added = toAdd.size
            if (toAdd.isEmpty()) current else current + toAdd.map { k ->
                val locked = k in lockedKeys || k.value.substringBefore('/').substringBefore("#u") in lockedPkgs
                StartTile(id = newId(), kind = TileKind.App(k), span = span, foldGroup = foldGroup, biometricLocked = locked)
            }
        }
        return added
    }

    suspend fun createFolderWithApps(
        posture: ScreenPosture,
        name: String,
        appKeys: List<AppKey>,
        span: TileSpan = TileSpan.MEDIUM,
        foldGroup: Int = 0,
    ): String {
        val clean = sanitizePersistedField(name, 48).ifEmpty { "folder" }
        val folderId = newId()
        val children = appKeys.distinct().take(MAX_FOLDER_CHILDREN).map {
            FolderChild(id = newId(), appKey = it, span = TileSpan.MEDIUM)
        }
        mutate(posture) { current ->
            current + StartTile(
                id = folderId,
                kind = TileKind.LiveFolder(clean, children),
                span = span,
                foldGroup = foldGroup,
            )
        }
        return folderId
    }

    suspend fun addAppsToFolder(posture: ScreenPosture, folderTileId: String, appKeys: List<AppKey>) {
        if (appKeys.isEmpty()) return
        mutate(posture) { current ->
            current.map { t ->
                if (t.id == folderTileId && t.kind is TileKind.LiveFolder) {
                    val existing = t.kind.children.mapTo(HashSet()) { it.appKey }
                    val extras = appKeys.distinct()
                        .filter { it !in existing }
                        .take((MAX_FOLDER_CHILDREN - t.kind.children.size).coerceAtLeast(0))
                        .map { FolderChild(id = newId(), appKey = it, span = TileSpan.MEDIUM) }
                    if (extras.isEmpty()) t else t.copy(kind = t.kind.copy(children = t.kind.children + extras))
                } else {
                    t
                }
            }
        }
    }

    suspend fun wrapTileInFolder(posture: ScreenPosture, tileId: String, folderName: String = "folder"): String? {
        val clean = sanitizePersistedField(folderName, 48).ifEmpty { "folder" }
        var folderId: String? = null
        mutate(posture) { current ->
            current.map { t ->
                if (t.id == tileId && t.kind is TileKind.App) {
                    folderId = t.id
                    t.copy(
                        kind = TileKind.LiveFolder(
                            name = clean,
                            children = listOf(FolderChild(id = newId(), appKey = t.kind.appKey, span = TileSpan.MEDIUM, iconStyle = t.iconStyle)),
                        ),
                        span = if (t.span == TileSpan.SMALL) TileSpan.MEDIUM else t.span,
                    )
                } else {
                    t
                }
            }
        }
        return folderId
    }

    suspend fun setSpan(posture: ScreenPosture, tileId: String, span: TileSpan) {
        mutate(posture) { current ->
            current.map { t ->
                if (t.id != tileId) t else t.copy(span = span, preferredCol = -1)
            }
        }
    }

    /** Precision move: delta = -1 (earlier), +1 (later), Int.MIN_VALUE (very top), Int.MAX_VALUE (very bottom). */
    suspend fun moveTile(posture: ScreenPosture, tileId: String, delta: Int, scopeFoldGroup: Int? = null) {
        mutate(posture) { current ->
            val indices = current.indices.filter { scopeFoldGroup == null || current[it].foldGroup == scopeFoldGroup }
            val posInSubset = indices.indexOfFirst { current[it].id == tileId }
            if (posInSubset < 0 || indices.size <= 1) return@mutate current
            val targetPosInSubset = when (delta) {
                Int.MIN_VALUE -> 0
                Int.MAX_VALUE -> indices.lastIndex
                else -> (posInSubset + delta).coerceIn(0, indices.lastIndex)
            }
            if (targetPosInSubset == posInSubset) return@mutate current
            val subset = indices.map { current[it] }.toMutableList()
            val moved = subset.removeAt(posInSubset).copy(preferredCol = -1)
            subset.add(targetPosInSubset, moved)
            val result = current.toMutableList()
            indices.forEachIndexed { i, globalIdx -> result[globalIdx] = subset[i] }
            result
        }
    }

    suspend fun setCustomLabel(posture: ScreenPosture, tileId: String, label: String?) {
        val clean = label?.let { sanitizePersistedField(it, 48) }?.ifEmpty { null }
        mutate(posture) { current ->
            current.map { t -> if (t.id == tileId) t.copy(customLabel = clean) else t }
        }
    }

    suspend fun toggleShowLabel(posture: ScreenPosture, tileId: String) {
        mutate(posture) { current ->
            current.map { t -> if (t.id == tileId) t.copy(showLabel = !t.showLabel) else t }
        }
    }

    suspend fun setCustomAlpha(posture: ScreenPosture, tileId: String, alpha: Float?) {
        val clamped = alpha?.coerceIn(0f, 1f)
        mutate(posture) { current ->
            current.map { t -> if (t.id == tileId) t.copy(customAlpha = clamped) else t }
        }
    }

    suspend fun setTileImageVersion(posture: ScreenPosture, tileId: String, clear: Boolean = false) {
        mutate(posture) { current ->
            current.map { t ->
                if (t.id != tileId) t else t.copy(customImageVersion = if (clear) 0 else t.customImageVersion + 1)
            }
        }
    }

    suspend fun moveFolderChild(posture: ScreenPosture, folderTileId: String, childId: String, delta: Int) {
        mutate(posture) { current ->
            current.map { t ->
                if (t.id == folderTileId && t.kind is TileKind.LiveFolder) {
                    val kids = t.kind.children.toMutableList()
                    val idx = kids.indexOfFirst { it.id == childId }
                    if (idx < 0 || kids.size <= 1) return@map t
                    val nextIdx = (idx + delta).coerceIn(0, kids.lastIndex)
                    if (nextIdx == idx) return@map t
                    val item = kids.removeAt(idx)
                    kids.add(nextIdx, item)
                    t.copy(kind = t.kind.copy(children = kids))
                } else {
                    t
                }
            }
        }
    }

    /** Dissolves a Live Folder, unpacking all of its apps right back onto Start in place. */
    suspend fun dissolveFolder(posture: ScreenPosture, folderTileId: String) {
        mutate(posture) { current ->
            val out = ArrayList<StartTile>(current.size + 6)
            for (t in current) {
                if (t.id == folderTileId && t.kind is TileKind.LiveFolder) {
                    for (child in t.kind.children) {
                        out += StartTile(
                            id = newId(),
                            kind = TileKind.App(child.appKey),
                            span = child.span,
                            iconStyle = child.iconStyle,
                            biometricLocked = t.biometricLocked,
                            focusTag = t.focusTag,
                            foldGroup = t.foldGroup,
                        )
                    }
                } else {
                    out += t
                }
            }
            out
        }
    }

    suspend fun duplicateTileToOtherPosture(fromPosture: ScreenPosture, tileId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val sourceList = if (fromPosture == ScreenPosture.UNFOLDED_INNER) _innerTiles.value else _coverTiles.value
            val tile = sourceList.firstOrNull { it.id == tileId } ?: return@withLock false
            if (tile.kind is TileKind.Widget) return@withLock false
            val targetPosture = if (fromPosture == ScreenPosture.UNFOLDED_INNER) ScreenPosture.COVER_OR_PHONE else ScreenPosture.UNFOLDED_INNER
            val flow = if (targetPosture == ScreenPosture.UNFOLDED_INNER) _innerTiles else _coverTiles
            val file = if (targetPosture == ScreenPosture.UNFOLDED_INNER) innerFile else coverFile
            val copiedId = newId()
            var copiedImgVer = 0
            if (tile.customImageVersion > 0) {
                val srcArt = File(filesDir, "phone/tile_art/${tile.id}.jpg")
                val dstArt = File(filesDir, "phone/tile_art/$copiedId.jpg")
                if (srcArt.exists()) {
                    runCatching {
                        dstArt.parentFile?.mkdirs()
                        srcArt.copyTo(dstArt, overwrite = true)
                        copiedImgVer = 1
                    }
                }
            }
            pushUndoLocked()
            val next = flow.value + tile.copy(id = copiedId, preferredCol = -1, foldGroup = 0, customImageVersion = copiedImgVer)
            flow.value = next
            AtomicFiles.writeAtomic(file, encodeTiles(next))
            true
        }
    }

    suspend fun saveSnapshot(name: String, prefsJson: String = ""): LayoutSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock {
            val clean = sanitizePersistedField(name, 40).ifEmpty { "Layout ${_snapshots.value.size + 1}" }
            val coverFiltered = _coverTiles.value.filterNot { it.kind is TileKind.Widget }
            val innerFiltered = _innerTiles.value.filterNot { it.kind is TileKind.Widget }
            val snap = LayoutSnapshot(
                id = newId(),
                name = clean,
                savedAtMs = System.currentTimeMillis(),
                coverCount = coverFiltered.size,
                innerCount = innerFiltered.size,
                coverJson = encodeTiles(coverFiltered),
                innerJson = encodeTiles(innerFiltered),
                prefsJson = prefsJson,
                hiddenApps = _hiddenApps.value.map { it.value },
            )
            val next = (listOf(snap) + _snapshots.value).take(MAX_SNAPSHOTS)
            _snapshots.value = next
            AtomicFiles.writeAtomic(snapshotsFile, encodeSnapshots(next))
            snap
        }
    }

    suspend fun restoreSnapshot(
        snapshotId: String,
        onWidgetRemoved: (Int) -> Unit = {},
        onRestorePrefs: (suspend (String) -> Unit)? = null,
    ): Boolean {
        val snap = withContext(Dispatchers.IO) {
            mutex.withLock {
                val found = _snapshots.value.firstOrNull { it.id == snapshotId } ?: return@withLock null
                val coverDecoded = decodeTiles(found.coverJson, regenerateIds = true)
                val innerDecoded = decodeTiles(found.innerJson, regenerateIds = true)
                pushUndoLocked()
                if (coverDecoded.isNotEmpty()) {
                    _coverTiles.value.forEach { t -> (t.kind as? TileKind.Widget)?.let { pendingDeletedWidgets += it.appWidgetId } }
                    _coverTiles.value = coverDecoded
                    AtomicFiles.writeAtomic(coverFile, encodeTiles(coverDecoded))
                    coverExistsOnDisk = true
                }
                if (innerDecoded.isNotEmpty()) {
                    _innerTiles.value.forEach { t -> (t.kind as? TileKind.Widget)?.let { pendingDeletedWidgets += it.appWidgetId } }
                    _innerTiles.value = innerDecoded
                    AtomicFiles.writeAtomic(innerFile, encodeTiles(innerDecoded))
                    innerExistsOnDisk = true
                }
                val restoredHidden = found.hiddenApps.map(::AppKey).toSet()
                _hiddenApps.value = restoredHidden
                AtomicFiles.writeAtomic(hiddenFile, restoredHidden.joinToString("\n") { it.value })
                flushOrphanedResourcesLocked(onWidgetRemoved)
                found
            }
        } ?: return false
        if (snap.prefsJson.isNotEmpty() && onRestorePrefs != null) {
            onRestorePrefs(snap.prefsJson)
        }
        return true
    }

    suspend fun deleteSnapshot(snapshotId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val next = _snapshots.value.filterNot { it.id == snapshotId }
            _snapshots.value = next
            AtomicFiles.writeAtomic(snapshotsFile, encodeSnapshots(next))
        }
    }

    suspend fun toggleFoldGroup(tileId: String) {
        mutate(ScreenPosture.UNFOLDED_INNER) { current ->
            current.map { t -> if (t.id == tileId) t.copy(foldGroup = if (t.foldGroup == 0) 1 else 0, preferredCol = -1) else t }
        }
    }

    suspend fun toggleBiometricLock(posture: ScreenPosture, tileId: String) {
        mutate(posture) { current ->
            current.map { t -> if (t.id == tileId) t.copy(biometricLocked = !t.biometricLocked) else t }
        }
    }

    suspend fun cycleFocusTag(posture: ScreenPosture, tileId: String) {
        mutate(posture) { current ->
            current.map { t -> if (t.id == tileId) t.copy(focusTag = t.focusTag.next()) else t }
        }
    }

    suspend fun toggleWidgetMonochrome(posture: ScreenPosture, tileId: String) {
        mutate(posture) { current ->
            current.map { t -> if (t.id == tileId) t.copy(widgetMonochrome = !t.widgetMonochrome) else t }
        }
    }

    suspend fun unpin(posture: ScreenPosture, tileId: String, onWidgetRemoved: (Int) -> Unit = {}) {
        mutate(posture, onWidgetRemoved = onWidgetRemoved) { current ->
            val target = current.firstOrNull { it.id == tileId }
            if (target?.kind is TileKind.Widget) pendingDeletedWidgets += target.kind.appWidgetId
            current.filterNot { it.id == tileId }
        }
    }

    suspend fun cycleSpan(posture: ScreenPosture, tileId: String, allowLarge: Boolean) {
        mutate(posture) { current ->
            current.map { t ->
                if (t.id != tileId) t else t.copy(
                    span = t.span.nextCycle(allowLarge = allowLarge, isWidget = t.kind is TileKind.Widget),
                    preferredCol = -1,
                )
            }
        }
    }

    suspend fun toggleIconStyle(posture: ScreenPosture, tileId: String) {
        mutate(posture) { current ->
            current.map { t -> if (t.id == tileId) t.copy(iconStyle = t.iconStyle.next()) else t }
        }
    }

    suspend fun setTileAccent(posture: ScreenPosture, tileId: String, argb: Int?) {
        val clearAlpha = argb == null ||
            argb == StartTile.BRAND_COLOR_SENTINEL ||
            argb == StartTile.TRANSPARENT_GLASS_SENTINEL ||
            argb == StartTile.SURFACE_COLOR_SENTINEL
        mutate(posture) { current ->
            current.map { t ->
                if (t.id != tileId) t else t.copy(
                    customAccentArgb = argb,
                    customAlpha = if (clearAlpha) null else t.customAlpha,
                )
            }
        }
    }

    /**
     * Cycles a tile's backdrop style cleanly in Edit Mode when swiping left/right on the selected tile.
     * Returns the display label of the newly applied backdrop style.
     */
    suspend fun cycleTileBackdropStyle(
        posture: ScreenPosture,
        tileId: String,
        direction: Int,
        themeAccentArgb: Int,
    ): String? {
        var appliedLabel: String? = null
        mutate(posture) { current ->
            current.map { t ->
                if (t.id != tileId) return@map t
                val steps = buildList<Triple<Int?, Float?, String>> {
                    add(Triple(null, null, "Wallpaper / Default"))
                    add(Triple(themeAccentArgb, 1f, "Solid accent"))
                    if (t.kind is TileKind.App) {
                        add(Triple(StartTile.BRAND_COLOR_SENTINEL, null, "App brand color"))
                    }
                    add(Triple(StartTile.TRANSPARENT_GLASS_SENTINEL, null, "Frosted glass"))
                    add(Triple(StartTile.SURFACE_COLOR_SENTINEL, null, "Dark card"))
                }
                val curIdx = steps.indexOfFirst { (accent, alpha, _) ->
                    t.customAccentArgb == accent && (alpha == null || t.customAlpha == alpha)
                }.let { if (it >= 0) it else 0 }
                val step = if (direction >= 0) 1 else -1
                val nextIdx = (curIdx + step + steps.size) % steps.size
                val (nextAccent, nextAlpha, label) = steps[nextIdx]
                appliedLabel = label
                t.copy(customAccentArgb = nextAccent, customAlpha = nextAlpha)
            }
        }
        return appliedLabel
    }

    suspend fun toggleTileLive(posture: ScreenPosture, tileId: String) {
        mutate(posture) { current ->
            current.map { t -> if (t.id == tileId) t.copy(liveEnabled = !t.liveEnabled) else t }
        }
    }

    suspend fun reorderByDrop(
        posture: ScreenPosture,
        tileId: String,
        targetCol: Int,
        targetRow: Int,
        columns: Int,
        allowLarge: Boolean,
        scopeFoldGroup: Int? = null,
    ) {
        mutate(posture) { current ->
            if (scopeFoldGroup == null) {
                GridPacker.reorderByGridDrop(current, tileId, targetCol, targetRow, columns, allowLarge)
            } else {
                val subset = current.filter { it.foldGroup == scopeFoldGroup }
                if (subset.none { it.id == tileId }) return@mutate current
                val reorderedSubset = GridPacker.reorderByGridDrop(subset, tileId, targetCol, targetRow, columns, allowLarge)
                val iter = reorderedSubset.iterator()
                current.map { t -> if (t.foldGroup == scopeFoldGroup && iter.hasNext()) iter.next() else t }
            }
        }
    }

    suspend fun mergeIntoFolder(posture: ScreenPosture, sourceTileId: String, targetTileId: String): String? {
        if (sourceTileId == targetTileId) return null
        var resultingFolderId: String? = null
        mutate(posture) { current ->
            val src = current.firstOrNull { it.id == sourceTileId } ?: return@mutate current
            val dst = current.firstOrNull { it.id == targetTileId } ?: return@mutate current
            // Security: never allow dragging a biometrically locked tile into an unlocked target (or vice versa) to strip lock state!
            if (src.biometricLocked && !dst.biometricLocked) return@mutate current
            val srcApp = (src.kind as? TileKind.App)?.appKey ?: return@mutate current
            when (val dstKind = dst.kind) {
                is TileKind.LiveFolder -> {
                    val updatedChildren = if (dstKind.children.any { it.appKey == srcApp }) {
                        dstKind.children
                    } else {
                        dstKind.children + FolderChild(id = newId(), appKey = srcApp, span = TileSpan.MEDIUM, iconStyle = src.iconStyle)
                    }
                    resultingFolderId = dst.id
                    current.filterNot { it.id == sourceTileId }.map { t ->
                        if (t.id == targetTileId) t.copy(kind = dstKind.copy(children = updatedChildren)) else t
                    }
                }
                is TileKind.App -> {
                    val folderId = dst.id
                    resultingFolderId = folderId
                    val folder = TileKind.LiveFolder(
                        name = "folder",
                        children = listOf(
                            FolderChild(id = newId(), appKey = dstKind.appKey, span = TileSpan.MEDIUM, iconStyle = dst.iconStyle),
                            FolderChild(id = newId(), appKey = srcApp, span = TileSpan.MEDIUM, iconStyle = src.iconStyle),
                        ),
                    )
                    current.filterNot { it.id == sourceTileId }.map { t ->
                        if (t.id == targetTileId) t.copy(
                            kind = folder,
                            span = if (t.span == TileSpan.SMALL) TileSpan.MEDIUM else t.span,
                            biometricLocked = dst.biometricLocked || src.biometricLocked,
                        ) else t
                    }
                }
                else -> current
            }
        }
        return resultingFolderId
    }

    suspend fun renameFolder(posture: ScreenPosture, folderTileId: String, newName: String) {
        val clean = sanitizePersistedField(newName, 48).ifEmpty { "folder" }
        mutate(posture) { current ->
            current.map { t ->
                if (t.id == folderTileId && t.kind is TileKind.LiveFolder) {
                    t.copy(kind = t.kind.copy(name = clean))
                } else {
                    t
                }
            }
        }
    }

    suspend fun cycleFolderChildSpan(posture: ScreenPosture, folderTileId: String, childId: String) {
        mutate(posture) { current ->
            current.map { t ->
                if (t.id == folderTileId && t.kind is TileKind.LiveFolder) {
                    val kids = t.kind.children.map { c ->
                        if (c.id == childId) c.copy(span = c.span.nextCycle(allowLarge = false)) else c
                    }
                    t.copy(kind = t.kind.copy(children = kids))
                } else {
                    t
                }
            }
        }
    }

    suspend fun unpinOrExtractFolderChild(posture: ScreenPosture, folderTileId: String, childId: String, moveToStart: Boolean) {
        mutate(posture) { current ->
            val out = ArrayList<StartTile>(current.size + 1)
            for (t in current) {
                if (t.id == folderTileId && t.kind is TileKind.LiveFolder) {
                    val targetChild = t.kind.children.firstOrNull { it.id == childId }
                    val remaining = t.kind.children.filterNot { it.id == childId }
                    if (remaining.isNotEmpty()) {
                        out += t.copy(kind = t.kind.copy(children = remaining))
                    }
                    if (moveToStart && targetChild != null) {
                        out += StartTile(
                            id = newId(),
                            kind = TileKind.App(targetChild.appKey),
                            span = targetChild.span,
                            iconStyle = targetChild.iconStyle,
                            biometricLocked = t.biometricLocked,
                            foldGroup = t.foldGroup,
                        )
                    }
                } else {
                    out += t
                }
            }
            out
        }
    }

    suspend fun copyCoverToInner() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val copied = _coverTiles.value
                    .filterNot { it.kind is TileKind.Widget }
                    .mapIndexed { idx, t -> t.copy(id = newId(), preferredCol = -1, foldGroup = if (idx < 9) 0 else 1) }
                _innerTiles.value = copied
                AtomicFiles.writeAtomic(innerFile, encodeTiles(copied))
                innerExistsOnDisk = true
            }
        }
    }

    suspend fun copyInnerToCover() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val copied = _innerTiles.value
                    .filterNot { it.kind is TileKind.Widget }
                    .map { it.copy(id = newId(), preferredCol = -1, foldGroup = 0) }
                _coverTiles.value = copied
                AtomicFiles.writeAtomic(coverFile, encodeTiles(copied))
                coverExistsOnDisk = true
            }
        }
    }

    suspend fun replaceBothLayouts(
        cover: List<StartTile>,
        inner: List<StartTile>,
        onWidgetRemoved: (Int) -> Unit = {},
    ) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (cover.isNotEmpty()) {
                    _coverTiles.value.forEach { t -> (t.kind as? TileKind.Widget)?.let { onWidgetRemoved(it.appWidgetId) } }
                    _coverTiles.value = cover
                    AtomicFiles.writeAtomic(coverFile, encodeTiles(cover))
                    coverExistsOnDisk = true
                }
                if (inner.isNotEmpty()) {
                    _innerTiles.value.forEach { t -> (t.kind as? TileKind.Widget)?.let { onWidgetRemoved(it.appWidgetId) } }
                    _innerTiles.value = inner
                    AtomicFiles.writeAtomic(innerFile, encodeTiles(inner))
                    innerExistsOnDisk = true
                }
            }
        }
    }

    suspend fun resetToDefaultStartLayout(
        posture: ScreenPosture,
        installedApps: List<AppEntry>,
        onWidgetRemoved: (Int) -> Unit = {},
    ) {
        val fresh = buildStarterLayout(installedApps, wideInner = posture == ScreenPosture.UNFOLDED_INNER)
        mutate(posture) { current ->
            current.forEach { t -> (t.kind as? TileKind.Widget)?.let { onWidgetRemoved(it.appWidgetId) } }
            fresh
        }
    }

    suspend fun setAppHidden(key: AppKey, hidden: Boolean) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val next = if (hidden) _hiddenApps.value + key else _hiddenApps.value - key
                _hiddenApps.value = next
                AtomicFiles.writeAtomic(hiddenFile, next.joinToString("\n") { it.value })
            }
        }
    }

    suspend fun exportBackupJson(prefsJson: String = ""): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val root = JSONObject()
                .put("schema", 3)
                .put("cover", JSONArray(encodeTiles(_coverTiles.value)))
                .put("inner", JSONArray(encodeTiles(_innerTiles.value)))
                .put("hidden", JSONArray(_hiddenApps.value.map { it.value }))
            if (prefsJson.isNotEmpty()) {
                runCatching { root.put("prefs", JSONObject(prefsJson)) }
            }
            root.toString()
        }
    }

    suspend fun importBackupJson(
        rawJson: String,
        onWidgetRemoved: (Int) -> Unit = {},
        onRestorePrefs: (suspend (String) -> Unit)? = null,
    ): Boolean {
        if (rawJson.length > MAX_JSON_BYTES) return false
        var extractedPrefsJson: String? = null
        val restored = withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val root = JSONObject(rawJson)
                    val coverArr = root.optJSONArray("cover")?.toString()
                    val innerArr = root.optJSONArray("inner")?.toString()
                    if (coverArr == null && innerArr == null) return@withLock false
                    var restoredAny = false
                    if (coverArr != null) {
                        val decoded = decodeTiles(coverArr, regenerateIds = true).filterNot { it.kind is TileKind.Widget }
                        if (decoded.isNotEmpty()) {
                            _coverTiles.value.forEach { t -> (t.kind as? TileKind.Widget)?.let { onWidgetRemoved(it.appWidgetId) } }
                            _coverTiles.value = decoded
                            AtomicFiles.writeAtomic(coverFile, encodeTiles(decoded))
                            coverExistsOnDisk = true
                            restoredAny = true
                        }
                    }
                    if (innerArr != null) {
                        val decoded = decodeTiles(innerArr, regenerateIds = true).filterNot { it.kind is TileKind.Widget }
                        if (decoded.isNotEmpty()) {
                            _innerTiles.value.forEach { t -> (t.kind as? TileKind.Widget)?.let { onWidgetRemoved(it.appWidgetId) } }
                            _innerTiles.value = decoded
                            AtomicFiles.writeAtomic(innerFile, encodeTiles(decoded))
                            innerExistsOnDisk = true
                            restoredAny = true
                        }
                    }
                    val hiddenArr = root.optJSONArray("hidden")
                    if (hiddenArr != null) {
                        val nextHidden = HashSet<AppKey>()
                        for (i in 0 until minOf(hiddenArr.length(), 256)) {
                            val k = sanitizePersistedField(hiddenArr.optString(i), 200)
                            if (k.isNotEmpty()) nextHidden += AppKey(k)
                        }
                        _hiddenApps.value = nextHidden
                        AtomicFiles.writeAtomic(hiddenFile, nextHidden.joinToString("\n") { it.value })
                    }
                    extractedPrefsJson = root.optJSONObject("prefs")?.toString()
                    if (restoredAny) clearUndoLocked(onWidgetRemoved)
                    restoredAny
                } catch (_: Exception) {
                    false
                }
            }
        }
        val pj = extractedPrefsJson
        if (restored && !pj.isNullOrEmpty() && onRestorePrefs != null) {
            onRestorePrefs(pj)
        }
        return restored
    }

    companion object {
        const val MAX_JSON_BYTES = 512 * 1024
        private const val MAX_SNAPSHOTS_BYTES = 4 * 1024 * 1024
        private const val MAX_TILES_PER_LAYOUT = 256
        private const val MAX_FOLDER_CHILDREN = 64
        private const val MAX_UNDO_DEPTH = 15
        private const val MAX_SNAPSHOTS = 12
        private val VALID_PKG_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$""")

        /** Strictly validates and normalizes a WebBookmark URL (lowercase http/https, non-blank host, no userInfo/control chars). */
        fun normalizeBookmarkUrl(raw: String, autoPrefixHttps: Boolean = false): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > 512) return null
            if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
            val candidate = when {
                trimmed.startsWith("https://", ignoreCase = true) -> "https://" + trimmed.substring(8)
                trimmed.startsWith("http://", ignoreCase = true) -> "http://" + trimmed.substring(7)
                autoPrefixHttps && !trimmed.contains("://") && !trimmed.contains(':') && trimmed.contains('.') -> "https://$trimmed"
                else -> return null
            }
            return runCatching {
                val uri = URI(candidate)
                val scheme = uri.scheme?.lowercase()
                val host = uri.host
                if ((scheme != "http" && scheme != "https") || host.isNullOrBlank() || !uri.userInfo.isNullOrEmpty()) {
                    null
                } else {
                    uri.toASCIIString().take(512)
                }
            }.getOrNull()
        }

        fun encodeSnapshots(list: List<LayoutSnapshot>): String {
            val arr = JSONArray()
            for (s in list) {
                arr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("name", s.name)
                        .put("savedAtMs", s.savedAtMs)
                        .put("coverCount", s.coverCount)
                        .put("innerCount", s.innerCount)
                        .put("coverJson", s.coverJson)
                        .put("innerJson", s.innerJson)
                        .put("prefsJson", s.prefsJson)
                        .put("hiddenApps", JSONArray(s.hiddenApps)),
                )
            }
            return arr.toString()
        }

        fun decodeSnapshots(raw: String): List<LayoutSnapshot> = try {
            val arr = JSONArray(raw)
            val out = ArrayList<LayoutSnapshot>(minOf(arr.length(), MAX_SNAPSHOTS))
            for (i in 0 until minOf(arr.length(), MAX_SNAPSHOTS)) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifEmpty { newId() }
                val name = sanitizePersistedField(o.optString("name"), 40).ifEmpty { "Saved Layout" }
                val coverJson = o.optString("coverJson")
                val innerJson = o.optString("innerJson")
                if (coverJson.isEmpty() && innerJson.isEmpty()) continue
                val hiddenArr = o.optJSONArray("hiddenApps")
                val hiddenList = buildList {
                    if (hiddenArr != null) {
                        for (j in 0 until minOf(hiddenArr.length(), 256)) {
                            val k = sanitizePersistedField(hiddenArr.optString(j), 200)
                            if (k.isNotEmpty()) add(k)
                        }
                    }
                }
                out += LayoutSnapshot(
                    id = id,
                    name = name,
                    savedAtMs = o.optLong("savedAtMs", 0L),
                    coverCount = o.optInt("coverCount", 0),
                    innerCount = o.optInt("innerCount", 0),
                    coverJson = coverJson,
                    innerJson = innerJson,
                    prefsJson = o.optString("prefsJson"),
                    hiddenApps = hiddenList,
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }

        fun newId(): String = UUID.randomUUID().toString().substring(0, 12)

        /** Collects all biometrically locked `AppKey`s across BOTH postures (App tiles, App Pairs, and Live Folders). */
        fun lockedAppKeysFor(cover: List<StartTile>, inner: List<StartTile>): Set<AppKey> {
            val out = HashSet<AppKey>()
            fun collect(list: List<StartTile>) {
                for (t in list) {
                    if (!t.biometricLocked) continue
                    when (val k = t.kind) {
                        is TileKind.App -> out += k.appKey
                        is TileKind.AppPair -> {
                            out += k.primaryKey
                            out += k.secondaryKey
                        }
                        is TileKind.LiveFolder -> k.children.forEach { out += it.appKey }
                        else -> Unit
                    }
                }
            }
            collect(cover)
            collect(inner)
            return out
        }

        fun lockedPackagesFor(cover: List<StartTile>, inner: List<StartTile>): Set<String> {
            val out = lockedAppKeysFor(cover, inner).mapTo(HashSet()) { key ->
                key.value.substringBefore('/').substringBefore("#u")
            }
            for (t in cover) {
                if (t.biometricLocked && t.kind is TileKind.AppShortcut) out += t.kind.packageName
            }
            for (t in inner) {
                if (t.biometricLocked && t.kind is TileKind.AppShortcut) out += t.kind.packageName
            }
            return out
        }

        /** Filters visible Start tiles according to the active Focus Profile AND the Master + Per-Feature AI Kill-Switches! */
        fun filterVisibleTiles(
            tiles: List<StartTile>,
            activeFocus: FocusProfile,
            aiEnabled: Boolean,
            briefingEnabled: Boolean = true,
            nextUpEnabled: Boolean = true,
            assistantEnabled: Boolean = true,
        ): List<StartTile> = tiles.filter { t ->
            if (!aiEnabled && (t.kind == TileKind.DailyBriefing || t.kind == TileKind.ContextualNextUp)) {
                return@filter false
            }
            if (!briefingEnabled && t.kind == TileKind.DailyBriefing) return@filter false
            if (!nextUpEnabled && t.kind == TileKind.ContextualNextUp) return@filter false
            if ((!aiEnabled || !assistantEnabled) && t.kind is TileKind.QuickAction && t.kind.action == QuickActionType.AI_ASSISTANT) {
                return@filter false
            }
            when (activeFocus) {
                FocusProfile.DEFAULT -> true
                FocusProfile.WORK -> t.focusTag != TileFocusTag.PERSONAL
                FocusProfile.QUIET_NIGHT -> t.focusTag != TileFocusTag.WORK || t.kind == TileKind.FocusToggle
            }
        }

        fun encodeTiles(tiles: List<StartTile>): String {
            val arr = JSONArray()
            for (t in tiles) {
                val obj = JSONObject()
                obj.put("id", t.id)
                obj.put("span", t.span.code)
                obj.put("iconStyle", t.iconStyle.code)
                if (t.customAccentArgb != null) obj.put("accent", t.customAccentArgb)
                obj.put("live", t.liveEnabled)
                if (t.preferredCol >= 0) obj.put("col", t.preferredCol)
                if (t.foldGroup != 0) obj.put("foldGroup", t.foldGroup)
                if (t.biometricLocked) obj.put("locked", true)
                if (t.focusTag != TileFocusTag.ALWAYS) obj.put("focusTag", t.focusTag.code)
                if (t.widgetMonochrome) obj.put("widgetMono", true)
                if (!t.customLabel.isNullOrEmpty()) obj.put("customLabel", t.customLabel)
                if (!t.showLabel) obj.put("showLabel", false)
                if (t.customAlpha != null) obj.put("customAlpha", t.customAlpha.toDouble())
                if (t.customImageVersion > 0) obj.put("imgVer", t.customImageVersion)
                when (val k = t.kind) {
                    is TileKind.App -> {
                        obj.put("type", "app")
                        obj.put("appKey", k.appKey.value)
                    }
                    is TileKind.AppPair -> {
                        obj.put("type", "pair")
                        obj.put("primaryKey", k.primaryKey.value)
                        obj.put("secondaryKey", k.secondaryKey.value)
                        obj.put("label", k.label)
                    }
                    is TileKind.LiveFolder -> {
                        obj.put("type", "folder")
                        obj.put("name", k.name)
                        val kids = JSONArray()
                        for (c in k.children) {
                            kids.put(
                                JSONObject()
                                    .put("id", c.id)
                                    .put("appKey", c.appKey.value)
                                    .put("span", c.span.code)
                                    .put("iconStyle", c.iconStyle.code),
                            )
                        }
                        obj.put("children", kids)
                    }
                    TileKind.PeopleHub -> obj.put("type", "people")
                    TileKind.Photos -> obj.put("type", "photos")
                    TileKind.Music -> obj.put("type", "music")
                    TileKind.Calendar -> obj.put("type", "calendar")
                    TileKind.Weather -> obj.put("type", "weather")
                    TileKind.ClockBattery -> obj.put("type", "clock")
                    TileKind.ScreenTime -> obj.put("type", "screentime")
                    TileKind.FocusToggle -> obj.put("type", "focus")
                    TileKind.DailyBriefing -> obj.put("type", "briefing")
                    TileKind.ContextualNextUp -> obj.put("type", "nextup")
                    is TileKind.QuickAction -> {
                        obj.put("type", "quick")
                        obj.put("action", k.action.id)
                    }
                    is TileKind.Widget -> {
                        obj.put("type", "widget")
                        obj.put("widgetId", k.appWidgetId)
                        obj.put("provider", k.providerComponent)
                        obj.put("label", k.label)
                    }
                    is TileKind.InstallPlaceholder -> {
                        obj.put("type", "ghost")
                        obj.put("pkg", k.packageName)
                        obj.put("label", k.label)
                    }
                    is TileKind.WebBookmark -> {
                        obj.put("type", "web")
                        obj.put("title", k.title)
                        obj.put("url", k.url)
                    }
                    is TileKind.DirectContact -> {
                        obj.put("type", "contact")
                        obj.put("name", k.name)
                        obj.put("phone", k.phoneNumber)
                    }
                    is TileKind.AppShortcut -> {
                        obj.put("type", "shortcut")
                        obj.put("pkg", k.packageName)
                        obj.put("shortcutId", k.shortcutId)
                        obj.put("label", k.label)
                    }
                    is TileKind.SectionHeader -> {
                        obj.put("type", "section")
                        obj.put("title", k.title)
                    }
                    TileKind.SwitchToHandheld -> obj.put("type", "switch_handheld")
                    TileKind.LiveActivity -> obj.put("type", "live_activity")
                }
                arr.put(obj)
            }
            return arr.toString()
        }

        fun decodeTiles(json: String, regenerateIds: Boolean = false): List<StartTile> = try {
            val arr = JSONArray(json)
            val limit = minOf(arr.length(), MAX_TILES_PER_LAYOUT)
            val seenIds = HashSet<String>(limit)
            val out = ArrayList<StartTile>(limit)
            for (i in 0 until limit) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawId = if (regenerateIds) "" else obj.optString("id")
                val id = if (rawId.isNotEmpty() && seenIds.add(rawId)) rawId else newId().also { seenIds.add(it) }
                val span = TileSpan.fromCode(obj.optString("span", "2x2"))
                val iconStyle = TileIconStyle.fromCode(obj.optString("iconStyle", "glyph"))
                val accent = if (obj.opt("accent") is Number) obj.optInt("accent") else null
                val live = obj.optBoolean("live", true)
                val col = obj.optInt("col", -1)
                val foldGroup = obj.optInt("foldGroup", 0).coerceIn(0, 1)
                val locked = obj.optBoolean("locked", false)
                val focusTag = TileFocusTag.fromCode(obj.optString("focusTag", "always"))
                val widgetMono = obj.optBoolean("widgetMono", false)
                val customLabel = if (obj.has("customLabel")) sanitizePersistedField(obj.optString("customLabel"), 48).ifEmpty { null } else null
                val showLabel = obj.optBoolean("showLabel", true)
                val customAlpha = if (obj.has("customAlpha")) {
                    val d = obj.optDouble("customAlpha", Double.NaN)
                    if (d.isFinite()) d.toFloat().coerceIn(0f, 1f) else null
                } else {
                    null
                }
                val imgVer = if (regenerateIds) 0 else obj.optInt("imgVer", 0).coerceAtLeast(0)

                val kind: TileKind = when (obj.optString("type")) {
                    "app" -> {
                        val key = sanitizePersistedField(obj.optString("appKey"), 200)
                        if (key.isEmpty()) continue
                        TileKind.App(AppKey(key))
                    }
                    "pair" -> {
                        val pk = sanitizePersistedField(obj.optString("primaryKey"), 200)
                        val sk = sanitizePersistedField(obj.optString("secondaryKey"), 200)
                        if (pk.isEmpty() || sk.isEmpty()) continue
                        TileKind.AppPair(AppKey(pk), AppKey(sk), sanitizePersistedField(obj.optString("label", "App Pair"), 36))
                    }
                    "folder" -> {
                        val name = sanitizePersistedField(obj.optString("name", "folder"), 48).ifEmpty { "folder" }
                        val kidsJson = obj.optJSONArray("children") ?: JSONArray()
                        val kidLimit = minOf(kidsJson.length(), MAX_FOLDER_CHILDREN)
                        val seenKidIds = HashSet<String>(kidLimit)
                        val kids = ArrayList<FolderChild>(kidLimit)
                        for (j in 0 until kidLimit) {
                            val ko = kidsJson.optJSONObject(j) ?: continue
                            val ak = sanitizePersistedField(ko.optString("appKey"), 200)
                            if (ak.isEmpty()) continue
                            val rawKidId = if (regenerateIds) "" else ko.optString("id")
                            val kidId = if (rawKidId.isNotEmpty() && seenKidIds.add(rawKidId)) rawKidId else newId().also { seenKidIds.add(it) }
                            kids += FolderChild(
                                id = kidId,
                                appKey = AppKey(ak),
                                span = TileSpan.fromCode(ko.optString("span", "2x2")),
                                iconStyle = TileIconStyle.fromCode(ko.optString("iconStyle", "glyph")),
                            )
                        }
                        TileKind.LiveFolder(name, kids)
                    }
                    "people" -> TileKind.PeopleHub
                    "photos" -> TileKind.Photos
                    "music" -> TileKind.Music
                    "calendar" -> TileKind.Calendar
                    "weather" -> TileKind.Weather
                    "clock" -> TileKind.ClockBattery
                    "screentime" -> TileKind.ScreenTime
                    "focus" -> TileKind.FocusToggle
                    "briefing" -> TileKind.DailyBriefing
                    "nextup" -> TileKind.ContextualNextUp
                    "quick" -> TileKind.QuickAction(QuickActionType.fromId(obj.optString("action", "wifi")))
                    "widget" -> {
                        val wid = obj.optInt("widgetId", -1)
                        if (wid < 0) continue
                        TileKind.Widget(
                            appWidgetId = wid,
                            providerComponent = sanitizePersistedField(obj.optString("provider"), 200),
                            label = sanitizePersistedField(obj.optString("label", "Widget"), 48),
                        )
                    }
                    "ghost" -> {
                        val pkg = obj.optString("pkg").trim()
                        if (!VALID_PKG_REGEX.matches(pkg)) continue
                        TileKind.InstallPlaceholder(pkg, sanitizePersistedField(obj.optString("label", pkg), 40))
                    }
                    "web" -> {
                        val validUrl = normalizeBookmarkUrl(obj.optString("url")) ?: continue
                        val title = sanitizePersistedField(obj.optString("title", "Bookmark"), 48).ifEmpty { "Bookmark" }
                        TileKind.WebBookmark(title, validUrl)
                    }
                    "contact" -> {
                        val phone = obj.optString("phone").filter { it.isDigit() || it in setOf('+', '-', ' ', '(', ')') }.take(32)
                        if (phone.isEmpty()) continue
                        val name = sanitizePersistedField(obj.optString("name", phone), 48).ifEmpty { phone }
                        TileKind.DirectContact(name, phone)
                    }
                    "shortcut" -> {
                        val pkg = obj.optString("pkg").trim()
                        val sid = sanitizePersistedField(obj.optString("shortcutId"), 128)
                        if (!VALID_PKG_REGEX.matches(pkg) || sid.isEmpty()) continue
                        val lbl = sanitizePersistedField(obj.optString("label", "Shortcut"), 48).ifEmpty { "Shortcut" }
                        TileKind.AppShortcut(pkg, sid, lbl)
                    }
                    "section" -> {
                        val title = sanitizePersistedField(obj.optString("title", "section"), 40).ifEmpty { "section" }
                        TileKind.SectionHeader(title)
                    }
                    "switch_handheld" -> TileKind.SwitchToHandheld
                    "live_activity" -> TileKind.LiveActivity
                    else -> continue
                }
                out += StartTile(
                    id = id,
                    kind = kind,
                    span = span,
                    iconStyle = iconStyle,
                    customAccentArgb = accent,
                    liveEnabled = live,
                    preferredCol = col,
                    foldGroup = foldGroup,
                    biometricLocked = locked,
                    focusTag = focusTag,
                    widgetMonochrome = widgetMono,
                    customLabel = customLabel,
                    showLabel = showLabel,
                    customAlpha = customAlpha,
                    customImageVersion = imgVer,
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }

        fun buildStarterLayout(apps: List<AppEntry>, wideInner: Boolean): List<StartTile> {
            val used = HashSet<AppKey>()
            fun pickApp(vararg keywords: String): AppEntry? {
                val match = apps.firstOrNull { entry ->
                    entry.key !in used && keywords.any { kw ->
                        entry.packageName.contains(kw, ignoreCase = true) ||
                            entry.label.equals(kw, ignoreCase = true) ||
                            entry.label.contains(kw, ignoreCase = true)
                    }
                }
                if (match != null) used += match.key
                return match
            }

            val phone = pickApp("dialer", "telecom", "contacts", "phone")
            val messages = pickApp("messaging", "mms", "messages", "whatsapp", "telegram")
            val browser = pickApp("chrome", "sbrowser", "firefox", "brave", "browser", "edge")
            val camera = pickApp("camera")
            val mail = pickApp("gm", "gmail", "email", "outlook", "proton")
            val maps = pickApp("apps.maps", "maps", "waze")
            val store = pickApp("vending", "play store", "fdroid", "obtainium")

            val out = ArrayList<StartTile>(18)
            // Clean, scannable default Start layout
            if (phone != null) out += StartTile(newId(), TileKind.App(phone.key), TileSpan.MEDIUM, foldGroup = 0)
            out += StartTile(newId(), TileKind.PeopleHub, TileSpan.MEDIUM, foldGroup = 0)
            if (messages != null) out += StartTile(newId(), TileKind.App(messages.key), TileSpan.MEDIUM, foldGroup = 0)

            out += StartTile(newId(), TileKind.Calendar, TileSpan.WIDE, foldGroup = 0)
            out += StartTile(newId(), TileKind.Weather, TileSpan.MEDIUM, foldGroup = 0)

            if (mail != null) out += StartTile(newId(), TileKind.App(mail.key), TileSpan.MEDIUM, foldGroup = 0)
            if (browser != null) out += StartTile(newId(), TileKind.App(browser.key), TileSpan.MEDIUM, foldGroup = 0)
            if (camera != null) out += StartTile(newId(), TileKind.App(camera.key), TileSpan.MEDIUM, foldGroup = 0)

            // Right / Secondary Column on Unfolded Inner (`foldGroup = 1`), or continuing down Cover (`foldGroup = 0`)
            val g2 = if (wideInner) 1 else 0
            out += StartTile(newId(), TileKind.Music, TileSpan.WIDE, foldGroup = g2)
            out += StartTile(newId(), TileKind.Photos, if (wideInner) TileSpan.LARGE else TileSpan.MEDIUM, foldGroup = g2)
            out += StartTile(newId(), TileKind.ClockBattery, TileSpan.MEDIUM, foldGroup = g2)
            if (maps != null) out += StartTile(newId(), TileKind.App(maps.key), TileSpan.MEDIUM, foldGroup = g2)
            out += StartTile(newId(), TileKind.SwitchToHandheld, TileSpan.MEDIUM, foldGroup = g2)

            if (wideInner) {
                if (store != null) out += StartTile(newId(), TileKind.App(store.key), TileSpan.MEDIUM, foldGroup = g2)
                val extras = apps.filter { !it.isSystem && it.key !in used }.take(3)
                extras.forEachIndexed { idx, extra ->
                    out += StartTile(newId(), TileKind.App(extra.key), TileSpan.MEDIUM, foldGroup = idx % 2)
                }
            }
            return out
        }
    }
}
