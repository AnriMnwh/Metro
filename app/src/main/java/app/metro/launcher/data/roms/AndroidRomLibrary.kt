package app.metro.launcher.data.roms

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.DefParse
import app.metro.launcher.core.Definitions
import app.metro.launcher.core.DefError
import app.metro.launcher.core.Emulator
import app.metro.launcher.core.EmulatorDef
import app.metro.launcher.core.LibraryStore
import app.metro.launcher.core.RomLibrary
import app.metro.launcher.core.RomLogRecord
import app.metro.launcher.core.RomRef
import app.metro.launcher.core.RomRoot
import app.metro.launcher.core.RomSystemStatus
import app.metro.launcher.core.RomTarget
import app.metro.launcher.core.RunningRom
import app.metro.launcher.core.SystemDef
import app.metro.launcher.core.buildLaunchPlan
import app.metro.launcher.core.isRom
import app.metro.launcher.core.romKey
import app.metro.launcher.core.shouldResume
import app.metro.launcher.data.apps.AppEntryComparator
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The SAF-backed [RomLibrary]. Construction reads nothing: [load] reads `filesDir/roms/index.tsv` and the definitions on
 * IO, [release] drops them for a DEEP sleep, and a scan runs only on [refresh], [addRoot] or `on && visible` with an
 * index older than [STALE_MS]. Nothing is cached while a game runs; the launch log is read on demand.
 */
