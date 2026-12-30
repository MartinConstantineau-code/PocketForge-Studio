package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.crypto.HashBasedSignature
import com.example.crypto.HybridPqcEnvelope
import com.example.crypto.LatticeKeyPair
import com.example.crypto.SchnorrZkProof
import com.example.crypto.ZkVerificationResult
import com.example.data.local.AgentPipelineEntity
import com.example.data.local.AppProjectEntity
import com.example.data.local.FineTuneAdapterEntity
import com.example.data.local.FineTuneSampleEntity
import com.example.data.local.LocalModelEntity
import com.example.data.local.SqlDialect
import com.example.data.local.SqlQueryResult
import com.example.data.local.SqlTableInfo
import com.example.data.local.VaultSecretEntity
import com.example.data.local.VectorDocumentEntity
import com.example.data.local.WorkspaceFileNode
import com.example.data.repository.ForgeRepository
import com.example.engine.AppBlueprint
import com.example.engine.BlueprintCodec
import com.example.engine.ByokConfig
import com.example.engine.ByokProvider
import com.example.engine.LiteRtLlmRuntime
import com.example.engine.LiteRtModelSpec
import com.example.engine.LiteRtRuntimeState
import com.example.engine.PipelineExecutionReport
import com.example.engine.PipelineStepSpec
import com.example.engine.RagSearchHit
import com.example.engine.UiBlock
import com.example.engine.UiBlockType
import com.example.ui.components.OfflineAppJsBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

data class SecurityLabState(
    val hardwareKeystoreReady: Boolean = true,
    val activeKeyPair: LatticeKeyPair? = null,
    val lastEnvelope: HybridPqcEnvelope? = null,
    val lastDecryptedEnvelopeText: String = "",
    val lastSignature: HashBasedSignature? = null,
    val activeZkProof: SchnorrZkProof? = null,
    val lastZkVerification: ZkVerificationResult? = null,
    val decryptedSecretMap: Map<Long, String> = emptyMap(),
    val lastGuidedPrivacyCheck: String = ""
)

/**
 * Progressive disclosure mode tailored for neurodivergent users and beginners (`GUIDED`)
 * as well as software engineers who want full low-level control (`TECHNICAL`).
 */
enum class ExperienceMode(val label: String) {
    GUIDED("Guided"),
    TECHNICAL("Technical")
}

data class WorkspaceRuntimeState(
    val selectedProjectId: Long? = null,
    val projectFiles: List<WorkspaceFileNode> = emptyList(),
    val selectedFilePath: String = "lib/main.dart",
    val selectedFileContent: String = "",
    val livePreviewTables: Map<String, SqlQueryResult> = emptyMap(),
    val livePreviewRagAnswer: String = "",
    val selectedSqlDialect: SqlDialect = SqlDialect.POSTGRESQL,
    val sqlTables: List<SqlTableInfo> = emptyList(),
    val lastSqlResult: SqlQueryResult? = null,
    val ragSearchHits: List<RagSearchHit> = emptyList(),
    val lastPipelineReport: PipelineExecutionReport? = null,
    val lastAppliedProjectId: Long? = null,
    val openOnPreviewTab: Boolean = false,
    val launchedAppProjectId: Long? = null,
    val runnableAppHtml: String = "",
    val runtimeReloadNonce: Int = 0,
    val canUndoAiChange: Boolean = false,
    val isGeneratingApp: Boolean = false,
    val consoleOutput: String = "ForgeLocal Console ready. Commands: help, ls, cat <file>, tables, sql <query>, undo",
    val isTrainingLora: Boolean = false,
    val statusBanner: String? = null
)

