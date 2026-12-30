package com.example.engine

import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class LiteRtModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val repo: String,
    val approxSizeLabel: String,
    val minExpectedBytes: Long,
    val recommendedRam: String,
    val description: String,
    val expectedBytes: Long = 0L,
    val sha256Hex: String = ""
) {
    val downloadUrl: String
        get() = "https://huggingface.co/$repo/resolve/main/$fileName"
}

data class LiteRtRuntimeState(
    val loadedModelId: String? = null,
    val loadedModelName: String? = null,
    val loadedBackend: String = "",
    val isLoadingModel: Boolean = false,
    val isGenerating: Boolean = false,
    val streamingPreview: String = "",
    val downloadingModelId: String? = null,
    val downloadProgress: Float = 0f,
    val downloadStatusText: String = "",
    val downloadedFiles: Map<String, Long> = emptyMap(),
    val lastError: String? = null
)

/**
 * Real On-Device Neural LLM Runtime powered by Google's LiteRT-LM Kotlin API (`litertlm-android`).
 *
 * Runs open-weight `.litertlm` models (Qwen3 0.6B, Gemma 4 E2B, or user-imported `.litertlm` files)
 * 100% locally on Android GPU or CPU with strict single-thread ownership and safe lifecycle management.
 */
class LiteRtLlmRuntime(
    private val context: Context
) {
    companion object {
        val CATALOG: List<LiteRtModelSpec> = listOf(
            LiteRtModelSpec(
                id = "litert_qwen3_0_6b",
                displayName = "Qwen3 0.6B (Fast)",
                fileName = "Qwen3-0.6B.litertlm",
                repo = "litert-community/Qwen3-0.6B",
                approxSizeLabel = "~614 MB",
                minExpectedBytes = 350_000_000L,
                recommendedRam = "3 GB+ RAM",
                description = "Lightweight on-device coding & reasoning model. Downloads once over Wi-Fi, then runs 100% offline.",
                expectedBytes = 613_722_264L,
                sha256Hex = "c5f39b4191926786c3e6668b62af4d6eb15248dfc7a5348252a9b406f33f2108"
            ),
            LiteRtModelSpec(
                id = "litert_gemma4_e2b",
                displayName = "Gemma 4 E2B Instruct",
                fileName = "gemma-4-E2B-it.litertlm",
                repo = "litert-community/gemma-4-E2B-it-litert-lm",
                approxSizeLabel = "~2.6 GB",
                minExpectedBytes = 1_500_000_000L,
                recommendedRam = "6 GB+ RAM",
                description = "Stronger on-device app architect & coder for richer interactive apps and games offline.",
                expectedBytes = 2_481_831_936L,
                sha256Hex = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"
            )
        )

        const val APP_CODER_SYSTEM_PROMPT: String = """
You are ForgeLocal's on-device mobile app generator.
When the user asks to build or edit an app or game, output ONE complete, self-contained HTML5 document starting with <!DOCTYPE html> and ending with </html>.
Rules:
1. ZERO external URLs, CDNs, fonts, or scripts. Everything (HTML, CSS, JS) must be inline and 100% offline.
2. Mobile-first responsive design with touch-friendly buttons (>=44px), clean modern UI, and dark/light readability.
3. If the app stores data, optionally use window.ForgeLocal.listRecords(table), window.ForgeLocal.addRecord(table, title, tag, status), window.ForgeLocal.toggleStatus(table, id), window.ForgeLocal.deleteRecord(table, id) with a localStorage fallback.
4. Output ONLY the HTML code (inside ```html ... ``` or raw <!DOCTYPE html>...</html>). Do not add lengthy prose.
"""
    }

    private val modelsDir: File = File(context.applicationContext.filesDir, "litert_models").apply { mkdirs() }
    private val singleThreadExecutor = Executors.newSingleThreadExecutor()
    private val engineDispatcher = singleThreadExecutor.asCoroutineDispatcher()
    private val engineScope = CoroutineScope(SupervisorJob() + engineDispatcher)
    private val mutex = Mutex()

    private var engine: Engine? = null
    private var activeModelPath: String? = null
    private var activeConversation: Conversation? = null

    @Volatile
    private var downloadCancelled: Boolean = false

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow(LiteRtRuntimeState(downloadedFiles = scanDownloadedFiles()))
    val state: StateFlow<LiteRtRuntimeState> = _state.asStateFlow()

    fun refreshDownloadedModels() {
        _state.update { it.copy(downloadedFiles = scanDownloadedFiles()) }
    }

    private fun scanDownloadedFiles(): Map<String, Long> {
        val result = linkedMapOf<String, Long>()
        modelsDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".litertlm", ignoreCase = true) && f.length() > 1024L) {
                result[f.name] = f.length()
            }
        }
        return result
    }

    fun getModelFile(fileName: String): File = File(modelsDir, fileName)

    fun isModelReady(): Boolean = engine != null && _state.value.loadedModelId != null

    /**
     * Streams a `.litertlm` file from Hugging Face `litert-community` into `filesDir/litert_models/`.
     */
    suspend fun downloadCatalogModel(spec: LiteRtModelSpec): Boolean = withContext(Dispatchers.IO) {
        if (_state.value.downloadingModelId != null) return@withContext false
        downloadCancelled = false
        val targetFile = getModelFile(spec.fileName)
        val partFile = File(modelsDir, "${spec.fileName}.part")
        _state.update {
            it.copy(
                downloadingModelId = spec.id,
                downloadProgress = 0f,
                downloadStatusText = "Connecting to Hugging Face (${spec.approxSizeLabel})...",
                lastError = null
            )
        }
        try {
            val request = Request.Builder()
                .url(spec.downloadUrl)
                .header("User-Agent", "ForgeLocal-Android/1.0")
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}: could not download ${spec.fileName}")
                }
                val body = response.body ?: throw IllegalStateException("Empty download stream")
                val totalBytes = body.contentLength()
                var downloaded = 0L
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var lastReport = 0L
                        while (true) {
                            if (downloadCancelled) {
                                throw CancellationException("Download cancelled")
                            }
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReport > 250L) {
                                lastReport = now
                                val mb = downloaded / (1024f * 1024f)
                                val pct = if (totalBytes > 0L) (downloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
                                val totalLabel = if (totalBytes > 0L) " / ${"%.0f".format(totalBytes / (1024f * 1024f))} MB" else ""
                                _state.update {
                                    it.copy(
                                        downloadProgress = pct,
                                        downloadStatusText = "Downloading ${spec.displayName}: ${"%.1f".format(mb)} MB$totalLabel"
                                    )
                                }
                            }
                        }
                    }
                }
                if (partFile.length() < spec.minExpectedBytes) {
                    partFile.delete()
                    throw IllegalStateException("Downloaded file looks incomplete (${partFile.length() / (1024 * 1024)} MB). Try again on Wi-Fi.")
                }
                if (spec.expectedBytes > 0L && partFile.length() != spec.expectedBytes) {
                    partFile.delete()
                    throw IllegalStateException(
                        "Downloaded size does not match the published model size. The file may be corrupted — please try again."
                    )
                }
                if (spec.sha256Hex.isNotBlank()) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(spec.sha256Hex, ignoreCase = true)) {
                        partFile.delete()
                        throw IllegalStateException(
                            "Model integrity check failed (SHA-256 mismatch). The download was deleted for your safety — please try again."
                        )
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }
            }
            _state.update {
                it.copy(
                    downloadingModelId = null,
                    downloadProgress = 1f,
                    downloadStatusText = "${spec.displayName} saved locally — ready to load offline!",
                    downloadedFiles = scanDownloadedFiles()
                )
            }
            true
        } catch (e: CancellationException) {
            partFile.delete()
            _state.update {
                it.copy(
                    downloadingModelId = null,
                    downloadProgress = 0f,
                    downloadStatusText = "Download cancelled"
                )
            }
            false
        } catch (e: Exception) {
            partFile.delete()
            _state.update {
                it.copy(
                    downloadingModelId = null,
                    downloadProgress = 0f,
                    downloadStatusText = "",
                    lastError = e.message ?: "Model download failed"
                )
            }
            false
        }
    }

    fun cancelDownload() {
        downloadCancelled = true
    }

    /**
     * Imports a user-selected `.litertlm` file from device storage into `filesDir/litert_models/`.
     */
    suspend fun importLocalLiteRtFile(uri: Uri, displayName: String): File? = withContext(Dispatchers.IO) {
        val cleanName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".litertlm", ignoreCase = true)) it else "$it.litertlm" }
        val target = getModelFile(cleanName)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return@withContext null
            refreshDownloadedModels()
            target
        } catch (e: Exception) {
            _state.update { it.copy(lastError = "Import failed: ${e.message}") }
            null
        }
    }

    fun deleteDownloadedModel(fileName: String) {
        engineScope.launch {
            mutex.withLock {
                val file = getModelFile(fileName)
                if (activeModelPath == file.absolutePath) {
                    releaseInternal()
                }
                if (file.exists()) file.delete()
                _state.update { it.copy(downloadedFiles = scanDownloadedFiles()) }
            }
        }
    }

    /**
     * Loads a local `.litertlm` file on the dedicated background thread.
     * Attempts GPU first when `preferGpu = true`, and cleanly falls back to CPU if OpenCL/GPU isn't available.
     */
    suspend fun loadModel(
        modelId: String,
        displayName: String,
        fileName: String,
        preferGpu: Boolean = true
    ): Boolean = withContext(engineDispatcher) {
        mutex.withLock {
            val file = getModelFile(fileName)
            if (!file.exists() || file.length() < 1024L) {
                _state.update { it.copy(lastError = "Model file '$fileName' not found on device. Download or import it first.") }
                return@withContext false
            }
            if (activeModelPath == file.absolutePath && engine != null) {
                return@withContext true
            }
            releaseInternal()
            _state.update { it.copy(isLoadingModel = true, lastError = null) }

            val backendsToTry: List<Pair<String, Backend>> = if (preferGpu) {
                listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())
            } else {
                listOf("CPU" to Backend.CPU())
            }

            var lastErr: Exception? = null
            for ((label, backend) in backendsToTry) {
                try {
                    val config = EngineConfig(
                        modelPath = file.absolutePath,
                        backend = backend,
                        cacheDir = context.applicationContext.cacheDir.path
                    )
                    val initialized = Engine(config).also { it.initialize() }
                    engine = initialized
                    activeModelPath = file.absolutePath
                    _state.update {
                        it.copy(
                            loadedModelId = modelId,
                            loadedModelName = displayName,
                            loadedBackend = label,
                            isLoadingModel = false,
                            lastError = null
                        )
                    }
                    return@withContext true
                } catch (e: Exception) {
                    lastErr = e
                }
            }
            _state.update {
                it.copy(
                    isLoadingModel = false,
                    lastError = "Could not load $displayName: ${lastErr?.message ?: "Unknown error"}"
                )
            }
            false
        }
    }

    fun unloadModel() {
        engineScope.launch {
            mutex.withLock { releaseInternal() }
        }
    }

    fun cancelGeneration() {
        engineScope.launch {
            try {
                activeConversation?.cancelProcess()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Runs real on-device neural inference to generate or modify a standalone interactive HTML5 app.
     * Returns extracted HTML if valid, or null if inference fails/produces incomplete output.
     */
    suspend fun generateStandaloneAppHtml(
        prompt: String,
        appName: String,
        tableName: String,
        existingHtml: String? = null
    ): String? = withContext(engineDispatcher) {
        mutex.withLock {
            val activeEngine = engine ?: return@withContext null
            _state.update { it.copy(isGenerating = true, streamingPreview = "", lastError = null) }
            var conv: Conversation? = null
            try {
                conv = activeEngine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(APP_CODER_SYSTEM_PROMPT.trim()),
                        samplerConfig = SamplerConfig(topK = 40, topP = 0.92, temperature = 0.45)
                    )
                )
                activeConversation = conv
                val userPrompt = buildCodeGenPrompt(prompt, appName, tableName, existingHtml)
                val fullReply = StringBuilder()
                conv.sendMessageAsync(userPrompt).collect { chunk ->
                    val text = chunk.toString()
                    fullReply.append(text)
                    _state.update { it.copy(streamingPreview = fullReply.toString().takeLast(1200)) }
                }
                extractStandaloneHtml(fullReply.toString())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(lastError = "On-device inference error: ${e.message}") }
                null
            } finally {
                try {
                    conv?.close()
                } catch (_: Exception) {
                }
                activeConversation = null
                _state.update { it.copy(isGenerating = false) }
            }
        }
    }

    private suspend fun releaseInternal() {
        _state.update { it.copy(loadedModelId = null, loadedModelName = null, loadedBackend = "") }
        while (_state.value.isGenerating) {
            try {
                activeConversation?.cancelProcess()
            } catch (_: Exception) {
            }
            delay(100)
        }
        try {
            activeConversation?.close()
        } catch (_: Exception) {
        }
        activeConversation = null
        try {
            engine?.close()
        } catch (_: Exception) {
        }
        engine = null
        activeModelPath = null
    }

    fun shutdown() {
        engineScope.launch {
            mutex.withLock { releaseInternal() }
            singleThreadExecutor.shutdown()
        }.invokeOnCompletion { engineScope.cancel() }
    }
}

