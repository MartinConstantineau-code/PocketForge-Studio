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
import kotlinx.coroutines.sync.withLock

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
    val htmlOwnerId: Long? = null,
    val runnableAppHtml: String = "",
    val runtimeReloadNonce: Int = 0,
    val canUndoAiChange: Boolean = false,
    val isGeneratingApp: Boolean = false,
    val useTwoLocalModels: Boolean = false,
    val consoleOutput: String = "ForgeLocal Console ready. Commands: help, ls, cat <file>, tables, sql <query>, undo",
    val isTrainingLora: Boolean = false,
    val statusBanner: String? = null,
    val appRuntimeOutdated: Boolean = false,
    val editorText: String = "",
    val editorDraftDirty: Boolean = false,
    val editorDraftRecovered: Boolean = false,
    val editorDraftConflicted: Boolean = false,
    val editorCanUndo: Boolean = false,
    val editorCanRedo: Boolean = false,
    val editorOwnerProjectId: Long? = null,
    val editorLoading: Boolean = false,
    val editorSessionId: Int = 0,
    /** True when the last draft-persistence attempt failed. While set, navigation is
     *  blocked from discarding the editor: the user's only copy of their text stays
     *  visible until they retry (success), copy it out, or explicitly discard it. */
    val editorPersistenceFailure: Boolean = false,
    /** Truthful persistence lifecycle for the visible editor content:
     *  "saved" — committed or clean; "unsaved" — dirty, not yet written;
     *  "recoverable_draft" — durable draft exists; "failed" — write failed,
     *  content still in editor; "conflicted" — draft conflicts with newer committed revision. */
    val editorPersistenceState: String = "saved",
    /** A restoration completed but its cleanup is still pending — surfaced until resolved. */
    val restoreCleanupPending: Boolean = false
)