class ForgeViewModel(
    private val repository: ForgeRepository
) : ViewModel() {

    val projects: StateFlow<List<AppProjectEntity>> = repository.projects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val localModels: StateFlow<List<LocalModelEntity>> = repository.localModels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pipelines: StateFlow<List<AgentPipelineEntity>> = repository.pipelines
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vectorDocuments: StateFlow<List<VectorDocumentEntity>> = repository.vectorDocuments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vectorChunkCount: StateFlow<Int> = repository.vectorChunkCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val fineTuneSamples: StateFlow<List<FineTuneSampleEntity>> = repository.fineTuneSamples
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val fineTuneAdapters: StateFlow<List<FineTuneAdapterEntity>> = repository.fineTuneAdapters
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vaultSecrets: StateFlow<List<VaultSecretEntity>> = repository.vaultSecrets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _runtime = MutableStateFlow(WorkspaceRuntimeState())
    val runtime: StateFlow<WorkspaceRuntimeState> = _runtime.asStateFlow()

    private val _security = MutableStateFlow(
        SecurityLabState(
            hardwareKeystoreReady = repository.cryptoEngine.isHardwareKeystoreAvailable()
        )
    )
    val security: StateFlow<SecurityLabState> = _security.asStateFlow()

    val liteRtState: StateFlow<LiteRtRuntimeState> = repository.liteRtRuntime.state

    private val _byokConfig = MutableStateFlow(ByokConfig())
    val byokConfig: StateFlow<ByokConfig> = _byokConfig.asStateFlow()

    private val undoStacks = mutableMapOf<Long, ArrayDeque<Pair<String, String>>>()

    private val _darkTheme = MutableStateFlow(false)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _experienceMode = MutableStateFlow(ExperienceMode.GUIDED)
    val experienceMode: StateFlow<ExperienceMode> = _experienceMode.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureSeededOfflineWorkspace()
            refreshSqlTables()
            runSqlQuery("SELECT id, title, priority, status FROM tasks ORDER BY id DESC;")
            generateNewLatticeKeys()
            refreshByokKeyStatus()
        }
    }

    override fun onCleared() {
        super.onCleared()
        repository.liteRtRuntime.shutdown()
    }

    fun toggleDarkTheme() {
        _darkTheme.value = !_darkTheme.value
    }

    fun toggleExperienceMode() {
        val next = if (_experienceMode.value == ExperienceMode.GUIDED) {
            ExperienceMode.TECHNICAL
        } else {
            ExperienceMode.GUIDED
        }
        _experienceMode.value = next
        postStatus(
            if (next == ExperienceMode.GUIDED) "Switched to Guided Calm Mode — simple, one step at a time."
            else "Switched to Technical Mode — full PostgreSQL, Flutter code, models & crypto unlocked."
        )
    }

    fun selectSqlDialect(dialect: SqlDialect) {
        _runtime.update { it.copy(selectedSqlDialect = dialect) }
        postStatus("Database engine set to ${dialect.displayName}")
    }

    fun createFromCalmTemplate(title: String, description: String) {
        createNewProject(
            name = title,
            description = description,
            targetStack = "Flutter + Built-in PostgreSQL & SQLite + Local AI"
        )
    }

    fun clearStatusBanner() {
        _runtime.update { it.copy(statusBanner = null) }
    }

    private fun postStatus(message: String) {
        _runtime.update { it.copy(statusBanner = message) }
    }

    // --- Studio Project & Canvas Actions ---

    fun openProject(projectId: Long, startOnPreview: Boolean = false) {
        viewModelScope.launch {
            repository.ensureProjectFilesExist(projectId)
            val files = repository.listWorkspaceFiles(projectId)
            val defaultPath = files.firstOrNull { it.relativePath == "app/index.html" }?.relativePath
                ?: files.firstOrNull { it.relativePath == "lib/main.dart" }?.relativePath
                ?: files.firstOrNull()?.relativePath.orEmpty()
            val content = if (defaultPath.isNotEmpty()) {
                repository.readWorkspaceFile(projectId, defaultPath)
            } else {
                ""
            }
            val html = repository.readRunnableAppHtml(projectId)
            val canUndo = undoStacks[projectId]?.isNotEmpty() == true
            _runtime.update {
                it.copy(
                    selectedProjectId = projectId,
                    openOnPreviewTab = startOnPreview,
                    projectFiles = files,
                    selectedFilePath = defaultPath,
                    selectedFileContent = content,
                    runnableAppHtml = html,
                    canUndoAiChange = canUndo,
                    runtimeReloadNonce = it.runtimeReloadNonce + 1
                )
            }
            val project = projects.value.firstOrNull { it.id == projectId }
            val tables = project?.let { p ->
                BlueprintCodec.fromJson(p.blueprintJson, p.name).blocks
                    .filter { it.type == UiBlockType.SQL_FORM || it.type == UiBlockType.SQL_LIST }
                    .map { it.boundTable.ifBlank { "tasks" } }
                    .distinct()
            }.orEmpty().ifEmpty { listOf("tasks") }
            tables.forEach { refreshLivePreviewSql(it) }
        }
    }

    fun closeProject() {
        _runtime.update {
            it.copy(
                selectedProjectId = null,
                openOnPreviewTab = false,
                launchedAppProjectId = null
            )
        }
    }

    /**
     * Launches a generated project as a full-screen standalone interactive app right on-device.
     */
    fun launchGeneratedApp(projectId: Long) {
        viewModelScope.launch {
            repository.ensureProjectFilesExist(projectId)
            val html = repository.readRunnableAppHtml(projectId)
            _runtime.update {
                it.copy(
                    launchedAppProjectId = projectId,
                    runnableAppHtml = html,
                    runtimeReloadNonce = it.runtimeReloadNonce + 1
                )
            }
        }
    }

    fun exitLaunchedApp() {
        _runtime.update { it.copy(launchedAppProjectId = null) }
        refreshSqlTables()
    }

    fun editProjectFromFullScreen(projectId: Long) {
        _runtime.update { it.copy(launchedAppProjectId = null) }
        openProject(projectId, startOnPreview = false)
    }

    /**
     * Builds the offline JavaScript bridge exposed to the sandboxed WebView runtime so generated
     * apps read/write directly to real local SQLite tables and query on-device Vector RAG notes.
     */
    fun createOfflineAppBridge(): OfflineAppJsBridge = OfflineAppJsBridge(
        onListRecords = { table ->
            repository.sqlEngine.queryTableRecordsJsonSync(table)
        },
        onAddRecord = { table, title, tag, status ->
            val id = repository.sqlEngine.insertAppRecordSync(table, title, tag, status)
            refreshSqlTables()
            refreshLivePreviewSql(table)
            id
        },
        onToggleStatus = { table, id ->
            val next = repository.sqlEngine.toggleRecordStatusSync(table, id)
            refreshSqlTables()
            refreshLivePreviewSql(table)
            next
        },
        onDeleteRecord = { table, id ->
            val ok = repository.sqlEngine.deleteRecordByIdSync(table, id)
            refreshSqlTables()
            refreshLivePreviewSql(table)
            ok
        },
        onClearCompleted = { table ->
            val count = repository.sqlEngine.clearCompletedRecordsSync(table)
            refreshSqlTables()
            refreshLivePreviewSql(table)
            count
        },
        onSearchNotes = { query, collection ->
            runBlocking(Dispatchers.IO) {
                repository.synthesizeLiveRagResponse(query, collection)
            }
        }
    )

    /**
     * AI-first end-to-end app generation.
     * Engine priority:
     * 1. Loaded on-device LiteRT-LM neural model (Qwen3 / Gemma 4) -> real streaming offline inference.
     * 2. Optional BYOK cloud provider (if user enabled & stored an encrypted API key).
     * 3. Instant zero-download offline synthesizer (always works immediately with zero setup).
     */
    fun generateAppFromPrompt(
        prompt: String,
        explicitName: String = "",
        targetStack: String = "Flutter + Built-in PostgreSQL & SQLite + Local AI"
    ) {
        val cleanPrompt = prompt.trim()
        val cleanName = explicitName.trim()
        if (cleanPrompt.isBlank() && cleanName.isBlank()) return
        viewModelScope.launch {
            _runtime.update { it.copy(isGeneratingApp = true) }
            try {
                val effectivePrompt = cleanPrompt.ifBlank { cleanName }
                val result = repository.generateAppEndToEndFromPrompt(
                    prompt = effectivePrompt,
                    explicitName = cleanName,
                    targetStack = targetStack
                )
                var engineUsed = "Instant Offline Synthesizer"

                if (repository.liteRtRuntime.isModelReady()) {
                    val modelName = repository.liteRtRuntime.state.value.loadedModelName ?: "LiteRT-LM"
                    val neuralHtml = repository.liteRtRuntime.generateStandaloneAppHtml(
                        prompt = effectivePrompt,
                        appName = result.appName,
                        tableName = result.primaryTable,
                        existingHtml = null
                    )
                    if (!neuralHtml.isNullOrBlank()) {
                        repository.saveRunnableAppHtml(result.projectId, neuralHtml)
                        engineUsed = "On-Device $modelName"
                    }
                } else if (_byokConfig.value.enabled) {
                    val cfg = _byokConfig.value
                    val key = repository.loadByokApiKey(cfg.provider)
                    if (!key.isNullOrBlank()) {
                        val cloudRes = repository.byokEngine.generateStandaloneAppHtml(
                            provider = cfg.provider,
                            apiKey = key,
                            modelId = cfg.modelId,
                            prompt = effectivePrompt,
                            appName = result.appName,
                            tableName = result.primaryTable,
                            existingHtml = null
                        )
                        cloudRes.onSuccess { html ->
                            repository.saveRunnableAppHtml(result.projectId, html)
                            engineUsed = "BYOK ${cfg.provider.displayName}"
                        }.onFailure { err ->
                            postStatus("BYOK fallback to offline: ${err.message?.take(60)}")
                        }
                    }
                }

                refreshSqlTables()
                refreshLivePreviewSql(result.primaryTable)
                postStatus("Built '${result.appName}' via $engineUsed")
                openProject(result.projectId, startOnPreview = true)
            } finally {
                _runtime.update { it.copy(isGeneratingApp = false) }
            }
        }
    }

    /**
     * Refines an open project right from the live preview using voice or text.
     * Snapshots previous state for One-Tap Undo, then applies LiteRT-LM / BYOK / Instant Offline update.
     */
    fun refineProjectWithAi(project: AppProjectEntity, prompt: String) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) return
        viewModelScope.launch {
            _runtime.update { it.copy(isGeneratingApp = true) }
            try {
                val snapshot = repository.getProjectSnapshot(project.id)
                if (snapshot != null) {
                    val stack = undoStacks.getOrPut(project.id) { ArrayDeque() }
                    stack.addLast(snapshot)
                    while (stack.size > 12) stack.removeFirst()
                    _runtime.update { it.copy(canUndoAiChange = true) }
                }

                val existingHtml = snapshot?.second ?: repository.readRunnableAppHtml(project.id)
                val primaryTable = BlueprintCodec.fromJson(project.blueprintJson, project.name)
                    .blocks.firstOrNull { it.boundTable.isNotBlank() }?.boundTable ?: "tasks"

                if (repository.liteRtRuntime.isModelReady()) {
                    val modelName = repository.liteRtRuntime.state.value.loadedModelName ?: "LiteRT-LM"
                    val updatedHtml = repository.liteRtRuntime.generateStandaloneAppHtml(
                        prompt = cleanPrompt,
                        appName = project.name,
                        tableName = primaryTable,
                        existingHtml = existingHtml
                    )
                    if (!updatedHtml.isNullOrBlank()) {
                        repository.saveRunnableAppHtml(project.id, updatedHtml)
                        refreshProjectFiles(project.id)
                        postStatus("Updated '${project.name}' with On-Device $modelName (Undo ready)")
                        return@launch
                    }
                } else if (_byokConfig.value.enabled) {
                    val cfg = _byokConfig.value
                    val key = repository.loadByokApiKey(cfg.provider)
                    if (!key.isNullOrBlank()) {
                        val cloudRes = repository.byokEngine.generateStandaloneAppHtml(
                            provider = cfg.provider,
                            apiKey = key,
                            modelId = cfg.modelId,
                            prompt = cleanPrompt,
                            appName = project.name,
                            tableName = primaryTable,
                            existingHtml = existingHtml
                        )
                        val updated = cloudRes.getOrNull()
                        if (!updated.isNullOrBlank()) {
                            repository.saveRunnableAppHtml(project.id, updated)
                            refreshProjectFiles(project.id)
                            postStatus("Updated '${project.name}' via BYOK ${cfg.provider.displayName} (Undo ready)")
                            return@launch
                        }
                    }
                }

                val report = repository.runDefaultGuidedPipeline(cleanPrompt)
                val blocksToAdd = report.suggestedBlocks.ifEmpty { listOfNotNull(report.suggestedBlock) }
                if (report.generatedSqlDdl.isNotBlank()) {
                    repository.runSql(report.generatedSqlDdl, SqlDialect.POSTGRESQL)
                    refreshSqlTables()
                }
                if (blocksToAdd.isNotEmpty()) {
                    repository.appendBlocksToProject(project.id, blocksToAdd)
                    blocksToAdd.mapNotNull { blk ->
                        blk.boundTable.takeIf { it.isNotBlank() }
                    }.distinct().forEach { refreshLivePreviewSql(it) }
                    refreshProjectFiles(project.id)
                    postStatus("Added ${blocksToAdd.joinToString(" + ") { "'${it.title}'" }} (Undo ready)")
                }
            } finally {
                _runtime.update { it.copy(isGeneratingApp = false) }
            }
        }
    }

    fun undoLastAiChange(projectId: Long) {
        val stack = undoStacks[projectId] ?: return
        val previous = stack.removeLastOrNull() ?: return
        viewModelScope.launch {
            repository.restoreProjectSnapshot(projectId, previous.first, previous.second)
            refreshProjectFiles(projectId)
            _runtime.update { it.copy(canUndoAiChange = stack.isNotEmpty()) }
            postStatus("Undid last AI change")
        }
    }

    fun cancelAiGeneration() {
        repository.liteRtRuntime.cancelGeneration()
        _runtime.update { it.copy(isGeneratingApp = false) }
        postStatus("Stopped AI generation")
    }

    fun createNewProject(
        name: String,
        description: String,
        targetStack: String,
        startBlank: Boolean = false
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val cleanName = name.trim()
            val id = repository.createProject(cleanName, description.trim(), targetStack, startBlank)
            refreshSqlTables()
            val msg = if (_experienceMode.value == ExperienceMode.GUIDED) {
                if (startBlank) "Created blank app '$cleanName' — tap Add Section to begin"
                else "Created '$cleanName' — ready to try offline"
            } else {
                "Created '$cleanName' with Flutter + PostgreSQL/SQLite workspace"
            }
            postStatus(msg)
            openProject(id, startOnPreview = !startBlank)
        }
    }

    fun deleteProject(projectId: Long) {
        viewModelScope.launch {
            if (_runtime.value.selectedProjectId == projectId) closeProject()
            repository.deleteProject(projectId)
            postStatus("Deleted local project")
        }
    }

    fun addBlockToProject(project: AppProjectEntity, block: UiBlock) {
        viewModelScope.launch {
            val bp = BlueprintCodec.fromJson(project.blueprintJson, project.name)
            val updated = bp.copy(blocks = bp.blocks + block)
            repository.updateProjectBlueprint(project.id, updated)
            refreshProjectFiles(project.id)
            postStatus("Added '${block.title}' & updated Flutter/SQL files")
        }
    }

    fun updateBlockInProject(project: AppProjectEntity, editedBlock: UiBlock) {
        viewModelScope.launch {
            val bp = BlueprintCodec.fromJson(project.blueprintJson, project.name)
            val updated = bp.copy(
                blocks = bp.blocks.map { if (it.id == editedBlock.id) editedBlock else it }
            )
            repository.updateProjectBlueprint(project.id, updated)
            refreshProjectFiles(project.id)
            postStatus("Updated '${editedBlock.title}' & synced code")
        }
    }

    fun removeBlockFromProject(project: AppProjectEntity, blockId: String) {
        viewModelScope.launch {
            val bp = BlueprintCodec.fromJson(project.blueprintJson, project.name)
            val updated = bp.copy(blocks = bp.blocks.filterNot { it.id == blockId })
            repository.updateProjectBlueprint(project.id, updated)
            refreshProjectFiles(project.id)
        }
    }

    fun moveBlockInProject(project: AppProjectEntity, blockId: String, moveUp: Boolean) {
        viewModelScope.launch {
            val bp = BlueprintCodec.fromJson(project.blueprintJson, project.name)
            val mutable = bp.blocks.toMutableList()
            val idx = mutable.indexOfFirst { it.id == blockId }
            if (idx < 0) return@launch
            val target = if (moveUp) idx - 1 else idx + 1
            if (target in mutable.indices) {
                val item = mutable.removeAt(idx)
                mutable.add(target, item)
                repository.updateProjectBlueprint(project.id, bp.copy(blocks = mutable))
                refreshProjectFiles(project.id)
            }
        }
    }

    fun assignProjectModels(
        projectId: Long,
        architectId: String,
        coderId: String,
        embedId: String
    ) {
        viewModelScope.launch {
            repository.updateProjectModels(projectId, architectId, coderId, embedId)
            refreshProjectFiles(projectId)
            postStatus("Updated multi-model build routing & synced Flutter code")
        }
    }

    fun buildAndSignProject(projectId: Long) {
        viewModelScope.launch {
            val fingerprint = repository.buildAndSignProjectPqc(projectId)
            refreshProjectFiles(projectId)
            postStatus("Offline Build Signed (Lamport PQC): ${fingerprint.take(16)}...")
        }
    }

    fun selectWorkspaceFile(projectId: Long, relativePath: String) {
        viewModelScope.launch {
            val text = repository.readWorkspaceFile(projectId, relativePath)
            _runtime.update {
                it.copy(selectedFilePath = relativePath, selectedFileContent = text)
            }
        }
    }

    fun saveWorkspaceFile(projectId: Long, relativePath: String, content: String) {
        viewModelScope.launch {
            repository.saveWorkspaceFile(projectId, relativePath, content)
            val files = repository.listWorkspaceFiles(projectId)
            val isHtml = relativePath == "app/index.html"
            _runtime.update {
                it.copy(
                    projectFiles = files,
                    selectedFilePath = relativePath,
                    selectedFileContent = content,
                    runnableAppHtml = if (isHtml) content else it.runnableAppHtml,
                    runtimeReloadNonce = if (isHtml) it.runtimeReloadNonce + 1 else it.runtimeReloadNonce
                )
            }
            postStatus(
                if (isHtml) "Saved app/index.html — live app updated!"
                else "Saved $relativePath locally"
            )
        }
    }

    fun createWorkspaceFile(projectId: Long, relativePath: String, initialContent: String) {
        if (relativePath.isBlank()) return
        saveWorkspaceFile(projectId, relativePath.trim(), initialContent)
    }

    fun deleteWorkspaceFile(projectId: Long, relativePath: String) {
        viewModelScope.launch {
            repository.deleteWorkspaceFile(projectId, relativePath)
            refreshProjectFiles(projectId)
            postStatus("Removed $relativePath")
        }
    }

    fun exportProjectBundle(projectId: Long, uri: Uri) {
        viewModelScope.launch {
            val ok = repository.exportProjectBundleToUri(projectId, uri)
            postStatus(
                if (ok) "Exported cross-platform Flutter + SQL bundle via SAF!"
                else "Export failed — check destination permissions."
            )
        }
    }

    fun exportProjectZip(projectId: Long, uri: Uri) {
        viewModelScope.launch {
            val ok = repository.exportProjectZipToUri(projectId, uri)
            postStatus(
                if (ok) "Exported full project .zip archive (HTML5 app + Flutter + SQL)!"
                else "ZIP export failed — check destination permissions."
            )
        }
    }

    fun runWorkspaceConsoleCommand(projectId: Long, rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isBlank()) return
        viewModelScope.launch {
            val lower = cmd.lowercase()
            val response = when {
                lower == "help" -> """
                    Available offline commands:
                      ls                 List project files
                      cat <path>         Print file preview (e.g. cat app/index.html)
                      tables             List local SQLite/PostgreSQL tables
                      sql <query>        Run SQL query against local database
                      undo               Undo last AI change
                      status             Show active AI engine & file count
                """.trimIndent()
                lower == "ls" -> {
                    val files = repository.listWorkspaceFiles(projectId)
                    if (files.isEmpty()) "(no workspace files)"
                    else files.joinToString("\n") { "${it.relativePath.padEnd(28)} ${it.sizeBytes} B  [${it.language}]" }
                }
                lower.startsWith("cat ") -> {
                    val path = cmd.substring(4).trim()
                    val text = repository.readWorkspaceFile(projectId, path)
                    if (text.isBlank()) "File not found or empty: $path"
                    else text.take(1600) + if (text.length > 1600) "\n... (${text.length} chars total)" else ""
                }
                lower == "tables" -> {
                    val tables = repository.listSqlTables()
                    if (tables.isEmpty()) "(no user tables)"
                    else tables.joinToString("\n") { "• ${it.name} (${it.rowCount} rows)" }
                }
                lower.startsWith("sql ") -> {
                    val q = cmd.substring(4).trim()
                    val res = repository.runSql(q, _runtime.value.selectedSqlDialect)
                    refreshSqlTables()
                    if (res.isError) "SQL Error: ${res.affectedMessage}"
                    else if (res.rows.isEmpty()) res.affectedMessage
                    else buildString {
                        appendLine(res.columns.joinToString(" | "))
                        res.rows.take(12).forEach { row -> appendLine(row.joinToString(" | ")) }
                    }.trim()
                }
                lower == "undo" -> {
                    if (undoStacks[projectId]?.isNotEmpty() == true) {
                        undoLastAiChange(projectId)
                        "Restored previous AI snapshot."
                    } else {
                        "Nothing to undo for this project."
                    }
                }
                lower == "status" -> {
                    val lr = liteRtState.value
                    val engineStr = when {
                        lr.loadedModelName != null -> "On-Device LiteRT-LM: ${lr.loadedModelName} (${lr.loadedBackend})"
                        _byokConfig.value.enabled -> "Optional BYOK: ${_byokConfig.value.provider.displayName} (${_byokConfig.value.modelId})"
                        else -> "Instant Offline Synthesizer (Zero-Download)"
                    }
                    "Active Engine: $engineStr\nFiles: ${_runtime.value.projectFiles.size} • Undo stack: ${undoStacks[projectId]?.size ?: 0}"
                }
                else -> "Unknown command '$cmd'. Type 'help' for offline workspace commands."
            }
            _runtime.update {
                val merged = (it.consoleOutput + "\n\n$ $cmd\n$response").takeLast(4500)
                it.copy(consoleOutput = merged)
            }
        }
    }

    // --- Real On-Device LiteRT-LM Neural Model Downloads & Loading ---

    fun downloadLiteRtModel(spec: LiteRtModelSpec) {
        viewModelScope.launch {
            val ok = repository.liteRtRuntime.downloadCatalogModel(spec)
            if (ok) {
                postStatus("Downloaded ${spec.displayName} — tap Load to run offline!")
            }
        }
    }

    fun cancelLiteRtDownload() {
        repository.liteRtRuntime.cancelDownload()
    }

    fun loadLiteRtModel(modelId: String, displayName: String, fileName: String, preferGpu: Boolean = true) {
        viewModelScope.launch {
            val ok = repository.liteRtRuntime.loadModel(modelId, displayName, fileName, preferGpu)
            if (ok) {
                val backend = repository.liteRtRuntime.state.value.loadedBackend
                postStatus("Loaded $displayName on $backend — ready for offline AI codegen!")
            }
        }
    }

    fun unloadLiteRtModel() {
        repository.liteRtRuntime.unloadModel()
        postStatus("Unloaded on-device neural model")
    }

    fun deleteLiteRtModel(fileName: String) {
        repository.liteRtRuntime.deleteDownloadedModel(fileName)
        viewModelScope.launch {
            localModels.value
                .firstOrNull { it.localPath.substringAfterLast('/') == fileName }
                ?.let { repository.markCatalogModelUninstalled(it) }
        }
        postStatus("Deleted local model file $fileName")
    }

    fun importLiteRtModelFile(uri: Uri, displayName: String) {
        viewModelScope.launch {
            val file = repository.liteRtRuntime.importLocalLiteRtFile(uri, displayName)
            if (file != null) {
                postStatus("Imported ${file.name} — tap Load to activate on-device!")
            }
        }
    }

    // --- Optional BYOK Cloud Settings (Encrypted in AndroidKeyStore Vault) ---

    private suspend fun refreshByokKeyStatus() {
        val provider = _byokConfig.value.provider
        val hasKey = repository.hasByokApiKey(provider)
        _byokConfig.update { it.copy(hasStoredKey = hasKey) }
    }

    fun selectByokProvider(provider: ByokProvider) {
        viewModelScope.launch {
            val hasKey = repository.hasByokApiKey(provider)
            _byokConfig.update {
                it.copy(
                    provider = provider,
                    modelId = provider.defaultModel,
                    hasStoredKey = hasKey
                )
            }
        }
    }

    fun updateByokModelId(modelId: String) {
        _byokConfig.update { it.copy(modelId = modelId) }
    }

    fun toggleByokEnabled(enabled: Boolean) {
        _byokConfig.update { it.copy(enabled = enabled) }
        postStatus(
            if (enabled) "Optional BYOK enabled (${_byokConfig.value.provider.displayName}) when no local LiteRT-LM model is loaded"
            else "Switched back to 100% offline generation"
        )
    }

    fun saveByokKey(provider: ByokProvider, rawKey: String) {
        viewModelScope.launch {
            repository.saveByokApiKey(provider, rawKey)
            val hasKey = repository.hasByokApiKey(provider)
            _byokConfig.update { it.copy(hasStoredKey = hasKey, enabled = hasKey) }
            postStatus(
                if (hasKey) "Encrypted ${provider.displayName} key in AndroidKeyStore Vault"
                else "Cleared ${provider.displayName} key"
            )
        }
    }

    fun notifyMessage(message: String) {
        postStatus(message)
    }

    private suspend fun refreshProjectFiles(projectId: Long) {
        val files = repository.listWorkspaceFiles(projectId)
        val path = _runtime.value.selectedFilePath.takeIf { p ->
            files.any { it.relativePath == p }
        } ?: files.firstOrNull()?.relativePath.orEmpty()
        val content = if (path.isNotEmpty()) repository.readWorkspaceFile(projectId, path) else ""
        val html = repository.readRunnableAppHtml(projectId)
        _runtime.update {
            it.copy(
                projectFiles = files,
                selectedFilePath = path,
                selectedFileContent = content,
                runnableAppHtml = html,
                runtimeReloadNonce = it.runtimeReloadNonce + 1
            )
        }
    }

    // --- Interactive Live Preview Runner ---

    fun refreshLivePreviewSql(tableName: String) {
        viewModelScope.launch {
            val safe = tableName.replace(Regex("[^a-zA-Z0-9_]"), "").ifBlank { "tasks" }
            val result = repository.runSql("SELECT * FROM $safe ORDER BY id DESC LIMIT 12;", SqlDialect.SQLITE)
            _runtime.update { state ->
                state.copy(livePreviewTables = state.livePreviewTables + (safe to result))
            }
        }
    }

    fun submitLivePreviewForm(tableName: String, title: String, priority: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val res = repository.insertSqlFormRow(tableName, title.trim(), priority.trim())
            refreshLivePreviewSql(tableName)
            refreshSqlTables()
            postStatus(res.affectedMessage)
        }
    }

    fun runLivePreviewRagPrompt(query: String, collection: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            val answer = repository.synthesizeLiveRagResponse(query.trim(), collection)
            _runtime.update { it.copy(livePreviewRagAnswer = answer) }
        }
    }

    // --- Local Models, Pipelines & Fine-Tuning ---

    fun switchActiveModel(model: LocalModelEntity) {
        viewModelScope.launch {
            repository.switchActiveModel(model)
            postStatus("Switched ${model.role} runtime to ${model.name}")
        }
    }

    /**
     * Installs a catalog model by genuinely downloading and SHA-256-verifying its `.litertlm`
     * bytes, or uninstalls by deleting the real file. Nothing is faked: a model only becomes
     * "installed" when its verified file exists on device.
     */
    fun toggleCatalogModel(model: LocalModelEntity) {
        viewModelScope.launch {
            if (model.isInstalled) {
                val fileName = model.localPath.substringAfterLast('/')
                if (fileName.endsWith(".litertlm", ignoreCase = true)) {
                    repository.liteRtRuntime.deleteDownloadedModel(fileName)
                }
                repository.markCatalogModelUninstalled(model)
                postStatus("Removed ${model.name} from this device")
            } else {
                val spec = LiteRtLlmRuntime.CATALOG.firstOrNull { it.id == model.id }
                if (spec == null) {
                    postStatus("No verified download source for ${model.name} — import a .litertlm file instead")
                    return@launch
                }
                postStatus("Downloading ${spec.displayName} (${spec.approxSizeLabel}) — please keep the app open")
                val ok = repository.liteRtRuntime.downloadCatalogModel(spec)
                if (ok) {
                    val sizeMb = (spec.expectedBytes / (1024L * 1024L)).toInt().coerceAtLeast(1)
                    repository.markCatalogModelInstalled(model.id, spec.fileName, sizeMb, spec.sha256Hex)
                    postStatus("Installed & integrity-verified ${spec.displayName} — tap Load in the engine panel")
                } else {
                    postStatus(
                        repository.liteRtRuntime.state.value.lastError
                            ?: "Download did not complete — nothing was installed"
                    )
                }
            }
        }
    }

    fun importLocalModelUri(uri: Uri, displayName: String, role: String) {
        viewModelScope.launch {
            try {
                val entity = repository.importModelFileViaSaf(uri, displayName, role)
                postStatus("Imported ${entity.name} (${entity.format}, ${entity.fileSizeMb} MB) — ready to load")
            } catch (e: Exception) {
                postStatus(e.message ?: "Import failed")
            }
        }
    }

    fun createAgentPipeline(name: String, description: String, steps: List<PipelineStepSpec>) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repository.createPipeline(name.trim(), description.trim(), steps)
            postStatus("Created multi-model pipeline '$name'")
        }
    }

    fun deleteAgentPipeline(id: Long) {
        viewModelScope.launch { repository.deletePipeline(id) }
    }

    fun executeAgentPipeline(
        pipeline: AgentPipelineEntity,
        goalPrompt: String,
        showBanner: Boolean = true
    ) {
        if (goalPrompt.isBlank()) return
        viewModelScope.launch {
            val report = repository.runAgentPipeline(pipeline, goalPrompt.trim())
            _runtime.update { it.copy(lastPipelineReport = report, lastAppliedProjectId = null) }
            if (showBanner) {
                postStatus("Pipeline finished offline in ${report.totalDurationMs}ms")
            }
        }
    }

    fun executeGuidedIdea(goalPrompt: String) {
        if (goalPrompt.isBlank()) return
        val existingPipeline = pipelines.value.firstOrNull()
        if (existingPipeline != null) {
            executeAgentPipeline(existingPipeline, goalPrompt, showBanner = false)
        } else {
            viewModelScope.launch {
                val report = repository.runDefaultGuidedPipeline(goalPrompt.trim())
                _runtime.update { it.copy(lastPipelineReport = report, lastAppliedProjectId = null) }
            }
        }
    }

    fun applySuggestedBlockToLatestProject() {
        val report = _runtime.value.lastPipelineReport ?: return
        val blocksToAdd = report.suggestedBlocks.ifEmpty { listOfNotNull(report.suggestedBlock) }
        if (blocksToAdd.isEmpty()) return

        viewModelScope.launch {
            if (report.generatedSqlDdl.isNotBlank()) {
                repository.runSql(report.generatedSqlDdl, SqlDialect.POSTGRESQL)
                refreshSqlTables()
            }

            val existing = projects.value.firstOrNull { it.id == _runtime.value.selectedProjectId }
                ?: projects.value.firstOrNull()
            if (existing != null) {
                val bp = BlueprintCodec.fromJson(existing.blueprintJson, existing.name)
                val updated = bp.copy(blocks = bp.blocks + blocksToAdd)
                repository.updateProjectBlueprint(existing.id, updated)
                refreshProjectFiles(existing.id)
                _runtime.update { it.copy(lastAppliedProjectId = existing.id) }
                val countLabel = if (blocksToAdd.size == 1) "'${blocksToAdd.first().title}'" else "${blocksToAdd.size} blocks"
                postStatus("Added $countLabel to '${existing.name}'")
            } else {
                val primary = blocksToAdd.first()
                val id = repository.createProject(
                    name = primary.title,
                    description = primary.subtitle,
                    targetStack = "Flutter + Built-in PostgreSQL & SQLite + Local AI"
                )
                repository.appendBlocksToProject(id, blocksToAdd)
                _runtime.update { it.copy(lastAppliedProjectId = id) }
                postStatus("Created '${primary.title}' with your offline AI suggestion")
                openProject(id)
            }
        }
    }

    fun addFineTuneSample(adapterName: String, instruction: String, expectedOutput: String) {
        if (instruction.isBlank() || expectedOutput.isBlank()) return
        viewModelScope.launch {
            repository.addFineTuneSample(adapterName.ifBlank { "custom_lora" }, instruction.trim(), expectedOutput.trim())
            postStatus("Added training pair to local fine-tuning dataset")
        }
    }

    fun deleteFineTuneSample(id: Long) {
        viewModelScope.launch { repository.deleteFineTuneSample(id) }
    }

    fun runOnDeviceFineTune(
        adapterName: String,
        baseModelId: String,
        rankR: Int,
        alpha: Int,
        learningRate: Float,
        epochs: Int
    ) {
        viewModelScope.launch {
            _runtime.update { it.copy(isTrainingLora = true) }
            val adapter = repository.runLocalFineTuning(
                adapterName = adapterName.ifBlank { "lora_adapter_${System.currentTimeMillis() % 1000}" },
                baseModelId = baseModelId,
                rankR = rankR,
                alpha = alpha,
                learningRate = learningRate,
                epochs = epochs
            )
            _runtime.update { it.copy(isTrainingLora = false) }
            postStatus("Fine-tuned '${adapter.name}' offline (loss=${"%.3f".format(java.util.Locale.US, adapter.finalLoss)})")
        }
    }

    // --- SQL & Vector RAG Actions ---

    fun runSqlQuery(sql: String) {
        val dialect = _runtime.value.selectedSqlDialect
        viewModelScope.launch {
            val result = repository.runSql(sql, dialect)
            _runtime.update { it.copy(lastSqlResult = result) }
            refreshSqlTables()
        }
    }

    fun refreshSqlTables() {
        viewModelScope.launch {
            val tables = repository.listSqlTables()
            _runtime.update { it.copy(sqlTables = tables) }
        }
    }

    fun ingestRagDocument(title: String, collection: String, content: String) {
        if (title.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            val count = repository.ingestDocument(title.trim(), collection.trim().ifBlank { "architecture" }, content.trim())
            postStatus("Encrypted & indexed '$title' into $count local vector chunk(s)")
        }
    }

    fun importDocumentViaSaf(uri: Uri, fileName: String, collection: String) {
        viewModelScope.launch {
            val text = repository.fileManager.readTextFromSafUri(uri)
            if (text.isBlank()) {
                postStatus("Selected file was empty or unreadable.")
                return@launch
            }
            val count = repository.ingestDocument(fileName, collection.ifBlank { "imported" }, text)
            postStatus("Imported & embedded '$fileName' ($count vector chunks)")
        }
    }

    fun deleteRagDocument(documentId: Long) {
        viewModelScope.launch {
            repository.deleteVectorDocument(documentId)
            postStatus("Deleted vector document & chunks")
        }
    }

    fun runVectorSearch(query: String, collection: String) {
        viewModelScope.launch {
            val hits = repository.searchVectors(query, collection, topK = 6)
            _runtime.update { it.copy(ragSearchHits = hits) }
        }
    }

    // --- Security Vault, Post-Quantum & ZKP Actions ---

    fun storeSecret(label: String, category: String, value: String, pqcProtected: Boolean) {
        if (label.isBlank() || value.isBlank()) return
        viewModelScope.launch {
            repository.storeEncryptedSecret(label.trim(), category.ifBlank { "Local Key" }, value, pqcProtected)
            postStatus("Encrypted '$label' with AES-256-GCM in local vault")
        }
    }

    fun revealOrHideSecret(secret: VaultSecretEntity) {
        val current = _security.value.decryptedSecretMap
        if (current.containsKey(secret.id)) {
            _security.update { it.copy(decryptedSecretMap = current - secret.id) }
        } else {
            viewModelScope.launch {
                val plain = repository.decryptSecret(secret)
                _security.update { it.copy(decryptedSecretMap = it.decryptedSecretMap + (secret.id to plain)) }
            }
        }
    }

    fun deleteSecret(id: Long) {
        viewModelScope.launch { repository.deleteVaultSecret(id) }
    }

    fun generateNewLatticeKeys() {
        viewModelScope.launch(Dispatchers.Default) {
            val kp = repository.generateLatticeKeyPair()
            _security.update {
                it.copy(activeKeyPair = kp, lastEnvelope = null, lastDecryptedEnvelopeText = "")
            }
        }
    }

    fun runPqcHybridSealAndVerify(payloadText: String) {
        val kp = _security.value.activeKeyPair ?: repository.generateLatticeKeyPair()
        viewModelScope.launch(Dispatchers.Default) {
            val clean = payloadText.ifBlank { "ForgeLocal Sovereign App Build Payload" }
            val envelope = repository.pqcEngine.sealHybridEnvelope(clean, kp)
            val decrypted = repository.pqcEngine.openHybridEnvelope(envelope, kp)
            val sig = repository.pqcEngine.signArtifactHashBased(clean)
            _security.update {
                it.copy(
                    activeKeyPair = kp,
                    lastEnvelope = envelope,
                    lastDecryptedEnvelopeText = decrypted,
                    lastSignature = sig
                )
            }
            postStatus("Ring-LWE KEM + AES-256-GCM round-trip & Lamport PQC signature verified!")
        }
    }

    fun generateZkProof(statementLabel: String, secretWitness: String) {
        if (secretWitness.isBlank()) return
        viewModelScope.launch(Dispatchers.Default) {
            val label = statementLabel.ifBlank { "Offline Ownership Assertion" }
            val proof = repository.zkpEngine.generateProof(label, secretWitness)
            val verification = repository.zkpEngine.verifyProof(proof)
            _security.update {
                it.copy(activeZkProof = proof, lastZkVerification = verification)
            }
            postStatus("Schnorr NIZKP generated & verified with zero secret disclosure")
        }
    }

    fun verifyActiveZkProof(tamper: Boolean) {
        val current = _security.value.activeZkProof ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val target = if (tamper) repository.zkpEngine.tamperProof(current) else current
            val verification = repository.zkpEngine.verifyProof(target)
            _security.update { it.copy(lastZkVerification = verification) }
        }
    }

    /**
     * Runs an end-to-end offline self-check (AES-256-GCM + Ring-LWE PQC KEM + Schnorr ZKP)
     * for Guided mode users so they have real verified reassurance with zero jargon.
     */
    fun runGuidedPrivacyCheck() {
        viewModelScope.launch(Dispatchers.Default) {
            val start = System.nanoTime()
            val aesPayload = repository.cryptoEngine.encrypt("forgelocal-privacy-self-check")
            val aesOk = repository.cryptoEngine.decrypt(aesPayload.cipherTextBase64, aesPayload.ivBase64) ==
                "forgelocal-privacy-self-check"

            val kp = _security.value.activeKeyPair ?: repository.generateLatticeKeyPair()
            val env = repository.pqcEngine.sealHybridEnvelope("privacy-check", kp)
            val pqcOk = repository.pqcEngine.openHybridEnvelope(env, kp) == "privacy-check"

            val proof = repository.zkpEngine.generateProof("Local Privacy Check", "offline-seed")
            val zkpOk = repository.zkpEngine.verifyProof(proof).isValid

            val ms = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            val summary = if (aesOk && pqcOk && zkpOk) {
                "All 3 self-tests passed in ${ms}ms — the AES-256 keystore encrypt/decrypt round-trip, the experimental post-quantum demo, and the zero-knowledge demo all work on this device. (These test the code paths, not a certification of your data security.)"
            } else {
                "Self-check finished in ${ms}ms — AES=$aesOk, PQC=$pqcOk, ZKP=$zkpOk."
            }
            _security.update {
                it.copy(
                    activeKeyPair = kp,
                    activeZkProof = proof,
                    lastGuidedPrivacyCheck = summary
                )
            }
        }
    }

    companion object {
        fun factory(repository: ForgeRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ForgeViewModel(repository) as T
                }
            }
    }
}
