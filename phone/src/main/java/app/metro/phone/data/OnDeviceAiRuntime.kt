package app.metro.phone.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Curated open-weights `.litertlm` models offered on-demand as Tier 2 when Android AICore / Gemini Nano (Tier 1)
 * is unavailable on the device. Models are NEVER bundled in the APK and NEVER downloaded without explicit consent.
 */
enum class Tier2ModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val approxSizeMb: Int,
    val downloadUrl: String,
    val subtitle: String,
) {
    QWEN3_0_6B(
        id = "qwen3_0_6b",
        displayName = "Qwen3 0.6B (Small)",
        fileName = "Qwen3-0.6B.litertlm",
        approxSizeMb = 585,
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
        subtitle = "Fast & compact (~585 MB)",
    ),
    GEMMA4_E2B(
        id = "gemma4_e2b",
        displayName = "Gemma 4 E2B (Large)",
        fileName = "gemma-4-E2B-it.litertlm",
        approxSizeMb = 2470,
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        subtitle = "Higher quality (~2.5 GB)",
    ),
}

enum class Tier1ProbeStatus {
    UNKNOWN,
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
}

sealed interface AiAvailabilityState {
    data object Checking : AiAvailabilityState
    data class Tier1Ready(val modelName: String) : AiAvailabilityState
    data object Tier1Downloadable : AiAvailabilityState
    data class Tier1Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val canCancel: Boolean = true,
    ) : AiAvailabilityState
    data class Tier2Ready(val modelName: String, val sizeMb: Int) : AiAvailabilityState
    data object Tier2OfferRequired : AiAvailabilityState
    data class Tier2Downloading(
        val modelName: String,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AiAvailabilityState
    data class Error(
        val message: String,
        val canRetryTier1: Boolean = false,
        val canOfferTier2: Boolean = true,
    ) : AiAvailabilityState
    data object DisabledByUser : AiAvailabilityState

    val isInferenceReady: Boolean
        get() = this is Tier1Ready || this is Tier2Ready

    val tierLabel: String
        get() = when (this) {
            is Tier1Ready -> modelName
            is Tier2Ready -> modelName
            else -> "On-device AI"
        }
}

/**
 * Pure, unit-testable policy implementing the strict 2-tier on-device AI contract:
 * 1. Prefer Tier 1 (Gemini Nano via Android AICore) whenever available or downloadable.
 * 2. If Tier 1 is unavailable, use an installed Tier 2 `.litertlm` model if present; otherwise explicitly OFFER Tier 2.
 * 3. If the user declines Tier 2 (or turns AI off), keep ALL AI features disabled (`DisabledByUser`).
 */
object AiTierPolicy {
    fun resolveState(
        aiEnabled: Boolean,
        tier1Status: Tier1ProbeStatus,
        tier1ModelName: String?,
        tier2InstalledName: String?,
        tier2InstalledSizeMb: Int,
    ): AiAvailabilityState {
        if (!aiEnabled) return AiAvailabilityState.DisabledByUser
        return when (tier1Status) {
            Tier1ProbeStatus.UNKNOWN -> AiAvailabilityState.Checking
            Tier1ProbeStatus.AVAILABLE -> AiAvailabilityState.Tier1Ready(tier1ModelName?.ifBlank { "Gemini Nano" } ?: "Gemini Nano")
            Tier1ProbeStatus.DOWNLOADABLE -> {
                if (tier2InstalledName != null) {
                    AiAvailabilityState.Tier2Ready(tier2InstalledName, tier2InstalledSizeMb)
                } else {
                    AiAvailabilityState.Tier1Downloadable
                }
            }
            Tier1ProbeStatus.DOWNLOADING -> {
                if (tier2InstalledName != null) {
                    AiAvailabilityState.Tier2Ready(tier2InstalledName, tier2InstalledSizeMb)
                } else {
                    AiAvailabilityState.Tier1Downloading(0L, 0L, canCancel = false)
                }
            }
            Tier1ProbeStatus.UNAVAILABLE -> {
                if (tier2InstalledName != null) {
                    AiAvailabilityState.Tier2Ready(tier2InstalledName, tier2InstalledSizeMb)
                } else {
                    AiAvailabilityState.Tier2OfferRequired
                }
            }
        }
    }
}