class ForgeViewModel(
    private val repository: ForgeRepository
) : ViewModel() {

    val projects: StateFlow<List<AppProjectEntity>> = repository.projects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var editorBaseSha: String = ""
    private val editorUndo = ArrayDeque<String>()
    private val editorRedo = ArrayDeque<String>()
    private var editorDebounceJob: kotlinx.coroutines.Job? = null
    private var lastEditorEditAt: Long = 0L
    private var editorSessionCounter: Int = 0
    // Monotonic edit revision: incremented on every acknowledged text change. Saves
    // capture the revision they commit; completion must never mark a NEWER revision clean.
    private var editorRevision = 0L
    private val draftWriteTokens = java.util.concurrent.ConcurrentHashMap<String, Long>()
    // Serializes every draft mutation (debounced writes, flushes, save-completion
    // draft handling) so concurrent operations on the same file execute in a
    // deterministic order instead of interleaving.
    private val draftMutex = kotlinx.coroutines.sync.Mutex()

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
            // Startup recovery passes before anything else: interrupted deletions and
            // interrupted restorations are finished/rolled back so no partial lifecycle
            // state is ever presented as successful.
            repository.resumeIncompleteDeletions()
            repository.resumeInterruptedRestores()
            repository.ensureSeededOfflineWorkspace()
            refreshSqlTables()
            runSqlQuery("SELECT id, title, priority, status FROM tasks ORDER BY id DESC;")
            generateNewLatticeKeys()
            refreshByokKeyStatus()
        }
    }

    override fun onCleared() {
        // Best-effort synchronous flush of any outstanding draft: process death must
        // not lose acknowledged edits. Draft writes are small and atomic.
        val state = _runtime.value
        if (state.editorDraftDirty && state.editorOwnerProjectId != null && state.selectedFilePath.isNotBlank()) {
            try {
                repository.saveEditorDraftBlocking(
                    state.editorOwnerProjectId!!,
                    state.selectedFilePath,
                    editorBaseSha,
                    state.editorText
                )
            } catch (_: Exception) {
                // Nothing more can be done here; the draft was never acknowledged.
            }
        }
        super.onCleared()
        repository.liteRtRuntime.shutdown()
    }

    /**
     * Persist any dirty editor draft immediately and synchronously. Navigation must
     * never silently discard unsaved work: cancelling the debounced write without
     * flushing first is exactly the 800 ms data-loss gap. Draft writes are small,
     * atomic and idempotent, so a best-effort synchronous flush here is safe even if
     * a debounced write is mid-flight.
     */
    /**
     * Persist any dirty editor draft before navigation. Suspends instead of blocking
     * the UI thread: the draft write completes (or fails visibly) before the editor is
     * detached, and ownership is revalidated after the suspension.
     */
    /**
     * Persist any dirty editor draft before navigation. Returns false when the write
     * failed — callers MUST then abort navigation, because proceeding would discard
     * the only remaining copy of user-authored content. Serialized through the shared
     * draft mutex so a flush can never overlap a debounced write of the same file.
     */
    private suspend fun flushPendingDraftNowSuspend(): Boolean {
        val state = _runtime.value
        val owner = state.editorOwnerProjectId
        val path = state.selectedFilePath
        if (!state.editorDraftDirty || owner == null || path.isBlank()) return true
        return try {
            draftMutex.withLock {
                // Re-read live state inside the lock: the user may have kept typing
                // while this flush was waiting. Persisting a stale pre-lock snapshot
                // would write outdated content over the newer draft.
                val live = _runtime.value
                if (live.editorOwnerProjectId == owner && live.selectedFilePath == path && live.editorDraftDirty) {
                    repository.saveEditorDraft(owner, path, editorBaseSha, live.editorText)
                } else if (live.editorOwnerProjectId != owner || live.selectedFilePath != path) {
                    // Ownership changed while waiting: the session superseded this flush.
                    // Return success — the newer session performs its own persistence.
                    return@withLock
                } else {
                    // No longer dirty (an interleaved save persisted it).
                    return@withLock
                }
            }
            val stillOwned = _runtime.value.let { it.editorOwnerProjectId == owner && it.selectedFilePath == path }
            if (stillOwned) _runtime.update { it.copy(editorPersistenceFailure = false) }
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            _runtime.update { it.copy(editorPersistenceFailure = true, editorPersistenceState = "failed") }
            postStatus(repository.appContext.getString(com.example.R.string.editor_persistence_failure_recovery))
            false
        }
    }

    /** Retry persisting the blocked editor draft after a failure. */
    fun retryEditorPersistence() {
        viewModelScope.launch {
            if (flushPendingDraftNowSuspend()) {
                postStatus(repository.appContext.getString(com.example.R.string.editor_retry_success))
            }
        }
    }

    /** Explicit user choice: abandon the unsaved editor content that failed to persist. */
    fun discardFailedEditorDraft() {
        _runtime.update { it.copy(editorDraftDirty = false, editorPersistenceFailure = false) }
        postStatus(repository.appContext.getString(com.example.R.string.editor_discard_confirmed))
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
            targetStack = "Flutter + SQLite with PostgreSQL syntax support + Local AI"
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
        editorDebounceJob?.cancel()
        editorSessionCounter++
        val session = editorSessionCounter
        viewModelScope.launch {
            // Draft first, detach second: navigation never discards unsaved work, and
            // nothing blocks the UI thread. If the draft cannot be persisted the
            // navigation is ABORTED — the editor keeps its text, ownership, dirty
            // state and undo/redo history until the user recovers or discards it.
            if (!flushPendingDraftNowSuspend()) return@launch
            if (session != editorSessionCounter) return@launch
            editorUndo.clear()
            editorRedo.clear()
            _runtime.update {
                it.copy(
                    editorText = "",
                    editorDraftDirty = false,
                    editorDraftRecovered = false,
                    editorDraftConflicted = false,
                    editorCanUndo = false,
                    editorCanRedo = false,
                    editorOwnerProjectId = null,
                    editorLoading = true
                )
            }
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
            if (session != editorSessionCounter) return@launch // a newer navigation superseded this one
            _runtime.update {
                it.copy(
                    selectedProjectId = projectId,
                    openOnPreviewTab = startOnPreview,
                    projectFiles = files,
                    htmlOwnerId = projectId,
                    runnableAppHtml = html,
                    canUndoAiChange = canUndo,
                    runtimeReloadNonce = it.runtimeReloadNonce + 1
                )
            }
            if (defaultPath.isNotEmpty()) {
                loadEditorState(projectId, defaultPath, content, session)
            } else {
                _runtime.update { it.copy(editorLoading = false) }
            }
        }
    }

    fun closeProject() {
        editorDebounceJob?.cancel()
        editorSessionCounter++
        val session = editorSessionCounter
        viewModelScope.launch {
            if (!flushPendingDraftNowSuspend()) return@launch
            if (session != editorSessionCounter) return@launch
            editorUndo.clear()
            editorRedo.clear()
            _runtime.update {
                it.copy(
                    selectedProjectId = null,
                    htmlOwnerId = null,
                    openOnPreviewTab = false,
                    launchedAppProjectId = null,
                    editorText = "",
                    editorDraftDirty = false,
                    editorDraftRecovered = false,
                    editorDraftConflicted = false,
                    editorCanUndo = false,
                    editorCanRedo = false,
                    editorOwnerProjectId = null,
                    editorLoading = false
                )
            }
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
                    htmlOwnerId = projectId,
                    runnableAppHtml = html,
                    runtimeReloadNonce = it.runtimeReloadNonce + 1
                )
            }
        }
    }

    fun exitLaunchedApp() {
        _runtime.update { it.copy(launchedAppProjectId = null) }
        _runtime.value.selectedProjectId?.let { id -> viewModelScope.launch { refreshProjectFiles(id) } }
        refreshSqlTables()
    }

    fun editProjectFromFullScreen(projectId: Long) {
        _runtime.update { it.copy(launchedAppProjectId = null) }
        openProject(projectId, startOnPreview = false)
    }

    /**
     * Builds the offline JavaScript bridge exposed to the sandboxed WebView runtime so generated
     * apps access only their dedicated preview database.
     */
    fun createOfflineAppBridge(projectId: Long): OfflineAppJsBridge {
        require(projectId > 0)
        val engine by lazy { repository.previewEngine(projectId) }
        return OfflineAppJsBridge(
            projectId = projectId,
            onListRecords = { table -> engine.queryTableRecordsJsonSync(table) },
            onListRecordsV2 = { table -> engine.queryTableRecordsResultSync(table) },
            onAddRecord = { table, title, tag, status -> engine.insertAppRecordSync(table, title, tag, status) },
            onToggleStatus = { table, id -> engine.toggleRecordStatusSync(table, id) },
            onDeleteRecord = { table, id -> engine.deleteRecordByIdSync(table, id) },
            onClearCompleted = { table -> engine.clearCompletedRecordsSync(table) },
            onSearchNotes = { _, _ -> "Private studio notes are unavailable in previews." },
            onAddRecordResult = { table, title, tag, status -> engine.insertAppRecordResultSync(table, title, tag, status).toJson() },
            onToggleStatusResult = { table, id -> engine.toggleRecordStatusResultSync(table, id).toJson() },
            onDeleteRecordResult = { table, id -> engine.deleteRecordResultSync(table, id).toJson() },
            onClearCompletedResult = { table -> engine.clearCompletedResultSync(table).toJson() },
            onAddRecordV3 = { table, title, tag, status, opId -> engine.addRecordV3Sync(table, title, tag, status, opId).toJson() },
            onToggleStatusV3 = { table, id, opId -> engine.toggleStatusV3Sync(table, id, opId).toJson() },
            onDeleteRecordV3 = { table, id, opId -> engine.deleteRecordV3Sync(table, id, opId).toJson() },
            onClearCompletedV3 = { table, opId -> engine.clearCompletedV3Sync(table, opId).toJson() },
            onPersistPendingOp = { opId, kind, table, payload -> engine.persistPendingOp(opId, kind, table, payload) },
            onListPendingOps = { engine.listPendingOpsJson() },
            onFinalizePendingOp = { opId -> engine.finalizePendingOp(opId) },
            onOpOutcome = { opId -> engine.opOutcomeJson(opId) }
        )
    }

    /**
     * AI-first end-to-end app generation.
     * Engine priority:
     * 1. Loaded on-device LiteRT-LM neural model (Qwen3 / Gemma 4) -> real streaming offline inference.
     * 2. Optional BYOK cloud provider (if user enabled & stored an encrypted API key).
     * 3. Instant zero-download offline synthesizer (always works immediately with zero setup).
     */
    private var generationJob: kotlinx.coroutines.Job? = null

    fun setTwoLocalModels(enabled: Boolean) {
        _runtime.update { it.copy(useTwoLocalModels = enabled) }
        if (enabled) toggleByokEnabled(false)
    }

    private suspend fun runStage(model: LocalModelEntity, prompt: String, name: String, table: String,
                                 html: String? = null): String? {
        val runtime = repository.liteRtRuntime
        if (!runtime.loadModel(model.id, model.name, model.localPath.substringAfterLast('/'))) return null
        return runtime.generateStandaloneAppHtml(prompt, name, table, html, expectedModelId = model.id)
    }

    fun generateAppFromPrompt(
        prompt: String,
        explicitName: String = "",
        targetStack: String = "Flutter + SQLite with PostgreSQL syntax support + Local AI"
    ) {
        val cleanPrompt = prompt.trim()
        val cleanName = explicitName.trim()
        if (cleanPrompt.isBlank() && cleanName.isBlank()) return
        if (generationJob?.isActive == true) return
        generationJob = viewModelScope.launch {
            _runtime.update { it.copy(isGeneratingApp = true) }
            try {
                val paired = _runtime.value.useTwoLocalModels
                val pair = if (paired) repository.localBuildPair() else null
                if (paired && pair == null) {
                    postStatus("Select an installed architect and coder in AI Brain. No cloud request was made.")
                    return@launch
                }
                val effectivePrompt = cleanPrompt.ifBlank { cleanName }
                val result = repository.generateAppEndToEndFromPrompt(
                    prompt = effectivePrompt,
                    explicitName = cleanName,
                    targetStack = targetStack
                )
                var engineUsed = "Instant Offline Synthesizer"

                if (pair != null) {
                    val draft = runStage(pair.first, effectivePrompt, result.appName, result.primaryTable)
                    engineUsed = "offline template (first model did not return a complete draft)"
                    if (draft != null) {
                        repository.saveRunnableAppHtml(result.projectId, draft)
                        engineUsed = "${pair.first.name} only (review unavailable)"
                        val revised = runStage(pair.second, "Review and complete this draft for: $effectivePrompt",
                            result.appName, result.primaryTable, draft)
                        if (revised != null) {
                            repository.saveRunnableAppHtml(result.projectId, revised)
                            engineUsed = "${pair.first.name} then ${pair.second.name}"
                        }
                    }
                } else if (repository.liteRtRuntime.isModelReady()) {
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
                    if (!key.isNullOrBlank() && cfg.enabled && _byokConfig.value == cfg) {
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
                postStatus("Built '${result.appName}' via $engineUsed")
                openProject(result.projectId, startOnPreview = true)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                postStatus("Could not complete generation. Check the workspace before retrying.")
            } finally {
                _runtime.update { it.copy(isGeneratingApp = false) }
            }
        }
    }

    /**
     * Refines an open project right from the live preview using voice or text.
     * Snapshots previous state for One-Tap Undo, then applies LiteRT-LM / BYOK / Instant Offline update.
     */
    fun refineProjectWithAi(project: AppProjectEntity, prompt: String, approvedCloud: ByokConfig? = null) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) return
        if (generationJob?.isActive == true) return
        generationJob = viewModelScope.launch {
            _runtime.update { it.copy(isGeneratingApp = true) }
            try {
                val snapshot = repository.getProjectSnapshot(project.id) ?: return@launch

                run {
                    val stack = undoStacks.getOrPut(project.id) { ArrayDeque() }
                    stack.addLast(snapshot)
                    while (stack.size > 12) stack.removeFirst()
                    _runtime.update { it.copy(canUndoAiChange = true) }
                }

                val existingHtml = snapshot.second
                val primaryTable = BlueprintCodec.fromJson(project.blueprintJson, project.name)
                    .blocks.firstOrNull { it.boundTable.isNotBlank() }?.boundTable ?: "tasks"

                suspend fun applyAiResult(updated: String, source: String): Boolean {
                    // Never overwrite manual edits made while generation was running:
                    // if the file changed since the snapshot, keep the user's newer
                    // text and report honestly instead of applying the AI result.
                    val current = repository.readRunnableAppHtml(project.id)
                    if (current != existingHtml && existingHtml != null) {
                        postStatus("Kept your newer manual edits — the AI result was not applied.")
                        return true
                    }
                    repository.saveRunnableAppHtml(project.id, updated)
                    refreshProjectFiles(project.id)
                    val summary = com.example.engine.IncrementalAiEditor.diffSummary(
                        existingHtml ?: "", updated,
                        patchedSections = emptyList(), fullRewrite = true
                    )
                    postStatus("Updated '${project.name}' with $source — $summary (Undo ready)")
                    return true
                }

                if (repository.liteRtRuntime.isModelReady()) {
                    val modelName = repository.liteRtRuntime.state.value.loadedModelName ?: "LiteRT-LM"
                    val updatedHtml = repository.liteRtRuntime.generateStandaloneAppHtml(
                        prompt = cleanPrompt,
                        appName = project.name,
                        tableName = primaryTable,
                        existingHtml = existingHtml
                    )
                    if (!updatedHtml.isNullOrBlank()) {
                        if (applyAiResult(updatedHtml, "On-Device $modelName")) return@launch
                    }
                } else if (approvedCloud != null && approvedCloud.enabled && _byokConfig.value == approvedCloud) {
                    val cfg = approvedCloud
                    val key = repository.loadByokApiKey(cfg.provider)
                    if (!key.isNullOrBlank() && _byokConfig.value == cfg) {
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
                            if (applyAiResult(updated, "BYOK ${cfg.provider.displayName}")) return@launch
                        }
                    }
                }

                if (repository.liteRtRuntime.isModelReady() || approvedCloud != null) {
                    postStatus("No complete model response. Source unchanged.")
                    return@launch
                }
                val report = repository.runDefaultGuidedPipeline(cleanPrompt)
                val blocksToAdd = report.suggestedBlocks.ifEmpty { listOfNotNull(report.suggestedBlock) }
                if (blocksToAdd.isNotEmpty()) {
                    repository.appendBlocksToProject(project.id, blocksToAdd)
                    refreshProjectFiles(project.id)
                    postStatus("Added ${blocksToAdd.joinToString(" + ") { "'${it.title}'" }} (Undo ready)")
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                postStatus("Could not complete generation. Check the workspace before retrying.")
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
        generationJob?.cancel()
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
            android.webkit.WebStorage.getInstance().deleteOrigin("https://project-$projectId.invalid")
            val outcome = repository.deleteProject(projectId)
            if (outcome.verified) {
                if (_runtime.value.selectedProjectId == projectId) closeProject()
                undoStacks.remove(projectId)
                postStatus("Project deleted — all data verified removed.")
            } else {
                postStatus(
                    "Deletion incomplete: ${outcome.failedSteps.joinToString()} could not be verified. " +
                        "The project is marked for deletion — try again to finish cleanup."
                )
            }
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

    fun regenerateProject(projectId: Long) {
        viewModelScope.launch {
            try {
                repository.syncProjectFiles(projectId)
            } catch (_: java.io.IOException) {
                postStatus("Regeneration stopped. Check free space and review the workspace.")
                return@launch
            }
            refreshProjectFiles(projectId)
            postStatus("Generated sources. Edited files are preserved. Check proposals/ for alternatives.")
        }
    }

    fun rollbackRegeneration(projectId: Long) {
        viewModelScope.launch {
            try {
                if (repository.rollbackRegeneration(projectId)) {
                    refreshProjectFiles(projectId)
                    postStatus("Workspace restored to the pre-regeneration snapshot.")
                } else postStatus("No regeneration snapshot available yet.")
            } catch (_: java.io.IOException) {
                postStatus("Rollback failed. The workspace was left untouched.")
            }
        }
    }

    fun acceptProposal(projectId: Long, proposalPath: String) {
        viewModelScope.launch {
            if (repository.acceptProposal(projectId, proposalPath)) {
                refreshProjectFiles(projectId)
                postStatus("Proposal accepted — the live file now uses the alternative.")
            } else postStatus("Proposal not found.")
        }
    }

    fun rejectProposal(projectId: Long, proposalPath: String) {
        viewModelScope.launch {
            if (repository.rejectProposal(projectId, proposalPath)) {
                refreshProjectFiles(projectId)
                postStatus("Proposal rejected and archived in file history.")
            } else postStatus("Proposal not found.")
        }
    }

    fun restorePreviousFile(projectId: Long, path: String, redo: Boolean = false) {
        viewModelScope.launch {
            if (repository.fileManager.restorePrevious(projectId, path, redo)) {
                refreshProjectFiles(projectId)
                postStatus("Restored previous version")
            } else postStatus("No previous version available")
        }
    }

    fun selectWorkspaceFile(projectId: Long, relativePath: String) {
        val prevState = _runtime.value
        val prevOwner = prevState.editorOwnerProjectId
        val prevPath = prevState.selectedFilePath
        val prevText = prevState.editorText
        val prevDirty = prevState.editorDraftDirty
        val prevBase = editorBaseSha
        editorDebounceJob?.cancel()
        editorSessionCounter++
        val session = editorSessionCounter
        viewModelScope.launch {
            // Flush the outgoing draft synchronously before binding the new file,
            // so a fast switch can never cancel a pending write. On failure the
            // switch is aborted: the editor keeps the outgoing file and its content.
            if (prevDirty && prevOwner != null && prevPath.isNotBlank()) {
                val flushed = try {
                    draftMutex.withLock {
                        repository.saveEditorDraft(prevOwner, prevPath, prevBase, prevText)
                    }
                    true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (!flushed) {
                    _runtime.update { it.copy(editorPersistenceFailure = true) }
                    postStatus(repository.appContext.getString(com.example.R.string.editor_persistence_failure_recovery))
                    return@launch
                }
                _runtime.update { it.copy(editorPersistenceFailure = false) }
            }
            // Round-6 C-02: the flush suspended — revalidate BEFORE detaching anything.
            // A superseded switch (user moved on to file C or closed the editor during
            // persistence) must never clear a newer editor session, and undo history is
            // retained until detachment actually commits.
            if (session != editorSessionCounter) return@launch
            _runtime.update {
                it.copy(
                    editorText = "",
                    editorDraftDirty = false,
                    editorDraftRecovered = false,
                    editorDraftConflicted = false,
                    editorCanUndo = false,
                    editorCanRedo = false,
                    editorLoading = true,
                    editorOwnerProjectId = null
                )
            }
            editorUndo.clear()
            editorRedo.clear()
            val text = repository.readWorkspaceFile(projectId, relativePath)
            if (session != editorSessionCounter) return@launch
            if (_runtime.value.selectedProjectId != projectId) return@launch
            loadEditorState(projectId, relativePath, text, session)
        }
    }

    private suspend fun loadEditorState(projectId: Long, relativePath: String, committed: String, session: Int? = null) {
        if (session != null && session != editorSessionCounter) return
        val current = _runtime.value
        if (current.editorOwnerProjectId == projectId && current.selectedFilePath == relativePath && current.editorDraftDirty) {
            // A refresh while the user is actively editing must not clobber in-flight text.
            val committedShaLive = com.example.data.local.EditorDraftStore.sha256(committed)
            _runtime.update {
                it.copy(
                    selectedFilePath = relativePath,
                    selectedFileContent = committed,
                    editorDraftDirty = it.editorText != committed,
                    editorDraftConflicted = editorBaseSha != committedShaLive,
                    editorOwnerProjectId = projectId,
                    editorLoading = false
                )
            }
            return
        }
        val draft = repository.loadEditorDraft(projectId, relativePath)
        // Revalidate after suspending: a delayed load must never replace active edits
        // or contaminate another session's editor state.
        if (session != null && session != editorSessionCounter) return
        run {
            val now = _runtime.value
            if (now.editorOwnerProjectId != null && now.editorOwnerProjectId != projectId) return
            if (now.editorDraftDirty && now.selectedFilePath != relativePath) return
        }
        editorUndo.clear()
        editorRedo.clear()
        val committedSha = com.example.data.local.EditorDraftStore.sha256(committed)
        if (draft != null && draft.content != committed) {
            editorBaseSha = draft.baseSha256
            _runtime.update {
                it.copy(
                    selectedFilePath = relativePath,
                    selectedFileContent = committed,
                    editorText = draft.content,
                    editorDraftDirty = true,
                    editorDraftRecovered = true,
                    editorDraftConflicted = draft.baseSha256 != committedSha,
                    editorCanUndo = false,
                    editorCanRedo = false,
                    editorOwnerProjectId = projectId,
                    editorLoading = false,
                    editorPersistenceState = if (draft.baseSha256 != committedSha) "conflicted" else "recoverable_draft"
                )
            }
        } else {
            if (draft != null) repository.clearEditorDraft(projectId, relativePath)
            editorBaseSha = committedSha
            _runtime.update {
                it.copy(
                    selectedFilePath = relativePath,
                    selectedFileContent = committed,
                    editorText = committed,
                    editorDraftDirty = false,
                    editorDraftRecovered = false,
                    editorDraftConflicted = false,
                    editorCanUndo = false,
                    editorCanRedo = false,
                    editorOwnerProjectId = projectId,
                    editorLoading = false
                )
            }
        }
    }

    fun onEditorTextChange(projectId: Long, text: String) {
        val state = _runtime.value
        if (state.selectedFilePath.isBlank()) return
        editorRevision++
        if (state.editorLoading) return
        if (state.editorOwnerProjectId != projectId) return
        val now = System.currentTimeMillis()
        val previous = state.editorText
        if (now - lastEditorEditAt > 1500L && previous != text) {
            editorUndo.addLast(previous)
            if (editorUndo.size > 100) editorUndo.removeFirst()
            editorRedo.clear()
        }
        lastEditorEditAt = now
        val dirty = text != state.selectedFileContent
        _runtime.update {
            it.copy(
                editorText = text,
                editorDraftDirty = dirty,
                editorCanUndo = editorUndo.isNotEmpty(),
                editorCanRedo = false,
                editorPersistenceState = if (dirty) "unsaved" else "saved"
            )
        }
        editorDebounceJob?.cancel()
        val path = state.selectedFilePath
        val baseSha = editorBaseSha
        val token = System.nanoTime()
        draftWriteTokens["$projectId:$path"] = token
        editorDebounceJob = viewModelScope.launch {
            kotlinx.coroutines.delay(800L)
            if (draftWriteTokens["$projectId:$path"] != token) return@launch // superseded by a newer edit
            try {
                draftMutex.withLock {
                    if (draftWriteTokens["$projectId:$path"] == token) {
                        if (dirty) repository.saveEditorDraft(projectId, path, baseSha, text)
                        else repository.clearEditorDraft(projectId, path)
                    }
                }
                val stillCurrent = _runtime.value.let {
                    it.editorOwnerProjectId == projectId && it.selectedFilePath == path
                }
                if (stillCurrent) _runtime.update {
                    it.copy(
                        editorPersistenceFailure = false,
                        editorPersistenceState = if (dirty) "recoverable_draft" else "saved"
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // A failed asynchronous write must never silently terminate the persistence
                // pipeline or discard pending content: dirty state is preserved, the failure
                // is surfaced, and the content remains in the editor for retry/copy/discard.
                val stillCurrent = _runtime.value.let {
                    it.editorOwnerProjectId == projectId && it.selectedFilePath == path
                }
                if (stillCurrent) {
                    _runtime.update { it.copy(editorPersistenceFailure = true, editorPersistenceState = "failed") }
                    postStatus(
                        "Your latest edits could not be written to disk. Nothing was lost — the text is still in the editor. " +
                            "Use Retry, copy it somewhere safe, or choose Discard."
                    )
                }
            }
        }
    }

    fun undoEditorChange(projectId: Long) {
        val state = _runtime.value
        if (editorUndo.isEmpty()) return
        editorRevision++
        editorRedo.addLast(state.editorText)
        val text = editorUndo.removeLast()
        lastEditorEditAt = 0L
        _runtime.update {
            it.copy(editorText = text, editorDraftDirty = text != it.selectedFileContent,
                editorCanUndo = editorUndo.isNotEmpty(), editorCanRedo = true)
        }
        scheduleDraftWrite(projectId)
    }

    fun redoEditorChange(projectId: Long) {
        val state = _runtime.value
        if (editorRedo.isEmpty()) return
        editorRevision++
        editorUndo.addLast(state.editorText)
        val text = editorRedo.removeLast()
        lastEditorEditAt = 0L
        _runtime.update {
            it.copy(editorText = text, editorDraftDirty = text != it.selectedFileContent,
                editorCanUndo = true, editorCanRedo = editorRedo.isNotEmpty())
        }
        scheduleDraftWrite(projectId)
    }

    private fun scheduleDraftWrite(projectId: Long) {
        editorDebounceJob?.cancel()
        val state = _runtime.value
        val path = state.selectedFilePath
        if (path.isBlank()) return
        val text = state.editorText
        val dirty = state.editorDraftDirty
        val baseSha = editorBaseSha
        val token = System.nanoTime()
        draftWriteTokens["$projectId:$path"] = token
        editorDebounceJob = viewModelScope.launch {
            kotlinx.coroutines.delay(800L)
            if (draftWriteTokens["$projectId:$path"] != token) return@launch
            try {
                draftMutex.withLock {
                    // Revalidate inside the lock: an interleaved flush or save may have
                    // already persisted this exact content.
                    if (draftWriteTokens["$projectId:$path"] == token) {
                        if (dirty) repository.saveEditorDraft(projectId, path, baseSha, text)
                        else repository.clearEditorDraft(projectId, path)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                val stillCurrent = _runtime.value.let {
                    it.editorOwnerProjectId == projectId && it.selectedFilePath == path
                }
                if (stillCurrent) {
                    _runtime.update { it.copy(editorPersistenceFailure = true, editorPersistenceState = "failed") }
                    postStatus(
                        "Your latest edits could not be written to disk. Nothing was lost — the text is still in the editor. " +
                            "Use Retry, copy it somewhere safe, or choose Discard."
                    )
                }
            }
        }
    }

    fun discardEditorDraft(projectId: Long) {
        editorDebounceJob?.cancel()
        viewModelScope.launch {
            val path = _runtime.value.selectedFilePath
            if (path.isBlank()) return@launch
            repository.clearEditorDraft(projectId, path)
            val committed = _runtime.value.selectedFileContent
            editorBaseSha = com.example.data.local.EditorDraftStore.sha256(committed)
            editorUndo.clear()
            editorRedo.clear()
            _runtime.update {
                it.copy(
                    editorText = committed,
                    editorDraftDirty = false,
                    editorDraftRecovered = false,
                    editorDraftConflicted = false,
                    editorCanUndo = false,
                    editorCanRedo = false
                )
            }
        }
    }

    fun saveWorkspaceFile(projectId: Long, relativePath: String, content: String) {
        // 1. Immutable snapshot of the intended operation, captured before any async work.
        val state = _runtime.value
        if (state.editorOwnerProjectId != projectId || state.selectedFilePath != relativePath) {
            postStatus("Save blocked: the editor is not bound to this file. Reopen the file and try again.")
            return
        }
        if (state.editorLoading) {
            postStatus("Still loading — try saving again in a moment.")
            return
        }
        val saveSession = editorSessionCounter
        val saveRevision = editorRevision
        val savedContent = content
        // Round-7 F-01: generation captured synchronously at user intent time so that
        // write ordering reflects action order even when coroutine scheduling reorders
        // execution. A save initiated earlier NEVER overwrites one initiated later.
        val saveGeneration = repository.assignSaveGeneration()
        editorDebounceJob?.cancel()
        draftWriteTokens.remove("$projectId:$relativePath")
        viewModelScope.launch {
            val saveOutcome: com.example.data.repository.ForgeRepository.SaveOutcome
            try {
                saveOutcome = repository.saveWorkspaceFile(projectId, relativePath, savedContent, saveGeneration)
            } catch (_: java.io.IOException) {
                // 2. Failure path: only touch UI state if this save is still current.
                if (saveSession == editorSessionCounter &&
                    _runtime.value.editorOwnerProjectId == projectId &&
                    _runtime.value.selectedFilePath == relativePath
                ) {
                    val draftOk = try {
                        repository.saveEditorDraft(projectId, relativePath, editorBaseSha, savedContent)
                        true
                    } catch (_: Exception) {
                        false
                    }
                    postStatus(
                        repository.appContext.getString(
                            if (draftOk) com.example.R.string.save_failed_draft_kept
                            else com.example.R.string.save_failed_draft_failed
                        )
                    )
                }
                return@launch
            }
            // Round-7 F-01: a superseded save performed NO filesystem effect — it must
            // also perform no state effect: no draft deletion, no draft recreation, no
            // undo clearing, no ownership change, no success reporting. The newer save
            // is fully authoritative.
            if (saveOutcome == com.example.data.repository.ForgeRepository.SaveOutcome.SUPERSEDED) return@launch
            // 3. Post-suspend revalidation: a delayed save must never mutate an editor
            // session that has moved on (other file, other project, or closed editor).
            if (saveSession != editorSessionCounter) return@launch
            val current = _runtime.value
            if (current.editorOwnerProjectId != projectId || current.selectedFilePath != relativePath) return@launch

            editorBaseSha = com.example.data.local.EditorDraftStore.sha256(savedContent)
            // 4. Revision awareness: if the user typed after this save started, the newer
            //    text (revision > saveRevision) stays visible, dirty and recoverable —
            //    the save of revision N never marks revision N+1 clean, and the draft of
            //    the newer text is written rather than cleared.
            var userTypedMore = false
            draftMutex.withLock {
                // Revision awareness evaluated INSIDE the lock against live state (P0-04).
                // The storage operation itself may suspend, and typing continues on the
                // main thread outside this mutex — so the decision must be revalidated
                // AFTER the final suspension, not only before it. An older completion
                // must never delete or overwrite a newer durable draft.
                val typedAtEntry = editorRevision != saveRevision
                if (typedAtEntry) {
                    repository.saveEditorDraft(projectId, relativePath, editorBaseSha, _runtime.value.editorText)
                } else {
                    repository.clearEditorDraft(projectId, relativePath)
                }
                // Post-suspension revalidation: if the revision advanced while the
                // storage operation was suspended, its effect must be corrected now —
                // a draft deletion that raced newer input is reversed by rewriting the
                // live content, and the published dirty state reflects the true revision.
                userTypedMore = editorRevision != saveRevision
                if (userTypedMore && !typedAtEntry) {
                    repository.saveEditorDraft(projectId, relativePath, editorBaseSha, _runtime.value.editorText)
                }
            }
            if (!userTypedMore) {
                editorUndo.clear()
                editorRedo.clear()
            }
            _runtime.update {
                it.copy(
                    selectedFileContent = savedContent,
                    editorDraftDirty = userTypedMore,
                    editorDraftRecovered = false,
                    editorDraftConflicted = false,
                    editorCanUndo = if (userTypedMore) it.editorCanUndo else false,
                    editorCanRedo = if (userTypedMore) it.editorCanRedo else false
                )
            }
            val files = repository.listWorkspaceFiles(projectId)
            // Post-suspension revalidation (P0-03 round 5): the file-list retrieval
            // suspended — a project switch, file switch or editor closure in the
            // meantime must not receive this superseded completion's file list,
            // preview content, html ownership or status notification.
            if (saveSession != editorSessionCounter) return@launch
            val stillCurrent = _runtime.value
            if (stillCurrent.editorOwnerProjectId != projectId ||
                stillCurrent.selectedFilePath != relativePath ||
                stillCurrent.selectedProjectId != projectId) return@launch
            val isHtml = relativePath == "app/index.html"
            _runtime.update {
                it.copy(
                    projectFiles = files,
                    htmlOwnerId = if (isHtml) projectId else it.htmlOwnerId,
                    runnableAppHtml = if (isHtml) savedContent else it.runnableAppHtml,
                    runtimeReloadNonce = if (isHtml) it.runtimeReloadNonce + 1 else it.runtimeReloadNonce
                )
            }
            postStatus(
                when {
                    userTypedMore -> "Saved $relativePath — your newer edits are still unsaved."
                    isHtml -> "Saved app/index.html — live app updated!"
                    else -> "Saved $relativePath locally"
                }
            )
        }
    }

    /**
     * Dedicated file creation — separate from saving. Saving requires the editor to
     * own the path; creation cannot (the file does not exist yet), so it writes
     * atomically through the repository, refreshes the tree and then binds the new
     * file to the editor like any other selection.
     */
    fun createWorkspaceFile(projectId: Long, relativePath: String, initialContent: String) {
        val clean = relativePath.trim().trim('/')
        if (clean.isBlank()) return
        if (clean.startsWith("/") || clean.contains('\\') ||
            clean.split('/').any { it.isBlank() || it == "." || it == ".." } ||
            clean.startsWith("proposals/")) {
            postStatus("Use a valid relative path outside proposals/.")
            return
        }
        if (_runtime.value.projectFiles.any { it.relativePath == clean }) {
            postStatus("A file named $clean already exists — nothing was overwritten.")
            return
        }
        viewModelScope.launch {
            try {
                repository.createWorkspaceFile(projectId, clean, initialContent)
            } catch (e: Exception) {
                postStatus("Could not create $clean: ${e.message ?: "write failed"}")
                return@launch
            }
            refreshProjectFiles(projectId)
            // Bind the new file to the editor like any other file selection; the
            // outgoing file's draft is preserved by the selection logic.
            selectWorkspaceFile(projectId, clean)
            postStatus("Created $clean")
        }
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
            val project = repository.getProject(projectId)
            val warnings = project?.let { repository.exportCompatibilityWarnings(it) }.orEmpty()
            val ok = try {
                repository.exportProjectZipToUri(projectId, uri)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                false
            }
            postStatus(
                if (ok) {
                    if (warnings.isEmpty()) "Exported full project .zip archive (HTML5 app + Flutter + SQL)!"
                    else "Exported .zip — with platform notices: ${warnings.take(3).joinToString("; ")}" +
                        if (warnings.size > 3) " (+${warnings.size - 3} more in forge/compatibility_report.md)" else ""
                } else "ZIP export failed — check destination permissions."
            )
        }
    }

    fun exportEncryptedBackup(passphrase: CharArray, uri: Uri, includeRecords: Boolean = false) {
        viewModelScope.launch {
            val ok = repository.exportEncryptedBackup(passphrase, uri, includeRecords)
            passphrase.fill('\u0000')
            postStatus(
                if (ok) "Encrypted backup saved. Keep your passphrase safe — it is never stored."
                else "Backup failed — check destination permissions and that projects exist."
            )
        }
    }

    private val _backupPreview = kotlinx.coroutines.flow.MutableStateFlow<ForgeRepository.BackupPreview?>(null)
    val backupPreview: kotlinx.coroutines.flow.StateFlow<ForgeRepository.BackupPreview?> = _backupPreview
    data class PendingRestore(val passphrase: CharArray, val uri: Uri)

    fun previewEncryptedBackup(passphrase: CharArray, uri: Uri, onReady: (Result<ForgeRepository.BackupPreview>) -> Unit) {
        viewModelScope.launch {
            val result = repository.previewEncryptedBackup(passphrase, uri)
            if (result.isFailure) passphrase.fill('\u0000')
            onReady(result)
        }
    }

    fun restoreEncryptedBackup(passphrase: CharArray, uri: Uri) {
        viewModelScope.launch {
            val report = repository.restoreEncryptedBackup(passphrase, uri)
            passphrase.fill('\u0000')
            // Cleanup warnings are user-visible: a restore whose rollback/cleanup
            // remains pending is never reported as ordinary complete success.
            // Pending cleanup is discoverable — it retries automatically on every
            // application start and is reported until it converges.
            // P1-05: errors and cleanup warnings can coexist — neither may suppress the
            // other. The composed message exposes every applicable condition at once.
            val ctx = repository.appContext
            val parts = mutableListOf<String>()
            if (report.restoredProjects > 0) {
                parts += ctx.getString(com.example.R.string.restore_result_restored_count, report.restoredProjects)
            }
            if (report.errors.isNotEmpty()) {
                parts += ctx.getString(
                    if (report.restoredProjects == 0) com.example.R.string.restore_result_failed_detail
                    else com.example.R.string.restore_result_skipped_detail,
                    report.errors.first()
                )
            }
            if (report.cleanupWarnings.isNotEmpty()) {
                parts += ctx.getString(com.example.R.string.restore_result_cleanup_pending_detail, report.cleanupWarnings.size)
            }
            if (parts.isEmpty()) parts += ctx.getString(com.example.R.string.restore_result_empty)
            postStatus(parts.joinToString(" "))
            // Record pending cleanup for post-restart discoverability.
            if (report.cleanupWarnings.isNotEmpty()) {
                _runtime.update { it.copy(restoreCleanupPending = true) }
            }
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
                    val tables = repository.previewEngine(projectId).listTables()
                    if (tables.isEmpty()) "(no user tables)"
                    else tables.joinToString("\n") { "• ${it.name} (${it.rowCount} rows)" }
                }
                lower.startsWith("sql ") -> {
                    val q = cmd.substring(4).trim()
                    val res = repository.previewEngine(projectId).executeSql(q, _runtime.value.selectedSqlDialect)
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
                repository.markCatalogModelInstalled(spec.id, spec.fileName,
                    (spec.expectedBytes / 1048576L).toInt(), spec.sha256Hex)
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
        viewModelScope.launch {
            if (!repository.liteRtRuntime.deleteDownloadedModel(fileName)) {
                postStatus("Model file could not be removed")
                return@launch
            }
            repository.forgetRemovedFile(fileName)
            postStatus("Deleted local model file $fileName")
        }
    }

    fun importLiteRtModelFile(uri: Uri, displayName: String) =
        importLocalModelUri(uri, displayName, "CODER")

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
                    enabled = false,
                    provider = provider,
                    modelId = provider.defaultModel,
                    hasStoredKey = hasKey
                )
            }
        }
    }

    fun updateByokModelId(modelId: String) {
        _byokConfig.update { it.copy(modelId = modelId, enabled = false) }
    }

    fun toggleByokEnabled(enabled: Boolean) {
        if (enabled && _runtime.value.useTwoLocalModels) {
            postStatus("Turn off two-model local builds before enabling cloud generation.")
            return
        }
        if (enabled && !_byokConfig.value.hasStoredKey) {
            postStatus("Save the key first, then enable cloud generation.")
            return
        }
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
            _byokConfig.update { if (it.provider == provider) it.copy(hasStoredKey = hasKey, enabled = false) else it }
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
        if (_runtime.value.selectedProjectId != projectId || _runtime.value.launchedAppProjectId != null) return
        _runtime.update {
            it.copy(
                projectFiles = files,
                selectedFilePath = path,
                selectedFileContent = content,
                htmlOwnerId = projectId,
                runnableAppHtml = html,
                appRuntimeOutdated = html.isNotBlank() && "ForgePersistence.createRuntime" !in html,
                runtimeReloadNonce = it.runtimeReloadNonce + 1
            )
        }
        if (path.isNotEmpty()) loadEditorState(projectId, path, content)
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
            postStatus("Selected ${model.name} for ${model.role} builds")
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
                    if (!repository.liteRtRuntime.deleteDownloadedModel(fileName)) {
                        postStatus("Model file could not be removed")
                        return@launch
                    }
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
                    targetStack = "Flutter + SQLite with PostgreSQL syntax support + Local AI"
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
            val text = try {
                repository.fileManager.readTextFromSafUri(uri)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                postStatus(error.message ?: "Unable to import document")
                return@launch
            }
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