fun buildCodeGenPrompt(
    userPrompt: String,
    appName: String,
    tableName: String,
    existingHtml: String?
): String = if (existingHtml.isNullOrBlank()) {
    """
    Build a complete, polished, 100% offline mobile app named "$appName" for this request:
    $userPrompt

    Local SQLite table name available via window.ForgeLocal: "$tableName"
    Remember: single self-contained <!DOCTYPE html>...</html> with inline CSS & JS, zero external links, responsive mobile layout, and working interactive features.
    """.trimIndent()
} else {
    val trimmedExisting = if (existingHtml.length > 9000) existingHtml.take(9000) else existingHtml
    """
    Update the existing offline mobile app "$appName" with this user change request:
    $userPrompt

    Existing HTML (update and return the COMPLETE updated <!DOCTYPE html>...</html> file):
    $trimmedExisting
    """.trimIndent()
}

/**
 * Extracts a clean, standalone HTML5 document from an LLM response (handling markdown fences or raw HTML).
 */
fun extractStandaloneHtml(rawOutput: String): String? {
    if (rawOutput.isBlank()) return null
    val fencedRegex = Regex("```(?:html)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
    val fencedMatch = fencedRegex.find(rawOutput)?.groupValues?.getOrNull(1)?.trim()
    val candidate = fencedMatch ?: rawOutput.trim()

    val docStart = candidate.indexOf("<!DOCTYPE", ignoreCase = true)
        .takeIf { it >= 0 }
        ?: candidate.indexOf("<html", ignoreCase = true)
    if (docStart < 0) return null

    val docEnd = candidate.lastIndexOf("</html>", ignoreCase = true)
    val extracted = if (docEnd > docStart) {
        candidate.substring(docStart, docEnd + 7)
    } else {
        candidate.substring(docStart) + "\n</body></html>"
    }
    // Reject trivial stubs that lack real markup
    return if (extracted.length >= 180 && extracted.contains("<body", ignoreCase = true)) {
        extracted
    } else {
        null
    }
}