/**
 * Real 100% on-device LLM runtime (zero cloud API calls):
 * - **Tier 1**: ML Kit GenAI Prompt API (Gemini Nano via Android AICore)
 * - **Tier 2**: Google AI Edge LiteRT-LM (`Engine` + `Conversation`) running an on-demand `.litertlm` model
 *
 * Thread safety:
 * - Native engine destruction and model file swaps ALWAYS acquire `inferenceMutex` -> `lifecycleMutex` so C++ JNI
 *   inference (`sendMessageAsync`) can never experience use-after-free.
 * - Timeouts & cancellations invoke `Conversation.cancelProcess()` to abort native decoding immediately.
 */
class OnDeviceAiRuntime(
    context: Context,
    private val settings: PhoneSettingsStore,
    private val scope: CoroutineScope,
) {
    private val app = context.applicationContext
    private val modelsDir = File(app.filesDir, "phone/ai_models")
    private val cacheDir = File(app.cacheDir, "litertlm_cache")

    private val inferenceMutex = Mutex()
    private val lifecycleMutex = Mutex()
    private val probeMutex = Mutex()
    private val operationSeq = AtomicLong(0L)

    @Volatile private var tier1Client: GenerativeModel? = null
    @Volatile private var tier1Status: Tier1ProbeStatus = Tier1ProbeStatus.UNKNOWN
    @Volatile private var tier1ModelName: String? = null
    @Volatile private var liteRtEngine: Engine? = null
    @Volatile private var liteRtLoadedPath: String? = null
    private val conversationLock = Any()
    private var activeConversation: Conversation? = null

    private fun disconnectActiveConnectionAsync() {
        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            scope.launch(Dispatchers.IO) { runCatching { conn.disconnect() } }
        }
    }
    @Volatile private var activeDownloadJob: Job? = null
    @Volatile private var activeConnection: HttpURLConnection? = null

    private val _state = MutableStateFlow<AiAvailabilityState>(AiAvailabilityState.Checking)
    val state: StateFlow<AiAvailabilityState> = _state.asStateFlow()

    val isInferenceReady: Boolean get() = _state.value.isInferenceReady

    init {
        scope.launch {
            // Wait for DataStore to load from disk before probing AICore so disabled-AI cold starts never touch AICore!
            settings.loaded.first { it }
            var lastEnabled: Boolean? = null
            settings.prefs.collect { prefs ->
                val enabled = prefs.aiFeaturesEnabled
                if (enabled == lastEnabled) return@collect
                lastEnabled = enabled
                if (!enabled) {
                    cancelActiveDownload(reprobeAfter = false)
                    closeEngines()
                    _state.value = AiAvailabilityState.DisabledByUser
                } else {
                    probeAvailability()
                }
            }
        }
    }

    /** Probes Tier 1 (Gemini Nano via AICore) first, then checks for an installed Tier 2 `.litertlm` model. */
    suspend fun probeAvailability(force: Boolean = false): AiAvailabilityState = withContext(Dispatchers.IO) {
        probeMutex.withLock {
            if (!settings.prefs.value.aiFeaturesEnabled) {
                _state.value = AiAvailabilityState.DisabledByUser
                return@withLock _state.value
            }
            if (!force && activeDownloadJob?.isActive == true) {
                return@withLock _state.value
            }

            _state.value = AiAvailabilityState.Checking
            val t1Result = probeTier1()
            tier1Status = t1Result.first
            tier1ModelName = t1Result.second

            val localModel = findInstalledTier2ModelFile()
            val resolved = AiTierPolicy.resolveState(
                aiEnabled = settings.prefs.value.aiFeaturesEnabled,
                tier1Status = tier1Status,
                tier1ModelName = tier1ModelName,
                tier2InstalledName = localModel?.let { friendlyModelName(it) },
                tier2InstalledSizeMb = localModel?.let { (it.length() / (1024L * 1024L)).toInt().coerceAtLeast(1) } ?: 0,
            )
            _state.value = resolved
            resolved
        }
    }

    private suspend fun probeTier1(): Pair<Tier1ProbeStatus, String?> {
        return try {
            val client = getOrCreateTier1Client()
            when (client.checkStatus()) {
                FeatureStatus.AVAILABLE -> {
                    val name = try {
                        client.getBaseModelName().ifBlank { "Built-in AI" }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        "Built-in AI"
                    }
                    Tier1ProbeStatus.AVAILABLE to name
                }
                FeatureStatus.DOWNLOADABLE -> Tier1ProbeStatus.DOWNLOADABLE to "Built-in AI"
                FeatureStatus.DOWNLOADING -> Tier1ProbeStatus.DOWNLOADING to "Built-in AI"
                else -> Tier1ProbeStatus.UNAVAILABLE to null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            Log.i(TAG, "Tier 1 Gemini Nano unavailable on this device: ${err.message}")
            Tier1ProbeStatus.UNAVAILABLE to null
        }
    }

    /** Downloads Gemini Nano through Android AICore when Tier 1 reports [AiAvailabilityState.Tier1Downloadable]. */
    fun startTier1Download() {
        val token = operationSeq.incrementAndGet()
        activeDownloadJob?.cancel()
        disconnectActiveConnectionAsync()
        activeDownloadJob = scope.launch(Dispatchers.IO) {
            try {
                val client = getOrCreateTier1Client()
                var expectedTotal = 0L
                _state.value = AiAvailabilityState.Tier1Downloading(0L, 0L, canCancel = true)
                client.download().collect { ds ->
                    if (operationSeq.get() != token) return@collect
                    when (ds) {
                        is DownloadStatus.DownloadStarted -> {
                            expectedTotal = ds.bytesToDownload
                            _state.value = AiAvailabilityState.Tier1Downloading(0L, expectedTotal, canCancel = true)
                        }
                        is DownloadStatus.DownloadProgress -> {
                            _state.value = AiAvailabilityState.Tier1Downloading(ds.totalBytesDownloaded, expectedTotal, canCancel = true)
                        }
                        DownloadStatus.DownloadCompleted -> {
                            probeAvailability(force = true)
                        }
                        is DownloadStatus.DownloadFailed -> {
                            _state.value = AiAvailabilityState.Error(
                                message = "Built-in AI download failed: ${ds.e.message ?: "check storage & try again"}",
                                canRetryTier1 = true,
                                canOfferTier2 = true,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    if (operationSeq.get() == token) probeAvailability(force = true)
                }
                throw e
            } catch (e: Throwable) {
                if (operationSeq.get() == token) {
                    _state.value = AiAvailabilityState.Error(
                        message = "Could not download built-in AI: ${e.message ?: "unavailable"}",
                        canRetryTier1 = true,
                        canOfferTier2 = true,
                    )
                }
            }
        }
    }

    /** Downloads the user-chosen Tier 2 `.litertlm` model over HTTPS to app-private storage with live progress. */
    fun downloadTier2Model(spec: Tier2ModelSpec) {
        val token = operationSeq.incrementAndGet()
        activeDownloadJob?.cancel()
        disconnectActiveConnectionAsync()
        activeDownloadJob = scope.launch(Dispatchers.IO) {
            val tmpFile = File(modelsDir, "${spec.fileName}.tmp")
            val finalFile = File(modelsDir, spec.fileName)
            var conn: HttpURLConnection? = null
            try {
                modelsDir.mkdirs()
                _state.value = AiAvailabilityState.Tier2Downloading(spec.displayName, 0L, spec.approxSizeMb * 1024L * 1024L)
                conn = openFollowingRedirects(spec.downloadUrl)
                activeConnection = conn
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code downloading ${spec.displayName}")
                }
                val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: (spec.approxSizeMb * 1024L * 1024L)
                var downloaded = 0L
                var lastEmit = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buf = ByteArray(65_536)
                        while (isActive && operationSeq.get() == token) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L) {
                                lastEmit = now
                                _state.value = AiAvailabilityState.Tier2Downloading(spec.displayName, downloaded, contentLength)
                            }
                        }
                    }
                }
                if (!isActive || operationSeq.get() != token) {
                    tmpFile.delete()
                    return@launch
                }
                if (downloaded < MIN_MODEL_BYTES) {
                    tmpFile.delete()
                    throw IllegalStateException("Downloaded file too small ($downloaded bytes)")
                }
                swapInstalledTier2File(tmpFile, finalFile)
                if (!isActive || operationSeq.get() != token) return@launch
                settings.update { it.copy(aiFeaturesEnabled = true) }
                probeAvailability(force = true)
            } catch (e: CancellationException) {
                tmpFile.delete()
                withContext(NonCancellable) {
                    if (operationSeq.get() == token) probeAvailability(force = true)
                }
                throw e
            } catch (e: Exception) {
                tmpFile.delete()
                Log.w(TAG, "Tier 2 model download failed", e)
                if (operationSeq.get() == token) {
                    _state.value = AiAvailabilityState.Error(
                        message = "Download failed: ${e.message ?: "check Wi-Fi & storage"}",
                        canRetryTier1 = tier1Status == Tier1ProbeStatus.DOWNLOADABLE,
                        canOfferTier2 = true,
                    )
                }
            } finally {
                if (activeConnection === conn) activeConnection = null
                runCatching { conn?.disconnect() }
            }
        }
    }

    /** Imports a user-supplied local `.litertlm` file into app-private storage as Tier 2. */
    suspend fun importLocalTier2Model(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val token = operationSeq.incrementAndGet()
        activeDownloadJob?.cancel()
        activeConnection?.disconnect()
        val dest = File(modelsDir, "custom_imported.litertlm")
        val tmp = File(modelsDir, "custom_imported.litertlm.tmp")
        var succeeded = false
        try {
            modelsDir.mkdirs()
            _state.value = AiAvailabilityState.Tier2Downloading("Imported model", 0L, 0L)
            var total = 0L
            val opened = app.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(65_536)
                    while (isActive && operationSeq.get() == token) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                }
                true
            } ?: false
            if (!opened || !isActive || operationSeq.get() != token || total < MIN_MODEL_BYTES) {
                tmp.delete()
                return@withContext false
            }
            swapInstalledTier2File(tmp, dest)
            settings.update { it.copy(aiFeaturesEnabled = true) }
            succeeded = true
            true
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            Log.w(TAG, "Failed to import local .litertlm model", e)
            false
        } finally {
            withContext(NonCancellable) {
                if (operationSeq.get() == token) {
                    probeAvailability(force = true)
                }
            }
        }
    }

    private suspend fun swapInstalledTier2File(tmpFile: File, finalFile: File) {
        inferenceMutex.withLock {
            lifecycleMutex.withLock {
                closeLiteRtEngineLocked()
                modelsDir.listFiles()?.filter { it.name.endsWith(".litertlm") && it != finalFile }?.forEach { it.delete() }
                if (finalFile.exists()) finalFile.delete()
                if (!tmpFile.renameTo(finalFile)) {
                    tmpFile.copyTo(finalFile, overwrite = true)
                    tmpFile.delete()
                }
            }
        }
    }

    fun cancelActiveDownload(reprobeAfter: Boolean = true) {
        val token = operationSeq.incrementAndGet()
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            scope.launch(Dispatchers.IO) { runCatching { conn.disconnect() } }
        }
        if (reprobeAfter) {
            scope.launch(Dispatchers.IO) {
                if (operationSeq.get() == token) probeAvailability(force = true)
            }
        }
    }

    /**
     * Strict user-decline handler: if Tier 1 is unavailable and the user declines Tier 2,
     * turn off the entire AI feature cleanly across the launcher.
     */
    suspend fun declineTier2AndDisableAi() {
        cancelActiveDownload(reprobeAfter = false)
        closeEngines()
        settings.update { it.copy(aiFeaturesEnabled = false) }
        _state.value = AiAvailabilityState.DisabledByUser
    }

    /** Deletes any downloaded Tier 2 `.litertlm` model; if Tier 1 is unavailable, disables AI cleanly. */
    suspend fun deleteTier2Model() = withContext(Dispatchers.IO) {
        cancelActiveDownload(reprobeAfter = false)
        inferenceMutex.withLock {
            lifecycleMutex.withLock {
                closeLiteRtEngineLocked()
                modelsDir.listFiles()?.forEach { it.delete() }
            }
        }
        if (tier1Status != Tier1ProbeStatus.AVAILABLE && tier1Status != Tier1ProbeStatus.DOWNLOADABLE) {
            settings.update { it.copy(aiFeaturesEnabled = false) }
            _state.value = AiAvailabilityState.DisabledByUser
        } else {
            probeAvailability(force = true)
        }
    }

    /** Releases resident LiteRT-LM model weights under memory pressure or gaming mode without deleting the file. */
    fun releaseLoadedModelMemory() {
        scope.launch(Dispatchers.IO) {
            closeLiteRtEngine()
        }
    }

    /**
     * Runs real on-device inference through the active Tier 1 (Gemini Nano) or Tier 2 (LiteRT-LM) engine.
     * Returns `null` immediately when AI is disabled or no real on-device model is ready (never fabricates AI).
     */
    suspend fun generateText(
        systemPrompt: String,
        userPrompt: String,
        timeoutMs: Long = 22_000L,
    ): String? {
        if (!settings.prefs.value.aiFeaturesEnabled) return null
        if (!_state.value.isInferenceReady) return null

        return inferenceMutex.withLock {
            withContext(Dispatchers.IO) {
                val result = withTimeoutOrNull(timeoutMs) {
                    when (_state.value) {
                        is AiAvailabilityState.Tier1Ready -> runTier1Prompt(systemPrompt, userPrompt)
                        is AiAvailabilityState.Tier2Ready -> runTier2Prompt(systemPrompt, userPrompt)
                        else -> null
                    }
                }
                if (result == null) {
                    runCatching { activeConversation?.cancelProcess() }
                }
                result
            }
        }
    }

    private suspend fun runTier1Prompt(systemPrompt: String, userPrompt: String): String? {
        return try {
            val client = getOrCreateTier1Client()
            val combined = "$systemPrompt\n\n$userPrompt"
            val resp = client.generateContent(combined)
            val text = resp.candidates.firstOrNull()?.text ?: return null
            stripThinkingTags(text).trim().ifEmpty { null }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            Log.w(TAG, "Tier 1 inference error", err)
            null
        }
    }

    private suspend fun runTier2Prompt(systemPrompt: String, userPrompt: String): String? {
        val modelFile = findInstalledTier2ModelFile() ?: return null
        val engine = getOrInitLiteRtEngine(modelFile) ?: return null
        val config = ConversationConfig(systemInstruction = Contents.of(systemPrompt))
        val convo = try {
            engine.createConversation(config)
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            Log.w(TAG, "Tier 2 conversation init error", err)
            return null
        }
        synchronized(conversationLock) { activeConversation = convo }
        return try {
            val sb = StringBuilder()
            convo.sendMessageAsync(userPrompt).collect { chunk ->
                for (part in chunk.contents.contents) {
                    if (part is Content.Text) sb.append(part.text)
                }
            }
            stripThinkingTags(sb.toString()).trim().ifEmpty { null }
        } catch (e: CancellationException) {
            synchronized(conversationLock) { runCatching { convo.cancelProcess() } }
            throw e
        } catch (err: Throwable) {
            Log.w(TAG, "Tier 2 LiteRT-LM inference error", err)
            null
        } finally {
            synchronized(conversationLock) {
                if (activeConversation === convo) activeConversation = null
                runCatching { convo.close() }
            }
        }
    }

    private suspend fun getOrCreateTier1Client(): GenerativeModel = lifecycleMutex.withLock {
        tier1Client ?: Generation.getClient().also { tier1Client = it }
    }

    private suspend fun getOrInitLiteRtEngine(modelFile: File): Engine? = lifecycleMutex.withLock {
        val path = modelFile.absolutePath
        if (liteRtEngine != null && liteRtLoadedPath == path && liteRtEngine?.isInitialized() == true) {
            return@withLock liteRtEngine
        }
        closeLiteRtEngineLocked()
        cacheDir.mkdirs()
        // Try GPU first for snappy inference on Snapdragon/Tensor/MediaTek; gracefully fall back to CPU (works on emulators too!)
        val backends = listOf<Backend>(Backend.GPU(), Backend.CPU())
        for (backend in backends) {
            val attempt = try {
                val cfg = EngineConfig(
                    modelPath = path,
                    backend = backend,
                    maxNumTokens = 2048,
                    cacheDir = cacheDir.absolutePath,
                )
                Engine(cfg).apply { initialize() }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                Log.i(TAG, "LiteRT-LM ${backend.name} init fell back: ${err.message}")
                null
            }
            if (attempt != null) {
                liteRtEngine = attempt
                liteRtLoadedPath = path
                return@withLock attempt
            }
        }
        null
    }

    private suspend fun closeLiteRtEngine() {
        synchronized(conversationLock) { runCatching { activeConversation?.cancelProcess() } }
        inferenceMutex.withLock {
            lifecycleMutex.withLock {
                closeLiteRtEngineLocked()
            }
        }
    }

    private fun closeLiteRtEngineLocked() {
        val eng = liteRtEngine
        liteRtEngine = null
        liteRtLoadedPath = null
        if (eng != null) runCatching { eng.close() }
    }

    suspend fun closeEngines() {
        synchronized(conversationLock) { runCatching { activeConversation?.cancelProcess() } }
        inferenceMutex.withLock {
            lifecycleMutex.withLock {
                closeLiteRtEngineLocked()
                val t1 = tier1Client
                tier1Client = null
                if (t1 != null) runCatching { t1.close() }
            }
        }
    }

    private fun findInstalledTier2ModelFile(): File? {
        val files = modelsDir.listFiles() ?: return null
        return files.firstOrNull { it.isFile && it.name.endsWith(".litertlm") && it.length() >= MIN_MODEL_BYTES }
    }

    private fun friendlyModelName(file: File): String {
        val spec = Tier2ModelSpec.entries.firstOrNull { it.fileName.equals(file.name, ignoreCase = true) }
        return spec?.displayName ?: file.name.removeSuffix(".litertlm")
    }

    private fun openFollowingRedirects(startUrl: String): HttpURLConnection {
        var current = startUrl
        repeat(6) {
            val parsed = URL(current)
            if (parsed.protocol != "https") throw SecurityException("Only HTTPS model downloads are allowed")
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "MetroLauncher/2026 Android")
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: return conn
                conn.disconnect()
                current = URL(parsed, loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects while downloading model")
    }

    companion object {
        private const val TAG = "MetroOnDeviceAI"
        private const val MIN_MODEL_BYTES = 10L * 1024L * 1024L
        private val THINK_BLOCK_REGEX = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE)
        private val UNCLOSED_THINK_REGEX = Regex("""<think>[\s\S]*$""", RegexOption.IGNORE_CASE)

        internal fun stripThinkingTags(raw: String): String =
            UNCLOSED_THINK_REGEX.replace(THINK_BLOCK_REGEX.replace(raw, ""), "").trim()

        fun formatMegabytes(bytes: Long): String {
            if (bytes <= 0L) return "0 MB"
            return String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