class AndroidRomLibrary(
    context: Context,
    dataStore: DataStore<Preferences>,
    private val launcherApps: StateFlow<List<AppEntry>>,
    private val library: LibraryStore,
    on: Flow<Boolean>,
    visible: Flow<Boolean>,
    private val scope: CoroutineScope,
) : RomLibrary {
    private val context = context.applicationContext
    private val resolver = this.context.contentResolver
    private val prefs = RomPrefsStore(dataStore)
    private val scanner = SafRomScanner(resolver)
    private val defsLoader = RomDefinitionsLoader(this.context, resolver, scanner)
    private val indexFile = File(File(this.context.filesDir, RomIndexFile.DIR), RomIndexFile.NAME)
    private val launchLog = RomLaunchLog(File(File(this.context.filesDir, RomLaunchLogFile.DIR), RomLaunchLogFile.NAME))
    private val onFlow = on
    private val visibleFlow = visible

    private val _entries = MutableStateFlow<List<AppEntry>?>(null)
    private val _roots = MutableStateFlow<List<RomRoot>>(emptyList())
    private val _systems = MutableStateFlow<List<RomSystemStatus>>(emptyList())
    private val _unlaunchable = MutableStateFlow(0)
    private val _errors = MutableStateFlow<List<DefError>>(emptyList())
    private val _scanning = MutableStateFlow(false)
    private val _portPrefixes = MutableStateFlow<List<String>>(emptyList())

    override val entries: StateFlow<List<AppEntry>?> = _entries.asStateFlow()
    override val portPrefixes: StateFlow<List<String>> = _portPrefixes.asStateFlow()
    override val roots: StateFlow<List<RomRoot>> = _roots.asStateFlow()
    override val systems: StateFlow<List<RomSystemStatus>> = _systems.asStateFlow()
    override val unlaunchable: StateFlow<Int> = _unlaunchable.asStateFlow()
    override val errors: StateFlow<List<DefError>> = _errors.asStateFlow()
    override val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    @Volatile private var definitions: Definitions? = null
    @Volatile private var systemsById: Map<String, SystemDef> = emptyMap()
    @Volatile private var installed: Map<String, Emulator> = emptyMap()
    @Volatile private var defaults: Map<String, String> = emptyMap()
    @Volatile private var gameChoices: Map<String, String> = emptyMap()
    @Volatile private var rootList: List<RomRoot> = emptyList()
    @Volatile private var records: List<RomRecord> = emptyList()
    @Volatile private var keyed: List<Pair<AppKey, RomRecord>> = emptyList()
    @Volatile private var recordsByKey: Map<AppKey, RomRecord> = emptyMap()
    @Volatile private var unavailableRoots: Set<String> = emptySet()
    @Volatile private var indexTimeMs = 0L
    @Volatile private var active = false
    @Volatile private var enabled = true

    private val scanMutex = Mutex()
    private var writerSupervisor = SupervisorJob(scope.coroutineContext[Job])
    private var writerScope = CoroutineScope(scope.coroutineContext + writerSupervisor)
    private var loadJob: Job? = null
    private var prefsJob: Job? = null
    private var launcherJob: Job? = null
    private var triggerJob: Job? = null
    private var autoScanJob: Job? = null

    override fun load() {
        enabled = true
        if (!writerSupervisor.isActive) {
            writerSupervisor = SupervisorJob(scope.coroutineContext[Job])
            writerScope = CoroutineScope(scope.coroutineContext + writerSupervisor)
        }
        if (_entries.value != null || loadJob?.isActive == true) return
        loadJob = scope.launch {
            loadNow()
            maybeAutoScan()
        }
    }

    override fun release() {
        loadJob?.cancel()
        prefsJob?.cancel()
        launcherJob?.cancel()
        triggerJob?.cancel()
        autoScanJob?.cancel()
        writerSupervisor.cancel()
        loadJob = null
        prefsJob = null
        launcherJob = null
        triggerJob = null
        autoScanJob = null
        active = false
        definitions = null
        systemsById = emptyMap()
        installed = emptyMap()
        defaults = emptyMap()
        gameChoices = emptyMap()
        rootList = emptyList()
        records = emptyList()
        keyed = emptyList()
        recordsByKey = emptyMap()
        unavailableRoots = emptySet()
        indexTimeMs = 0L
        launchLog.clearCache()
        _entries.value = null
        _roots.value = emptyList()
        _systems.value = emptyList()
        _unlaunchable.value = 0
        _errors.value = emptyList()
        _portPrefixes.value = emptyList()
        _scanning.value = false
    }

    /** Stops all writers, clears state, and deletes `filesDir/roms` under locks so nothing can recreate it. */
    suspend fun wipe() {
        enabled = false
        loadJob?.cancel()
        prefsJob?.cancel()
        launcherJob?.cancel()
        triggerJob?.cancel()
        autoScanJob?.cancel()
        writerSupervisor.cancelAndJoin()
        withContext(Dispatchers.Main) { release() }
        scanMutex.withLock {
            launchLog.wipe()
            withContext(Dispatchers.IO) { deleteFiles(context) }
        }
    }

    override fun initialFolderUri(): Uri? {
        val manager = context.getSystemService(StorageManager::class.java) ?: return null
        val volume = manager.storageVolumes.firstOrNull {
            it.isRemovable && it.state == Environment.MEDIA_MOUNTED
        }
        val volumeId = volume?.uuid?.takeIf { it.isNotEmpty() } ?: "primary"
        return runCatching {
            DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "$volumeId:$DEFAULT_FOLDER")
        }.getOrNull()
    }

    override suspend fun addRoot(treeUri: Uri): Boolean {
        val label = withContext(Dispatchers.IO) {
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return@withContext null
            runCatching {
                scanner.children(treeUri, rootId)
                resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.getOrNull() ?: return@withContext null
            treeLabel(treeUri)
        } ?: return false
        val root = RomRoot(treeUri.toString(), label, true)
        prefs.addRoot(root)
        rootList = rootList.filter { it.treeUri != root.treeUri } + root
        rootList = rootList.map { it.copy(available = it.treeUri !in unavailableRoots) }
        _roots.value = rootList
        withContext(Dispatchers.IO) { runCatching { defsLoader.writeReference(treeUri) } }
        scanNow(listOf(root))
        return root.treeUri !in unavailableRoots
    }

    override suspend fun removeRoot(treeUri: String) {
        prefs.removeRoot(treeUri)
        val remaining = prefs.snapshot().roots
        if (remaining.none { it.treeUri == treeUri }) {
            runCatching {
                resolver.releasePersistableUriPermission(Uri.parse(treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        scanMutex.withLock {
            if (_entries.value != null) {
                unavailableRoots = unavailableRoots - treeUri
                rootList = rootList.filter { it.treeUri != treeUri }
                _roots.value = rootList
                setRecords(records.filter { it.treeUri != treeUri })
                rebuild()
                withContext(Dispatchers.IO) { runCatching { RomIndexFile.write(indexFile, records) } }
            } else {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val existing = RomIndexFile.read(indexFile) ?: return@runCatching
                        RomIndexFile.write(indexFile, existing.filter { it.treeUri != treeUri })
                    }
                }
            }
        }
    }

    override suspend fun refresh() {
        scanNow()
    }

    override fun emulatorsFor(key: AppKey): List<Emulator> {
        val system = recordsByKey[key]?.system ?: return emptyList()
        return systemEmulators(system)
    }

    override fun currentEmulator(key: AppKey): Emulator? {
        val system = recordsByKey[key]?.system ?: return null
        return resolveEmulator(system, key)
    }

    override suspend fun setSystemDefault(system: String, emulator: Emulator?) {
        prefs.setDefault(system, emulator?.id)
        defaults = if (emulator == null) defaults - system else defaults + (system to emulator.id)
        rebuild()
    }

    override fun launch(key: AppKey): Boolean {
        val record = recordsByKey[key] ?: return false
        val defs = definitions ?: return false
        val emulator = resolveEmulator(record.system, key) ?: return false
        val def = defs.emulators[emulator.defId] ?: return false
        if (def.resume && shouldResume(key.value, emulator.packageName, launchLog.snapshot(), bootMs())) {
            if (RomIntents.frontDoor(context, emulator.packageName)) {
                recordLaunch(key, record, emulator.packageName)
                return true
            }
        }
        return fresh(def, emulator, record, key)
    }

    override fun playWith(key: AppKey, emulator: Emulator?): Boolean {
        if (!enabled) return false
        val record = recordsByKey[key] ?: return false
        val defs = definitions ?: return false
        val chosen = if (emulator != null) {
            systemEmulators(record.system).firstOrNull { it.id == emulator.id } ?: return false
        } else {
            val sysDefault = defaults[record.system]?.let { id -> systemEmulators(record.system).firstOrNull { it.id == id } }
            sysDefault ?: systemEmulators(record.system).firstOrNull() ?: return false
        }
        val def = defs.emulators[chosen.defId] ?: return false
        if (!fresh(def, chosen, record, key)) return false
        if (emulator != null) {
            gameChoices = gameChoices + (key.value to chosen.id)
            writerScope.launch { if (enabled) prefs.setGame(key.value, chosen.id) }
        } else {
            gameChoices = gameChoices - key.value
            writerScope.launch { if (enabled) prefs.setGame(key.value, null) }
        }
        rebuild()
        return true
    }

    override suspend fun running(packageName: String): RunningRom? =
        launchLog.running(packageName, bootMs())

    override fun markEnded(packageName: String) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        val record = RomLogRecord.End(now, packageName)
        writerScope.launch {
            launchLog.append(record, now) { enabled }
        }
    }

    override suspend fun launchesSince(ms: Long): List<RomLogRecord> =
        launchLog.launchesSince(ms)

    override fun emulatorArtKey(key: AppKey): AppKey? {
        val packageName = currentEmulator(key)?.packageName ?: return null
        return launcherApps.value.firstOrNull { it.packageName == packageName }?.key
    }

    // Loading.

    private suspend fun loadNow() {
        if (_entries.value != null) return
        scanMutex.withLock {
            if (_entries.value != null) return@withLock
            val data = withContext(Dispatchers.IO) { prefs.snapshot() }
            val indexed = withContext(Dispatchers.IO) {
                RomIndexFile.read(indexFile) to indexFile.lastModified()
            }
            launchLog.preload()
            val parsed = withContext(Dispatchers.IO) { defsLoader.load(data.roots) }
            applyDefinitions(parsed)
            applyPrefs(data)
            val known = data.roots.mapTo(HashSet(data.roots.size)) { it.treeUri }
            setRecords(indexed.first.orEmpty().filter { it.treeUri in known })
            indexTimeMs = indexed.second
            rebuild()
            startCollectors()
        }
    }

    // Scanning.

    private suspend fun scanNow(extraRoots: List<RomRoot> = emptyList()): Boolean {
        if (_entries.value == null) loadNow()
        return scanMutex.withLock {
            val data = withContext(Dispatchers.IO) { prefs.snapshot() }
            val roots = (data.roots + extraRoots).distinctBy { it.treeUri }
                .map { RomRoot(it.treeUri, it.label, it.treeUri !in unavailableRoots) }
            if (roots.isEmpty()) {
                setRecords(emptyList())
                rebuild()
                return@withLock false
            }
            val parsed = withContext(Dispatchers.IO) { defsLoader.load(roots) }
            applyDefinitions(parsed)
            _scanning.value = true
            try {
                val previous = records
                val result = withContext(Dispatchers.IO) {
                    val found = ArrayList<RomRecord>()
                    val seen = HashSet<String>()
                    val failed = HashSet<String>()
                    for (root in roots) {
                        val scanned = runCatching { scanner.scanRoot(Uri.parse(root.treeUri), parsed.defs) }.getOrNull()
                        if (scanned == null) {
                            failed += root.treeUri
                            continue
                        }
                        for (r in scanned) {
                            val key = romKey(r.system, r.relativePath)?.value ?: continue
                            if (seen.add(key)) found += r
                        }
                    }
                    if (failed.isNotEmpty()) {
                        for (r in previous) {
                            if (r.treeUri !in failed) continue
                            val key = romKey(r.system, r.relativePath)?.value ?: continue
                            if (seen.add(key)) found += r
                        }
                    }
                    found to failed
                }
                unavailableRoots = result.second
                rootList = roots.map { it.copy(available = it.treeUri !in result.second) }
                _roots.value = rootList
                setRecords(result.first)
                val allOk = result.second.isEmpty()
                if (allOk) {
                    val written = withContext(Dispatchers.IO) {
                        runCatching { RomIndexFile.write(indexFile, records) }.isSuccess
                    }
                    if (written) indexTimeMs = System.currentTimeMillis()
                }
                rebuild()
                if (allOk) pruneScanned()
                allOk
            } finally {
                _scanning.value = false
            }
        }
    }

    /**
     * Prunes ROM keys of a scan in which every root succeeded. The predicate keeps every app key (the launcher prunes
     * those) plus every scanned ROM, so a ROM of a system without an installed emulator keeps its pin for when the
     * emulator is reinstalled.
     */
    private suspend fun pruneScanned() {
        val scanned = recordsByKey.keys
        runCatching { library.prune { !it.isRom || it in scanned } }
    }

    private fun maybeAutoScan() {
        if (!active || _entries.value == null || rootList.isEmpty()) return
        if (System.currentTimeMillis() - indexTimeMs < STALE_MS) return
        if (autoScanJob?.isActive == true) return
        autoScanJob = scope.launch { runCatching { scanNow() } }
    }

    // State.

    private fun startCollectors() {
        if (prefsJob?.isActive != true) prefsJob = scope.launch {
            prefs.data.collect { data ->
                if (applyPrefs(data) && definitions != null) {
                    rebuild()
                    maybeAutoScan()
                }
            }
        }
        if (launcherJob?.isActive != true) launcherJob = scope.launch {
            launcherApps.collect { if (definitions != null) rebuild() }
        }
        if (triggerJob?.isActive != true) triggerJob = scope.launch {
            combine(onFlow, visibleFlow) { on, visible -> on && visible }
                .distinctUntilChanged()
                .collect { active ->
                    this@AndroidRomLibrary.active = active
                    if (active) {
                        maybeAutoScan()
                    } else {
                        autoScanJob?.cancel()
                        autoScanJob = null
                    }
                }
        }
    }

    private fun applyDefinitions(parsed: DefParse) {
        definitions = parsed.defs
        systemsById = parsed.defs.systems.associateBy { it.id }
        _errors.value = parsed.errors
        _portPrefixes.value = parsed.defs.portPrefixes
    }

    private fun applyPrefs(data: RomPrefsData): Boolean {
        val roots = data.roots.map { RomRoot(it.treeUri, it.label, it.treeUri !in unavailableRoots) }
        val changed = roots != rootList || data.defaults != defaults || data.games != gameChoices
        if (!changed) return false
        rootList = roots
        defaults = data.defaults
        gameChoices = data.games
        _roots.value = roots
        return true
    }

    private fun setRecords(list: List<RomRecord>) {
        val byKey = HashMap<AppKey, RomRecord>(list.size)
        val pairs = ArrayList<Pair<AppKey, RomRecord>>(list.size)
        val kept = ArrayList<RomRecord>(list.size)
        for (r in list) {
            val key = romKey(r.system, r.relativePath) ?: continue
            if (byKey.containsKey(key)) continue
            byKey[key] = r
            pairs += key to r
            kept += r
        }
        keyed = pairs
        records = kept
        recordsByKey = byKey
    }

    private fun rebuild() {
        val defs = definitions ?: return
        installed = installedEmulators(launcherApps.value, defs)
        val pairs = keyed
        val out = ArrayList<AppEntry>(pairs.size)
        val bySystem = HashMap<String, List<Emulator>>(8)
        var unlaunchable = 0
        for ((key, r) in pairs) {
            val installedFor = bySystem.getOrPut(r.system) { systemEmulators(r.system) }
            val emulator = resolveFrom(installedFor, r.system, key)
            if (emulator == null) {
                unlaunchable++
                continue
            }
            out += AppEntry(
                key = key,
                packageName = "",
                label = r.title,
                isSystem = false,
                isGame = true,
                firstInstallTime = r.lastModified,
                lastUpdateTime = r.lastModified,
                rom = RomRef(r.system, r.sizeBytes, emulator.packageName),
            )
        }
        out.sortWith(AppEntryComparator)
        _entries.value = out
        _unlaunchable.value = unlaunchable
        _systems.value = systemStatuses()
    }

    private fun installedEmulators(apps: List<AppEntry>, defs: Definitions): Map<String, Emulator> {
        val packages = apps.mapTo(HashSet(apps.size)) { it.packageName }
        val out = LinkedHashMap<String, Emulator>()
        for (def in defs.emulators.values) {
            val packageName = def.packages.firstOrNull { it in packages } ?: continue
            out[def.id] = Emulator(def.id, packageName, def.name)
        }
        return out
    }

    private fun systemEmulators(system: String): List<Emulator> {
        val def = systemsById[system] ?: return emptyList()
        return def.emulators.mapNotNull { installed[it] }
    }

    private fun defaultEmulator(def: SystemDef, installedFor: List<Emulator>): Emulator? {
        val id = defaults[def.id] ?: return null
        return installedFor.firstOrNull { it.id == id }
    }

    private fun resolveEmulator(system: String, key: AppKey): Emulator? =
        resolveFrom(systemEmulators(system), system, key)

    private fun resolveFrom(installedFor: List<Emulator>, system: String, key: AppKey): Emulator? {
        if (installedFor.isEmpty()) return null
        gameChoices[key.value]?.let { choice -> installedFor.firstOrNull { it.id == choice }?.let { return it } }
        systemsById[system]?.let { def ->
            defaults[def.id]?.let { choice -> installedFor.firstOrNull { it.id == choice }?.let { return it } }
        }
        return installedFor.first()
    }

    private fun systemStatuses(): List<RomSystemStatus> {
        if (keyed.isEmpty()) return emptyList()
        val counts = HashMap<String, Int>()
        for ((_, r) in keyed) counts.merge(r.system, 1, Int::plus)
        val out = ArrayList<RomSystemStatus>(counts.size)
        for ((id, games) in counts) {
            val def = systemsById[id] ?: continue
            val installedFor = def.emulators.mapNotNull { installed[it] }
            out += RomSystemStatus(def, games, installedFor, defaultEmulator(def, installedFor))
        }
        return out.sortedBy { it.def.name }
    }

    // Launching.

    private fun fresh(def: EmulatorDef, emulator: Emulator, record: RomRecord, key: AppKey): Boolean {
        val treeUri = runCatching { Uri.parse(record.treeUri) }.getOrNull() ?: return false
        val target = RomTarget(
            documentUri = runCatching {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, record.documentId).toString()
            }.getOrNull(),
            documentId = record.documentId,
            displayName = record.displayName,
            titleId = record.titleId,
            treeRootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull(),
            treeAuthority = treeUri.authority,
        )
        val plan = buildLaunchPlan(def, emulator.packageName, target) ?: return false
        val intent = RomIntents.intent(plan) ?: return false
        if (!RomIntents.start(context, intent)) return false
        recordLaunch(key, record, emulator.packageName)
        return true
    }

    private fun recordLaunch(key: AppKey, record: RomRecord, packageName: String) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        val launch = RomLogRecord.Launch(now, packageName, key.value, record.title)
        writerScope.launch {
            if (!enabled) return@launch
            library.recordLaunch(key)
            launchLog.append(launch, now) { enabled }
        }
    }

    private fun treeLabel(treeUri: Uri): String {
        val name = runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            resolver.query(
                DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        return name?.takeIf { it.isNotEmpty() }
            ?: treeUri.lastPathSegment?.substringAfterLast(':')?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_FOLDER
    }

    companion object {
        const val DIR = RomIndexFile.DIR
        private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
        private const val DEFAULT_FOLDER = "Emulation"
        private const val STALE_MS = 10L * 60 * 1000

        /** Deletes `filesDir/roms`: the index and the launch log, when the feature is switched off. */
        fun deleteFiles(context: Context) {
            runCatching { File(context.filesDir, DIR).deleteRecursively() }
        }

        private fun bootMs(): Long = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    }
}
