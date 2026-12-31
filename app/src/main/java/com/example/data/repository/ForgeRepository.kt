package com.example.data.repository

import android.net.Uri
import androidx.room.withTransaction
import com.example.crypto.KeystoreCryptoEngine
import com.example.crypto.LatticeKeyPair
import com.example.crypto.PostQuantumEngine
import com.example.crypto.ZeroKnowledgeEngine
import com.example.data.local.AgentPipelineEntity
import com.example.data.local.AppProjectEntity
import com.example.data.local.FineTuneAdapterEntity
import com.example.data.local.FineTuneSampleEntity
import com.example.data.local.ForgeDatabase
import com.example.data.local.LocalModelEntity
import com.example.data.local.LocalWorkspaceFileManager
import com.example.data.local.SqlDialect
import com.example.data.local.SqlQueryResult
import com.example.data.local.SqlTableInfo
import com.example.data.local.UserSqlEngine
import com.example.data.local.VaultSecretEntity
import com.example.data.local.VectorChunkEntity
import com.example.data.local.VectorDocumentEntity
import com.example.data.local.WorkspaceFileNode
import com.example.engine.AppBlueprint
import com.example.engine.BlueprintCodec
import com.example.engine.ByokCloudAiEngine
import com.example.engine.ByokProvider
import com.example.engine.FlutterCodeGenerator
import com.example.engine.LiteRtLlmRuntime
import com.example.engine.OfflineAiOrchestrator
import com.example.engine.PipelineExecutionReport
import com.example.engine.PipelineStepSpec
import com.example.engine.RagSearchHit
import com.example.engine.UiBlock
import com.example.engine.UiBlockType
import com.example.engine.VectorRagEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Single source of truth for ForgeLocal's local-first architecture.
 * Coordinates Room encrypted metadata storage, user SQLite workbench, vector RAG engine,
 * on-device LiteRT-LM neural runtime, optional BYOK engine, local workspace filesystem, PQC, and ZKP.
 */
class ForgeRepository(
    val appContext: android.content.Context,
    private val db: ForgeDatabase,
    val draftStore: com.example.data.local.EditorDraftStore,
    val sqlEngine: UserSqlEngine,
    val fileManager: LocalWorkspaceFileManager,
    val ragEngine: VectorRagEngine,
    val flutterGenerator: FlutterCodeGenerator,
    val aiOrchestrator: OfflineAiOrchestrator,
    val cryptoEngine: KeystoreCryptoEngine,
    val pqcEngine: PostQuantumEngine,
    val zkpEngine: ZeroKnowledgeEngine,
    val liteRtRuntime: LiteRtLlmRuntime,
    val byokEngine: ByokCloudAiEngine = ByokCloudAiEngine()
) {
    val projects: Flow<List<AppProjectEntity>> = db.projectDao().observeAll()
    val localModels: Flow<List<LocalModelEntity>> = db.localModelDao().observeAll()
    val pipelines: Flow<List<AgentPipelineEntity>> = db.agentPipelineDao().observeAll()
    val vectorDocuments: Flow<List<VectorDocumentEntity>> = db.vectorRagDao().observeDocuments()
    val vectorChunkCount: Flow<Int> = db.vectorRagDao().observeChunkCount()
    val fineTuneSamples: Flow<List<FineTuneSampleEntity>> = db.fineTuneDao().observeSamples()
    val fineTuneAdapters: Flow<List<FineTuneAdapterEntity>> = db.fineTuneDao().observeAdapters()
    val vaultSecrets: Flow<List<VaultSecretEntity>> = db.vaultSecretDao().observeAll()

    private suspend fun reconcileModelFiles() {
        val oldRoot = java.io.File(appContext.filesDir, "local_models")
        val dao = db.localModelDao()
        for (model in dao.getAllSnapshot()) {
            if (!model.isInstalled) continue
            val source = java.io.File(model.localPath)
            if (model.id.startsWith("imported_") && source.parentFile == oldRoot) {
                // Recover interrupted moves deterministically on the next start.
                val target = liteRtRuntime.getModelFile("${model.id}.litertlm")
                if (!target.exists() && source.isFile && !source.renameTo(target)) continue
                if (target.isFile) {
                    dao.updateInstallStatus(model.id, true, target.absolutePath, model.sha256)
                } else {
                    dao.updateInstallStatus(model.id, false, "", "")
                }
            } else if (!liteRtRuntime.getModelFile(source.name).isFile) {
                dao.updateInstallStatus(model.id, false, "", "")
            }
        }
        liteRtRuntime.refreshDownloadedModels()
    }

    suspend fun ensureSeededOfflineWorkspace() = withContext(Dispatchers.IO) {
        fileManager.recoverInterruptedRegenerations()
        resumeIncompleteDeletions()
        reconcileModelFiles()
        val seedPrefs = appContext.getSharedPreferences("forgelocal_seed_state", android.content.Context.MODE_PRIVATE)
        if (seedPrefs.getBoolean("initial_seed_written", false)) return@withContext
        if (db.localModelDao().count() == 0) {
            db.localModelDao().insertAll(defaultLocalModels())
        }
        if (db.projectDao().count() == 0) {
            val starterBlueprint = AppBlueprint(
                appTitle = "FieldOps Offline",
                subtitle = "Offline-first Flutter + SQLite + local RAG mobile app",
                blocks = listOf(
                    UiBlock("blk_hero", UiBlockType.HERO, "FieldOps Offline", "Autonomous full-stack app running locally with Flutter export"),
                    UiBlock("blk_kpi", UiBlockType.METRIC_ROW, "Local Node Telemetry", "Separate local preview database"),
                    UiBlock("blk_form", UiBlockType.SQL_FORM, "Log Field Task", "Persists directly into local SQLite `tasks` table", boundTable = "tasks"),
                    UiBlock("blk_list", UiBlockType.SQL_LIST, "Active Local Tasks", "Live reactive query from sandboxed SQLite", boundTable = "tasks"),
                    UiBlock("blk_rag", UiBlockType.LOCAL_AI_PANEL, "On-Device RAG Copilot", "Queries local vector chunks offline", boundCollection = "architecture"),
                    UiBlock("blk_sec", UiBlockType.PQC_ZKP_BADGE, "Privacy & Encryption", "SQLCipher-encrypted local storage with AES-256 keystore vault")
                )
            )
            val id = db.projectDao().insert(
                AppProjectEntity(
                    name = "FieldOps Offline",
                    description = "Full-stack offline task & knowledge app with Flutter cross-platform codegen, local SQLite, RAG search, and a blueprint checksum.",
                    targetStack = "Flutter (Android/iOS/Desktop) + SQLite + Local RAG",
                    blueprintJson = BlueprintCodec.toJson(starterBlueprint),
                    primaryModelId = "litert_gemma4_e2b",
                    coderModelId = "litert_qwen3_0_6b",
                    embedModelId = "",
                    ragCollection = "architecture",
                    pqcSignedFingerprint = "",
                    zkpEnabled = true
                )
            )
            syncProjectFiles(id)
        }
        if (db.vectorRagDao().documentCount() == 0) {
            ingestDocument(
                title = "ForgeLocal Offline Architecture Spec",
                collection = "architecture",
                content = "ForgeLocal is offline-first: all core features run on-device with no cloud account. Persistent state uses a SQLCipher-encrypted local database and a dedicated user SQL sandbox. Cross-platform delivery generates modular Flutter Dart packages alongside SQL schemas. Vault secrets are additionally encrypted with the Android Keystore AES-256-GCM key. The post-quantum and zero-knowledge modules are experimental learning demos."
            )
            ingestDocument(
                title = "Multi-Model Routing Best Practices",
                collection = "architecture",
                content = "Assign a compact reasoning model such as Gemma 3 2B or Phi-4 Mini for architecture planning, pair it with a specialized coding model like Qwen 2.5 Coder 3B for Flutter and SQLite synthesis, and keep an ultra-fast embedding engine like BGE-Small active for local vector RAG retrieval without cloud latency."
            )
        }
        if (db.agentPipelineDao().count() == 0) {
            db.agentPipelineDao().insert(
                AgentPipelineEntity(
                    name = "Full-Stack Flutter + SQL Builder",
                    description = "Offline plan with retrieval, design, code generation and review templates.",
                    stepsJson = aiOrchestrator.serializePipelineSteps(aiOrchestrator.defaultPipelineSteps())
                )
            )
        }
        if (db.fineTuneDao().sampleCount() == 0) {
            db.fineTuneDao().insertSample(
                FineTuneSampleEntity(
                    adapterName = "flutter_offline_lora_v1",
                    instruction = "Build a privacy-first offline expense ledger in Flutter with local SQLite",
                    expectedOutput = "Create an encrypted local SQLite `expenses` table, Material 3 dashboard and explicit offline export."
                )
            )
            db.fineTuneDao().insertSample(
                FineTuneSampleEntity(
                    adapterName = "flutter_offline_lora_v1",
                    instruction = "Add local vector search to a notes app without cloud APIs",
                    expectedOutput = "Chunk notes into 280-char windows, compute 128-dim L2-normalized local embeddings, store in SQLite, and retrieve Top-K via cosine similarity."
                )
            )
        }
        seedPrefs.edit().putBoolean("initial_seed_written", true).apply()
    }

    // --- Projects & Full-Stack Files ---

    suspend fun createProject(
        name: String,
        description: String,
        targetStack: String,
        startBlank: Boolean = false
    ): Long =
        withContext(Dispatchers.IO) {
            val rawSlug = name.lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(24)
            val safePrefix = if (rawSlug.isBlank() || rawSlug.first().isDigit()) "app_$rawSlug" else rawSlug
            val projectTable = "${safePrefix}_entries"

            val starterBlocks = if (startBlank) {
                emptyList()
            } else {
                buildStarterBlocksForTopic(
                    name = name,
                    description = description,
                    projectTable = projectTable
                )
            }

            val blueprint = AppBlueprint(
                appTitle = name,
                subtitle = description.ifBlank { "Offline Sovereign App" },
                blocks = starterBlocks
            )
            val models = db.localModelDao().getAllSnapshot()
            val archId = models.firstOrNull { it.role == "ARCHITECT" && it.isActiveForRole }?.id ?: "litert_gemma4_e2b"
            val coderId = models.firstOrNull { it.role == "CODER" && it.isActiveForRole }?.id ?: "litert_qwen3_0_6b"
            val embedId = models.firstOrNull { it.role == "EMBEDDING" && it.isActiveForRole }?.id ?: ""

            val newId = db.projectDao().insert(
                AppProjectEntity(
                    name = name,
                    description = description.ifBlank { "Offline full-stack mobile app" },
                    targetStack = targetStack,
                    blueprintJson = BlueprintCodec.toJson(blueprint),
                    primaryModelId = archId,
                    coderModelId = coderId,
                    embedModelId = embedId,
                    ragCollection = "architecture"
                )
            )
            syncProjectFiles(newId)
            newId
        }

    private fun buildStarterBlocksForTopic(
        name: String,
        description: String,
        projectTable: String
    ): List<UiBlock> {
        val context = "$name $description".lowercase()
        val (formTitle, formSub, listTitle, listSub) = when {
            listOf("adhd", "focus", "mood", "anxiety", "calm", "wellness", "symptom").any { context.contains(it) } ->
                Quad(
                    "Log a Check-In",
                    "Capture a quick thought, focus win, or reminder",
                    "Recent Check-Ins",
                    "Your saved check-ins appear here live"
                )
            listOf("habit", "journal", "diary", "daily").any { context.contains(it) } ->
                Quad(
                    "Log Today's Entry",
                    "Write a quick check-in saved privately on your phone",
                    "Saved Entries",
                    "Your journal history updates automatically"
                )
            listOf("hr", "business", "team", "employee", "staff", "client", "crm").any { context.contains(it) } ->
                Quad(
                    "Add a Record",
                    "Save a new team or business record offline",
                    "Saved Records",
                    "Your records stay organized and searchable"
                )
            listOf("budget", "expense", "money", "finance", "bill").any { context.contains(it) } ->
                Quad(
                    "Log an Expense",
                    "Track spending privately with no cloud account",
                    "Recent Expenses",
                    "Your logged expenses appear here live"
                )
            listOf("grocery", "shopping", "inventory", "home", "pantry").any { context.contains(it) } ->
                Quad(
                    "Add an Item",
                    "Quickly add something to your offline list",
                    "Saved Items",
                    "Everything you've added appears here live"
                )
            listOf("study", "note", "book", "class", "learn").any { context.contains(it) } ->
                Quad(
                    "Add a Study Note",
                    "Save a key idea or reminder on your phone",
                    "Saved Notes",
                    "Review your saved notes anytime offline"
                )
            else ->
                Quad(
                    "Add to $name",
                    "Type and save a new item privately on your phone",
                    "$name Items",
                    "Everything you save appears here live"
                )
        }
        return listOf(
            UiBlock(
                id = "blk_hero",
                type = UiBlockType.HERO,
                title = name,
                subtitle = description.ifBlank { "Private offline app built right on your phone" }
            ),
            UiBlock(
                id = "blk_form",
                type = UiBlockType.SQL_FORM,
                title = formTitle,
                subtitle = formSub,
                boundTable = projectTable
            ),
            UiBlock(
                id = "blk_list",
                type = UiBlockType.SQL_LIST,
                title = listTitle,
                subtitle = listSub,
                boundTable = projectTable
            ),
            UiBlock(
                id = "blk_sec",
                type = UiBlockType.PQC_ZKP_BADGE,
                title = "Private & Encrypted",
                subtitle = "SQLCipher-encrypted storage + AES-256 keystore vault"
            )
        )
    }

    private data class Quad(val a: String, val b: String, val c: String, val d: String)

    data class GeneratedProjectResult(
        val projectId: Long,
        val appName: String,
        val sectionCount: Int,
        val primaryTable: String,
        val summary: String
    )

    /**
     * End-to-end on-device AI app generation:
     * 1. Queries local Vector RAG & active encrypted LoRA adapter.
     * 2. Runs OfflineAiOrchestrator.generateFullAppPlan to synthesize tailored multi-section UI + PostgreSQL DDL.
     * 3. Provisions the local SQL table, persists the project, generates cross-platform Flutter files, and prepares a source archive.
     */
    suspend fun generateAppEndToEndFromPrompt(
        prompt: String,
        explicitName: String = "",
        targetStack: String = "Flutter + SQLite with PostgreSQL syntax support + Local AI"
    ): GeneratedProjectResult = withContext(Dispatchers.IO) {
        val models = db.localModelDao().getAllSnapshot()
        val ragHits = searchVectors(prompt, collection = null, topK = 3)
        val loadedLora = loadActiveLoraAdapter()

        val plan = aiOrchestrator.generateFullAppPlan(
            prompt = prompt,
            explicitName = explicitName,
            installedModels = models,
            ragHits = ragHits,
            loadedLoraAdapter = loadedLora
        )

        val archId = models.firstOrNull { it.role == "ARCHITECT" && it.isActiveForRole }?.id ?: "litert_gemma4_e2b"
        val coderId = models.firstOrNull { it.role == "CODER" && it.isActiveForRole }?.id ?: "litert_qwen3_0_6b"
        val embedId = models.firstOrNull { it.role == "EMBEDDING" && it.isActiveForRole }?.id ?: ""

        val newId = db.projectDao().insert(
            AppProjectEntity(
                name = plan.appName,
                description = plan.description,
                targetStack = targetStack,
                blueprintJson = BlueprintCodec.toJson(plan.blueprint),
                primaryModelId = archId,
                coderModelId = coderId,
                embedModelId = embedId,
                ragCollection = "architecture"
            )
        )
        syncProjectFiles(newId)

        GeneratedProjectResult(
            projectId = newId,
            appName = plan.appName,
            sectionCount = plan.blueprint.blocks.size,
            primaryTable = plan.primaryTableName,
            summary = plan.generationSummary
        )
    }

    suspend fun updateProjectBlueprint(projectId: Long, blueprint: AppBlueprint) =
        withContext(Dispatchers.IO) {
            val existing = db.projectDao().getById(projectId) ?: return@withContext
            val updated = existing.copy(
                blueprintJson = BlueprintCodec.toJson(blueprint),
                updatedAt = System.currentTimeMillis()
            )
            db.projectDao().update(updated)
            syncProjectFiles(projectId)
        }

    suspend fun appendBlocksToProject(projectId: Long, blocks: List<UiBlock>) =
        withContext(Dispatchers.IO) {
            val existing = db.projectDao().getById(projectId) ?: return@withContext
            val bp = BlueprintCodec.fromJson(existing.blueprintJson, existing.name)
            val updated = bp.copy(blocks = bp.blocks + blocks)
            db.projectDao().update(
                existing.copy(
                    blueprintJson = BlueprintCodec.toJson(updated),
                    updatedAt = System.currentTimeMillis()
                )
            )
            syncProjectFiles(projectId)
        }

    suspend fun updateProjectModels(
        projectId: Long,
        architectId: String,
        coderId: String,
        embedId: String
    ) = withContext(Dispatchers.IO) {
        val existing = db.projectDao().getById(projectId) ?: return@withContext
        db.projectDao().update(
            existing.copy(
                primaryModelId = architectId,
                coderModelId = coderId,
                embedModelId = embedId,
                updatedAt = System.currentTimeMillis()
            )
        )
        syncProjectFiles(projectId)
    }

    // Preview HTML has no access to the studio workbench, notes, or tuning samples.
    private val previews = mutableMapOf<Long, UserSqlEngine>()

    @Synchronized
    fun previewEngine(id: Long): UserSqlEngine =
        previews.getOrPut(id) { UserSqlEngine(appContext, projectId = id) }

    enum class ProjectDeletionState(val dbValue: String) {
        ACTIVE("active"),
        PENDING_DELETION("pending_deletion"),
        DELETING("deleting"),
        DELETION_INCOMPLETE("deletion_incomplete"),
        DELETED("deleted")
    }

    data class DeletionOutcome(
        val verified: Boolean,
        val failedSteps: List<String>
    )

    /**
     * Verified deletion lifecycle: pending -> deleting -> (deleted | deletion_incomplete).
     * The project row is removed only after every cleanup step is verified; otherwise the
     * row stays with state deletion_incomplete so cleanup can be retried and the user is
     * never told something was deleted when it was not.
     */
    suspend fun deleteProject(projectId: Long): DeletionOutcome = withContext(Dispatchers.IO) {
        db.projectDao().updateDeletionState(projectId, ProjectDeletionState.PENDING_DELETION.dbValue)
        db.projectDao().updateDeletionState(projectId, ProjectDeletionState.DELETING.dbValue)
        val failed = mutableListOf<String>()

        synchronized(this@ForgeRepository) { previews.remove(projectId)?.close() }
        appContext.deleteDatabase("preview_$projectId.db")
        // Complete deletion accounting: SQLite sidecars and migration leftovers of the
        // project database. A plaintext migration backup surviving deletion would leak
        // unencrypted copies of user records indefinitely.
        val dbDir = appContext.getDatabasePath("preview_$projectId.db").parentFile
        listOf(
            "preview_$projectId.db",
            "preview_$projectId.db-wal",
            "preview_$projectId.db-shm",
            "preview_$projectId.db-journal",
            "preview_$projectId.db.pre-encryption-backup",
            "preview_$projectId.db.migration-tmp",
            "preview_$projectId.db.migration-completed-at",
            "preview_$projectId.db.migrated-plaintext"
        ).forEach { name ->
            dbDir?.let { java.io.File(it, name).takeIf { f -> f.exists() }?.delete() }
        }
        if (appContext.getDatabasePath("preview_$projectId.db").exists()) {
            failed.add("preview database")
        }
        if (dbDir != null && java.io.File(dbDir, "preview_$projectId.db.pre-encryption-backup").exists()) {
            failed.add("plaintext migration backup")
        }

        val cleanup = fileManager.deleteProjectStorage(projectId)
        if (!cleanup.workspaceGone) failed.add("workspace files")
        if (!cleanup.historyGone) failed.add("file history")
        if (!cleanup.generatedStateGone) failed.add("generation state")
        if (!cleanup.snapshotsGone) failed.add("snapshots")
        if (!cleanup.stagingGone) failed.add("staging areas")

        draftStore.clearProject(projectId)
        val draftsGone = draftStore.listDrafts(projectId).isEmpty()
        if (!draftsGone) failed.add("editor drafts")

        if (failed.isEmpty()) {
            db.projectDao().deleteById(projectId)
            if (db.projectDao().getById(projectId) != null) {
                failed.add("project record")
            }
        }

        if (failed.isEmpty()) {
            writeDeletionAudit(projectId)
            DeletionOutcome(verified = true, failedSteps = emptyList())
        } else {
            db.projectDao().updateDeletionState(
                projectId,
                ProjectDeletionState.DELETION_INCOMPLETE.dbValue,
                "Unverified cleanup: ${failed.joinToString()}"
            )
            DeletionOutcome(verified = false, failedSteps = failed)
        }
    }

    /**
     * Resume any deletion interrupted by process death. Idempotent: re-running
     * deleteProject on an already-cleaned project verifies as deleted because every
     * verification step checks for absence.
     */
    suspend fun resumeIncompleteDeletions(): List<Long> = withContext(Dispatchers.IO) {
        val ids = db.projectDao().idsWithIncompleteDeletion()
        ids.forEach { deleteProject(it) }
        ids
    }

    private fun writeDeletionAudit(projectId: Long) {
        try {
            val dir = java.io.File(appContext.noBackupFilesDir, "deletion_audit").apply { mkdirs() }
            java.io.File(dir, "$projectId-${System.currentTimeMillis()}.txt")
                .writeText("projectId=$projectId deletedAt=${System.currentTimeMillis()} verified=true")
        } catch (_: Exception) {
            // Audit is best-effort; deletion itself is already verified.
        }
    }

    suspend fun syncProjectFiles(projectId: Long): Map<String, String> = withContext(Dispatchers.IO) {
        val project = db.projectDao().getById(projectId) ?: return@withContext emptyMap()
        if (project.deletionState != ProjectDeletionState.ACTIVE.dbValue) return@withContext emptyMap()
        val blueprint = BlueprintCodec.fromJson(project.blueprintJson, project.name)
        val models = db.localModelDao().getAllSnapshot()
        val archName = models.find { it.id == project.primaryModelId }?.name ?: "Gemma 3 2B"
        val coderName = models.find { it.id == project.coderModelId }?.name ?: "Qwen 2.5 Coder 3B"
        val embedName = models.find { it.id == project.embedModelId }?.name ?: "BGE-Small v1.5"
        val generated = flutterGenerator.generateFullStackProject(
            project = project,
            blueprint = blueprint,
            architectModelName = archName,
            coderModelName = coderName,
            embedModelName = embedName
        )
        fileManager.stagedWriteProjectFiles(projectId, generated)
        generated
    }

    suspend fun readRunnableAppHtml(projectId: Long): String = withContext(Dispatchers.IO) {
        val existing = fileManager.readSingleFile(projectId, "app/index.html")
        if (existing.isNotBlank()) return@withContext existing
        val generated = syncProjectFiles(projectId)
        generated["app/index.html"].orEmpty()
    }

    suspend fun saveRunnableAppHtml(projectId: Long, html: String) = withContext(Dispatchers.IO) {
        fileManager.writeSingleFile(projectId, "app/index.html", html)
    }

    suspend fun rollbackRegeneration(projectId: Long): Boolean =
        fileManager.rollbackRegeneration(projectId)

    suspend fun hasRollbackSnapshot(projectId: Long): Boolean =
        fileManager.hasRollbackSnapshot(projectId)

    suspend fun acceptProposal(projectId: Long, proposalPath: String): Boolean =
        fileManager.acceptProposal(projectId, proposalPath)

    suspend fun rejectProposal(projectId: Long, proposalPath: String): Boolean =
        fileManager.rejectProposal(projectId, proposalPath)

    suspend fun recoverInterruptedRegenerations() =
        fileManager.recoverInterruptedRegenerations()

    suspend fun getProject(projectId: Long): AppProjectEntity? = withContext(Dispatchers.IO) {
        db.projectDao().getById(projectId)
    }

    suspend fun getProjectSnapshot(projectId: Long): Pair<String, String>? = withContext(Dispatchers.IO) {
        val project = db.projectDao().getById(projectId) ?: return@withContext null
        val html = readRunnableAppHtml(projectId)
        project.blueprintJson to html
    }

    suspend fun restoreProjectSnapshot(projectId: Long, blueprintJson: String, appHtml: String) =
        withContext(Dispatchers.IO) {
            val existing = db.projectDao().getById(projectId) ?: return@withContext
            db.projectDao().update(
                existing.copy(
                    blueprintJson = blueprintJson,
                    updatedAt = System.currentTimeMillis()
                )
            )
            syncProjectFiles(projectId)
            if (appHtml.isNotBlank()) {
                fileManager.writeSingleFile(projectId, "app/index.html", appHtml)
            }
        }

    suspend fun ensureProjectFilesExist(projectId: Long) = withContext(Dispatchers.IO) {
        val existing = fileManager.readSingleFile(projectId, "app/index.html")
        if (existing.isBlank()) {
            syncProjectFiles(projectId)
        }
    }

    /** Test-only suspension boundary invoked inside real file-list retrieval (round 5, P0-03). */
    var workspaceListTestHook: (suspend () -> Unit)? = null

    suspend fun listWorkspaceFiles(projectId: Long): List<WorkspaceFileNode> {
        workspaceListTestHook?.invoke()
        return fileManager.listProjectFiles(projectId)
    }

    suspend fun readWorkspaceFile(projectId: Long, relativePath: String): String =
        fileManager.readSingleFile(projectId, relativePath)

    /**
     * Writes of any kind are refused for projects that are pending deletion or whose
     * deletion is incomplete: a late write must never recreate content that deletion
     * already removed or is about to remove.
     */
    suspend fun isProjectWriteBlocked(projectId: Long): Boolean {
        val state = db.projectDao().deletionState(projectId) ?: return true
        return state != ProjectDeletionState.ACTIVE.dbValue
    }

    private suspend fun requireWritable(projectId: Long) {
        if (isProjectWriteBlocked(projectId)) {
            throw java.io.IOException("This project is being deleted — writes are blocked.")
        }
    }

    /** Test-only suspension boundary inside real committed-file writes (round-6 C-03). */
    var workspaceWriteTestHook: (suspend () -> Unit)? = null

    /** Round-7 F-01: outcome of an explicit workspace save. */
    enum class SaveOutcome { COMMITTED, SUPERSEDED }

    /**
     * Round-7 F-01: authoritative write ordering for explicit workspace saves.
     *
     * Every explicit save carries a monotonically increasing generation assigned at
     * save INITIATION (user-intent order), never at write-execution time. Writes are
     * serialized per (project, file) through a process-wide mutex; inside the critical
     * section a write whose generation is not newer than the highest already-committed
     * generation for that file is SUPERSEDED and performs no filesystem effect at all.
     *
     * This protects the actual persisted file — including the final replacement —
     * regardless of asynchronous completion order: when revision A's save is suspended
     * mid-operation while revision B's save commits, A's later resumption can never
     * replace B's newer committed content, delete its draft or report false success.
     *
     * The registries are process-wide (companion) so independent repository instances
     * coordinate — matching the round-6 C-04 rollback/activation design. Generations
     * do not need cross-process durability because in-flight asynchronous saves die
     * with the process that initiated them.
     */
    suspend fun saveWorkspaceFile(projectId: Long, relativePath: String, content: String): SaveOutcome {
        return saveWorkspaceFile(projectId, relativePath, content, nextSaveGeneration())
    }

    suspend fun saveWorkspaceFile(projectId: Long, relativePath: String, content: String, generation: Long): SaveOutcome {
        requireWritable(projectId)
        workspaceWriteTestHook?.invoke()
        val key = "$projectId:$relativePath"
        return saveWriteMutex(key).withLock {
            val committed = committedSaveGenerations[key] ?: Long.MIN_VALUE
            if (generation <= committed) {
                SaveOutcome.SUPERSEDED
            } else {
                fileManager.writeSingleFile(projectId, relativePath, content)
                committedSaveGenerations[key] = generation
                SaveOutcome.COMMITTED
            }
        }
    }

    /** Monotonically ordered save generation — process-wide so ordering reflects
     * initiation order across every editor and repository instance. Callers that
     * launch asynchronous work MUST capture the generation synchronously at user
     * intent time (before launching), so ordering reflects user action order rather
     * than coroutine scheduling order. */
    fun assignSaveGeneration(): Long = saveGenerationCounter.incrementAndGet()

    private fun nextSaveGeneration(): Long = saveGenerationCounter.incrementAndGet()

    private fun saveWriteMutex(key: String): kotlinx.coroutines.sync.Mutex =
        saveWriteMutexes.getOrPut(key) { kotlinx.coroutines.sync.Mutex() }

    /** Create a new workspace file, failing rather than overwriting an existing one. */
    suspend fun createWorkspaceFile(projectId: Long, relativePath: String, content: String) {
        requireWritable(projectId)
        fileManager.createSingleFile(projectId, relativePath, content)
    }

    /** Test-only fault injection: when true, draft writes fail as if the storage layer errored. */
    @Volatile
    var editorDraftWriteFaultInjection: Boolean = false

    /**
     * Deterministic concurrency test boundary (P0-04): when set, invoked at the exact
     * persistence boundary inside draft write/clear operations, BEFORE the storage
     * effect. Production never sets this — it exists so instrumented tests can suspend
     * the operation at a controlled point and interleave user input deterministically
     * rather than relying on arbitrary delays. The hook receives "write" or "clear".
     */
    @Volatile
    var editorPersistenceTestHook: (suspend (operation: String) -> Unit)? = null

    suspend fun saveEditorDraft(projectId: Long, relativePath: String, baseSha256: String, content: String) {
        requireWritable(projectId)
        if (editorDraftWriteFaultInjection) throw java.io.IOException("injected draft write fault")
        editorPersistenceTestHook?.invoke("write")
        draftStore.saveDraft(projectId, relativePath, baseSha256, content)
    }

    /** Non-suspending variant for process-teardown flushing only — never call from the UI thread. */
    fun saveEditorDraftBlocking(projectId: Long, relativePath: String, baseSha256: String, content: String) {
        draftStore.writeDraft(projectId, relativePath, baseSha256, content)
    }

    suspend fun loadEditorDraft(projectId: Long, relativePath: String) =
        draftStore.loadDraft(projectId, relativePath)

    suspend fun listEditorDrafts(projectId: Long) = draftStore.listDrafts(projectId)

    suspend fun clearEditorDraft(projectId: Long, relativePath: String) {
        editorPersistenceTestHook?.invoke("clear")
        draftStore.clearDraft(projectId, relativePath)
    }

    suspend fun clearEditorDraftsForProject(projectId: Long) =
        draftStore.clearProject(projectId)

    suspend fun deleteWorkspaceFile(projectId: Long, relativePath: String): Boolean {
        requireWritable(projectId)
        return fileManager.deleteSingleFile(projectId, relativePath)
    }

    suspend fun exportProjectBundleToUri(projectId: Long, uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val project = db.projectDao().getById(projectId) ?: return@withContext false
            val fileMap = fileManager.snapshotForExport(projectId)
            fileMap.putIfAbsent("forge/blueprint.json", project.blueprintJson)
            val blueprint = BlueprintCodec.fromJson(project.blueprintJson, project.name)
            fileMap["forge/app_spec.json"] = com.example.engine.AppSpecification.toSpecJson(blueprint, projectId)
            fileMap["forge/compatibility_report.md"] = com.example.engine.AppSpecification.compatibilityReportMarkdown(blueprint)
            val bundle = flutterGenerator.buildExportBundleText(project.name, fileMap)
            fileManager.writeBundleToSafUri(uri, bundle)
        }

    fun exportCompatibilityWarnings(project: AppProjectEntity): List<String> {
        val blueprint = BlueprintCodec.fromJson(project.blueprintJson, project.name)
        return com.example.engine.AppSpecification.Platform.entries
            .filter { it != com.example.engine.AppSpecification.Platform.STUDIO_PREVIEW }
            .flatMap { platform -> com.example.engine.AppSpecification.analyzeExport(blueprint, platform) }
            .distinctBy { it.blockId to it.platform }
            .map { "'${it.blockTitle}' is ${it.support.label} on ${it.platform.label}" }
    }

    private val backupManager = com.example.data.local.PortableBackupManager(appContext)
    private val restoreJournal = com.example.data.local.RestoreJournal(appContext)
    private val cleanupLedger = com.example.data.local.RestorationCleanupLedger(appContext)

    /** Write an encrypted portable backup of all active projects to a user-chosen location. */
    /**
     * Byte-level core of the production export pathway. exportEncryptedBackup(uri) is a
     * thin wrapper around this; instrumented tests exercise this function directly so the
     * exact production backup construction is verified end-to-end.
     */
    /**
     * Assemble backup entries. Records are attached as a STREAMING writer — rows flow
     * from the database cursor through the ZIP and cipher without ever materializing
     * the complete records document in memory. A failed read still aborts the whole
     * backup loudly: the writer throws mid-stream and nothing valid-looking is produced.
     */
    private suspend fun assembleBackupEntries(includeRecords: Boolean): List<com.example.data.local.PortableBackupManager.BackupEntry>? {
        val projects = db.projectDao().getAllSnapshot()
            .filter { it.deletionState == "active" }
        if (projects.isEmpty()) return null
        return projects.map { project ->
            var recordsWriter: ((java.io.Writer) -> String?)? = null
            if (includeRecords) {
                recordsWriter = { writer ->
                    val inventory = try {
                        previewEngine(project.id).writeBackupJsonBlocking(writer)
                    } catch (e: Exception) {
                        throw java.io.IOException(
                            "Complete backup aborted: records of '${project.name}' could not be read (${e.message}). Nothing was written."
                        )
                    }
                    org.json.JSONArray().apply {
                        inventory.forEach { inv ->
                            put(org.json.JSONObject().apply {
                                put("table", inv.table); put("rowCount", inv.rowCount)
                            })
                        }
                    }.toString()
                }
            }
            com.example.data.local.PortableBackupManager.BackupEntry(
                name = project.name,
                description = project.description,
                blueprintJson = project.blueprintJson,
                targetStack = project.targetStack,
                files = emptyMap(),
                workspaceRoot = fileManager.getProjectDir(project.id),
                proposalIntentsJson = fileManager.exportProposalIntentsJson(project.id),
                recordsWriter = recordsWriter
            )
        }
    }

    suspend fun buildEncryptedBackupBytes(passphrase: CharArray, includeRecords: Boolean = false): ByteArray? = withContext(Dispatchers.IO) {
        val entries = assembleBackupEntries(includeRecords) ?: return@withContext null
        backupManager.buildBackup(passphrase, entries)
    }

    data class BackupExportResult(
        val code: com.example.data.local.PortableBackupManager.BackupResultCode,
        val detail: String = ""
    ) {
        val success: Boolean get() = code == com.example.data.local.PortableBackupManager.BackupResultCode.SUCCESS
    }

    suspend fun exportEncryptedBackup(passphrase: CharArray, uri: Uri, includeRecords: Boolean = false): Boolean =
        exportEncryptedBackupTyped(passphrase, uri, includeRecords).success

    /** Typed export outcome: every failure is a classified, translatable reason. */
    suspend fun exportEncryptedBackupTyped(passphrase: CharArray, uri: Uri, includeRecords: Boolean = false): BackupExportResult = withContext(Dispatchers.IO) {
        try {
            // Streaming production path: rows flow database → zip → cipher → destination
            // without the complete backup ever being resident in memory.
            val entries = try {
                assembleBackupEntries(includeRecords)
            } catch (e: java.io.IOException) {
                return@withContext BackupExportResult(
                    com.example.data.local.PortableBackupManager.BackupResultCode.READ_FAILED, e.message ?: ""
                )
            } ?: return@withContext BackupExportResult(com.example.data.local.PortableBackupManager.BackupResultCode.NO_PROJECTS)
            val stream = appContext.contentResolver.openOutputStream(uri)
                ?: return@withContext BackupExportResult(com.example.data.local.PortableBackupManager.BackupResultCode.WRITE_FAILED, "destination could not be opened")
            try {
                stream.use { backupManager.buildBackupStreaming(passphrase, entries, it) }
            } catch (e: java.io.IOException) {
                val isRead = e.message?.contains("could not be read") == true
                return@withContext BackupExportResult(
                    if (isRead) com.example.data.local.PortableBackupManager.BackupResultCode.READ_FAILED
                    else com.example.data.local.PortableBackupManager.BackupResultCode.WRITE_FAILED,
                    e.message ?: ""
                )
            }
            BackupExportResult(com.example.data.local.PortableBackupManager.BackupResultCode.SUCCESS)
        } finally {
            // Passphrase hygiene: the caller-owned array is zeroed on every exit path.
            passphrase.fill('\u0000')
        }
    }

    /** Byte-level core of the production restore pathway (see buildEncryptedBackupBytes). */
    suspend fun restoreEncryptedBackupBytes(passphrase: CharArray, container: ByteArray): com.example.data.local.PortableBackupManager.RestoreReport =
        withContext(Dispatchers.IO) {
            restoreParsedBackup(passphrase, container)
        }

    suspend fun restoreEncryptedBackup(passphrase: CharArray, uri: Uri): com.example.data.local.PortableBackupManager.RestoreReport =
        withContext(Dispatchers.IO) {
            // Streaming production path: the container decrypts chunk-by-chunk through
            // a temp file — the plaintext of the whole backup is never resident in memory.
            val parsed = try {
                val stream = appContext.contentResolver.openInputStream(uri)
                    ?: return@withContext com.example.data.local.PortableBackupManager.RestoreReport(0, 0, listOf("Could not read the chosen file"))
                stream.use { backupManager.parseBackupStreaming(passphrase, it) }
            } catch (e: javax.crypto.AEADBadTagException) {
                return@withContext com.example.data.local.PortableBackupManager.RestoreReport(0, 0, listOf("Wrong passphrase or corrupted backup"))
            } catch (e: IllegalArgumentException) {
                return@withContext com.example.data.local.PortableBackupManager.RestoreReport(0, 0, listOf("Not a valid PocketForge backup: ${e.message}"))
            } catch (e: Exception) {
                return@withContext com.example.data.local.PortableBackupManager.RestoreReport(0, 0, listOf("Could not read the chosen file"))
            }
            try {
                restoreParsedEntries(parsed)
            } finally {
                // Extraction staging is temporary working storage: always released,
                // and stale areas from interrupted restores are swept on next parse.
                parsed.cleanup()
            }
        }

    private suspend fun restoreParsedBackup(passphrase: CharArray, container: ByteArray): com.example.data.local.PortableBackupManager.RestoreReport =
        withContext(Dispatchers.IO) {
            val parsed = try {
                backupManager.parseBackup(passphrase, container)
            } catch (e: javax.crypto.AEADBadTagException) {
                return@withContext com.example.data.local.PortableBackupManager.RestoreReport(0, 0, listOf("Wrong passphrase or corrupted backup"))
            } catch (e: Exception) {
                return@withContext com.example.data.local.PortableBackupManager.RestoreReport(0, 0, listOf("Not a valid PocketForge backup: ${e.message}"))
            }
            try {
                restoreParsedEntries(parsed)
            } finally {
                // Byte-array parses extract to disk exactly like streaming parses:
                // staging is temporary working storage and must always be released.
                parsed.cleanup()
            }
        }

    /**
     * Restore an encrypted backup. Every entry becomes a NEW project — existing
     * projects are never overwritten. The original blueprint is restored into the
     * project row (the visual editor reproduces the backed-up state), files are
     * written before activation, and any failure rolls the project back completely:
     * no partially restored project ever appears as a successful import.
     */
    private suspend fun restoreParsedEntries(parsed: com.example.data.local.PortableBackupManager.ParsedBackup): com.example.data.local.PortableBackupManager.RestoreReport =
        withContext(Dispatchers.IO) {
            // Validation gate: any checksum/missing-file error refuses the whole import
            // rather than silently producing incomplete projects.
            if (parsed.checksumErrors.isNotEmpty()) {
                return@withContext com.example.data.local.PortableBackupManager.RestoreReport(
                    0, parsed.entries.size,
                    listOf("Backup validation failed: ${parsed.checksumErrors.first()}" + 
                        if (parsed.checksumErrors.size > 1) " (+${parsed.checksumErrors.size - 1} more)" else "")
                )
            }
            var restored = 0
            val errors = mutableListOf<String>()
        val cleanupWarnings = mutableListOf<String>()
            var skipped = 0
            parsed.entries.forEach { entry ->
                var newId: Long? = null
                var activated = false
                try {
                    maybeInjectFault("before_project_insertion")
                    com.example.data.local.MutationTestCheckpoints.hit("before_project_insertion")
                    newId = insertRestoredProject(entry)
                    maybeInjectFault("after_project_insertion")
                    com.example.data.local.MutationTestCheckpoints.hit("after_project_insertion")
                    // Durable lifecycle journal: recorded BEFORE any mutation so an
                    // interrupted restore is rolled back on next startup.
                    maybeInjectFault("before_journal_creation")
                    com.example.data.local.MutationTestCheckpoints.hit("before_journal_creation")
                    restoreJournal.beginRestore(newId!!, entry.name)
                    maybeInjectFault("after_journal_creation")
                    com.example.data.local.MutationTestCheckpoints.hit("after_journal_creation")
                    // Write files into the fresh workspace. No scaffold is generated:
                    // the workspace starts empty and receives exactly the backed-up files.
                    // Internal proposal files go through their dedicated restoration
                    // channel so workspace ownership stays consistent after restore.
                    // Workspace restoration is file-backed when the streaming parser
                    // produced it: each file is read individually from the extraction
                    // staging area — memory is bounded by the largest single file,
                    // never by the whole workspace (P1-08).
                    val workspacePaths: List<String> =
                        if (entry.workspaceFilesDir != null) entry.workspaceFilePaths else entry.files.keys.toList()
                    fun workspaceContent(path: String): String =
                        if (entry.workspaceFilesDir != null) {
                            java.io.File(entry.workspaceFilesDir, path).readText()
                        } else entry.files.getValue(path)
                    var fileIndex = 0
                    workspacePaths.forEach { path ->
                        if (entry.workspaceFilesDir != null && !path.startsWith("proposals/")) {
                            // Byte-exact restoration: workspace content is arbitrary user
                            // data including binary — text transcoding would corrupt it.
                            fileManager.restoreWorkspaceFileBytes(
                                newId, path, java.io.File(entry.workspaceFilesDir, path)
                            )
                        } else if (entry.workspaceFilesDir != null && path.startsWith("proposals/")) {
                            // P0-05: proposals are arbitrary bytes too — the text channel
                            // corrupts binary proposal content while verification compares
                            // the same broken representation, hiding the loss.
                            fileManager.restoreProposalFileBytes(
                                newId, path.removePrefix("proposals/"), java.io.File(entry.workspaceFilesDir, path)
                            )
                        } else if (entry.filesBytes != null && entry.filesBytes.containsKey(path) && !path.startsWith("proposals/")) {
                            // Round-10 P0-01: byte-exact restoration for legacy in-memory
                            // entries — arbitrary binary content can never pass through
                            // the UTF-8 text channel.
                            fileManager.restoreWorkspaceFileBytesArray(newId, path, entry.filesBytes.getValue(path))
                        } else if (entry.filesBytes != null && entry.filesBytes.containsKey(path) && path.startsWith("proposals/")) {
                            fileManager.restoreProposalFileBytesArray(newId, path.removePrefix("proposals/"), entry.filesBytes.getValue(path))
                        } else {
                            val content = workspaceContent(path)
                            if (path.startsWith("proposals/")) {
                                fileManager.restoreProposalFile(newId, path.removePrefix("proposals/"), content)
                            } else {
                                fileManager.writeSingleFile(newId, path, content)
                            }
                        }
                        fileIndex++
                        if (fileIndex == workspacePaths.size / 2 + 1) {
                            maybeInjectFault("midway_workspace_restoration")
                            com.example.data.local.MutationTestCheckpoints.hit("midway_workspace_restoration")
                        }
                    }
                    // P1-02: restore durable proposal destination metadata before activation —
                    // filenames alone are ambiguous when legitimate originals end in .generated-N.
                    if (entry.proposalIntentsJson != null) {
                        fileManager.importProposalIntentsJson(newId, entry.proposalIntentsJson)
                    }
                    // Verify every file landed correctly before activating — byte comparison
                    // for file-backed entries, text comparison for legacy in-memory entries.
                    val verificationFailure = workspacePaths.firstOrNull { path ->
                        if (entry.workspaceFilesDir != null) {
                            val restored = java.io.File(fileManager.getProjectDir(newId), path)
                            val source = java.io.File(entry.workspaceFilesDir, path)
                            !restored.isFile || restored.length() != source.length() ||
                                !sameBytes(restored, source)
                        } else if (entry.filesBytes != null && entry.filesBytes.containsKey(path)) {
                            val restoredFile = java.io.File(fileManager.getProjectDir(newId), path)
                            !restoredFile.isFile || !restoredFile.readBytes().contentEquals(entry.filesBytes.getValue(path))
                        } else {
                            fileManager.readSingleFile(newId, path) != workspaceContent(path)
                        }
                    }
                    if (verificationFailure != null) {
                        throw java.io.IOException("Restored file failed verification: $verificationFailure")
                    }
                    // Restore application records into the new project's own preview database.
                    val recordsReader: java.io.Reader? = when {
                        entry.recordsJsonFile != null -> java.io.FileReader(entry.recordsJsonFile)
                        entry.recordsJson != null -> java.io.StringReader(entry.recordsJson)
                        else -> null
                    }
                    if (recordsReader != null) {
                        // v2 exact restoration: schemas, original ids, exact typed values.
                        // Round-10 P1-01: the mid-import interruption is genuine — the fault
                        // fires AFTER rows have actually been inserted inside the import
                        // transaction (rolled back by the failure), never merely before the
                        // import begins. Previously the checkpoint fired before record zero.
                        val injectMidImport = restoreFaultInjection == "midway_database_restoration" ||
                            restoreFaultInjection == "during_rollback"
                        if (injectMidImport) {
                            // Threshold is configurable per test: small fixtures use the first
                            // inserted row; the benchmark demands meaningful partial progress
                            // (hundreds of rows genuinely inserted inside the transaction).
                            val threshold = restoreFaultInjectionRowThreshold
                            com.example.data.local.UserSqlEngine.midwayRowFaultInjector = { rows ->
                                if (rows >= threshold) {
                                    com.example.data.local.MutationTestCheckpoints.hit("midway_database_restoration")
                                    throw InjectedRestoreFault("midway_database_restoration")
                                }
                            }
                        }
                        val stats = try {
                            recordsReader.use { previewEngine(newId).restoreBackupJson(it) }
                        } finally {
                            if (injectMidImport) com.example.data.local.UserSqlEngine.midwayRowFaultInjector = null
                        }
                        // Post-restore verification against the backup inventory.
                        entry.recordInventoryJson?.let { invText ->
                            val invArr = org.json.JSONArray(invText)
                            var declaredRows = 0L
                            for (i in 0 until invArr.length()) {
                                declaredRows += invArr.getJSONObject(i).getLong("rowCount")
                            }
                            maybeInjectFault("during_inventory_verification")
                            com.example.data.local.MutationTestCheckpoints.hit("during_inventory_verification")
                            if (declaredRows != stats.rows) {
                                throw java.io.IOException(
                                    "Record verification failed: backup declares $declaredRows rows, restored ${stats.rows}"
                                )
                            }
                        }
                    } else if (entry.legacyRecords.isNotEmpty()) {
                        // v1 legacy backups: rows-only without schema or original ids.
                        restoreLegacyRecordsIntoPreview(newId, entry.legacyRecords)
                    }
                    maybeInjectFault("before_activation")
                    com.example.data.local.MutationTestCheckpoints.hit("before_activation")
                    // Activation is the atomic commit point of the restoration lifecycle:
                    // the row becomes visible exactly once, and the restored counter
                    // increments only after that commit is durable.
                    // Atomic compare-and-set activation (round-5 P1-01): a concurrent
                    // rollback's conditional deletion and this activation are serialized
                    // by the database — exactly one can win. If activation affects no row,
                    // the rollback already removed it and restoration must fail honestly.
                    restorationMutex(newId!!).withLock {
                        val activatedRows = db.projectDao().activateIfNotActive(newId!!)
                        if (activatedRows == 0) {
                            throw java.io.IOException("Activation lost the race with rollback — restoration incomplete, project not visible")
                        }
                        activated = true
                        restored++
                    }
                    maybeInjectFault("after_activation")
                    com.example.data.local.MutationTestCheckpoints.hit("after_activation")
                    restoreJournal.finish(newId!!)
                    maybeInjectFault("during_cleanup")
                    com.example.data.local.MutationTestCheckpoints.hit("during_cleanup")
                } catch (e: Exception) {
                    if (activated) {
                        // Post-activation failure: the project IS durably restored and
                        // visible. It counts as restored exactly once — never skipped —
                        // and the cleanup gap is surfaced as an explicit warning. The
                        // journal entry is preserved so startup recovery converges it.
                        cleanupWarnings.add(
                            "${entry.name}: restored successfully, but post-activation cleanup did not complete (${e.message}) — recovery finishes it on next startup."
                        )
                    } else {
                        skipped++
                        errors.add("${entry.name}: ${e.message}")
                        if (newId != null) {
                            val rollbackComplete = rollbackRestoredProject(newId)
                            if (!rollbackComplete) {
                                cleanupWarnings.add(
                                    "${entry.name}: rollback incomplete — cleanup remains pending and retries automatically on startup."
                                )
                            }
                        }
                    }
                }
            }
            com.example.data.local.PortableBackupManager.RestoreReport(restored, skipped, errors, cleanupWarnings)
        }

    data class BackupPreview(
        val projects: List<String>,
        val fileCounts: Map<String, Int>,
        val recordTables: Map<String, List<String>>,
        val checksumErrors: List<String>
    )

    /** Parse and validate a backup without importing anything — for restoration preview. */
    suspend fun previewEncryptedBackup(passphrase: CharArray, uri: Uri): Result<BackupPreview> = withContext(Dispatchers.IO) {
        // Streaming preview: the container is never read whole into memory (P1-08).
        try {
            val stream = appContext.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalArgumentException("Could not read the chosen file"))
            val parsed = stream.use { backupManager.parseBackupStreaming(passphrase, it) }
            try {
                Result.success(
                    BackupPreview(
                        projects = parsed.entries.map { it.name },
                        fileCounts = parsed.entries.associate {
                            it.name to if (it.workspaceFilesDir != null) it.workspaceFilePaths.size else it.files.size
                        },
                        recordTables = parsed.entries.associate { entry ->
                            entry.name to when {
                                entry.recordsJson != null || entry.recordsJsonFile != null -> listOf("complete records (exact)")
                                entry.legacyRecords.isNotEmpty() -> entry.legacyRecords.keys.map { "$it (legacy — ids/dates not preserved)" }
                                else -> emptyList()
                            }
                        },
                        checksumErrors = parsed.checksumErrors
                    )
                )
            } finally {
                parsed.cleanup()
            }
        } catch (e: javax.crypto.AEADBadTagException) {
            Result.failure(IllegalArgumentException("Wrong passphrase or corrupted backup"))
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Not a valid PocketForge backup: ${e.message}"))
        }
    }


    /**
     * Crash recovery for the restoration lifecycle (P0-5): any journal entry still in
     * "restoring" state belongs to a restore interrupted mid-flight — the project may
     * be partial and must never be presented as a successful import. Finish the
     * rollback: remove the row, workspace, preview database and journal entry.
     * Returns the names of the interrupted projects that were cleaned up.
     */
    /** Test-only fault injection: when set, the restore pipeline throws at the named point. */
    @Volatile
    var restoreFaultInjection: String? = null

    /** Test-only: row threshold at which the mid-import fault fires. Default 1 (small
     *  fixtures); benchmarks set it high enough to represent meaningful partial progress. */
    @Volatile
    var restoreFaultInjectionRowThreshold: Long = 1

    class InjectedRestoreFault(point: String) : Exception("injected fault at $point")

    private fun maybeInjectFault(point: String) {
        val active = restoreFaultInjection
        // "during_rollback" first forces a rollback-triggering failure at the database
        // restoration stage, then sabotages the rollback itself — the realistic shape
        // of a rollback-path interruption.
        if (active == point || (active == "during_rollback" && point == "midway_database_restoration")) {
            throw InjectedRestoreFault(point)
        }
    }

    suspend fun projectCountForTesting(): Int = db.projectDao().count()
    suspend fun visibleProjectNamesForTesting(): List<String> = db.projectDao().getAllSnapshot().map { it.name }
    suspend fun incompleteRestoreCountForTesting(): Int = db.projectDao().idsWithIncompleteRestore().size

    /** Test hook: place a project row into a given restoration lifecycle state. */
    suspend fun setRestoreStateForTesting(projectId: Long, state: String) {
        db.projectDao().updateRestoreState(projectId, state)
    }

    /**
     * Durable, retryable, idempotent rollback of a never-activated restoration (P0-03).
     * Every artifact deletion is verified; the cleanup ledger record survives until ALL
     * artifacts are confirmed gone, so an interrupted or failed rollback remains
     * discoverable and converges on later attempts. Never touches an activated row.
     */
    /** Per-project mutual exclusion for the activation/rollback race (round-5 P1-01,
     *  extended round-6 C-04): the registry is PROCESS-WIDE (companion object) because
     *  independent repository instances share the same underlying database and
     *  workspace — per-instance mutexes would not coordinate across instances. */
    private fun restorationMutex(id: Long) = ForgeRepository.restorationMutexes.getOrPut(id) { Mutex() }

    suspend fun rollbackRestoredProject(id: Long): Boolean = restorationMutex(id).let { rollbackMutex ->
        rollbackMutex.withLock {
            rollbackRestoredProjectLocked(id)
        }
    }

    private suspend fun rollbackRestoredProjectLocked(id: Long): Boolean {
        // P1-01: eligibility validation BEFORE any destructive step. A stale journal or
        // cleanup-ledger record referencing an ACTIVATED project must never delete its
        // workspace, drafts or database — previously the destructive steps ran before the
        // activation check, so an activated project's files could be destroyed while its
        // row survived. Eligibility is also revalidated immediately before row deletion
        // because activation can complete concurrently with a long cleanup.
        val rowBefore = db.projectDao().getById(id)
        if (rowBefore != null && rowBefore.restoreState == "active") {
            // Nothing may be destroyed. Release any stale recovery evidence for this id —
            // the project is legitimate and activated; the evidence is the stale artifact.
            try { restoreJournal.finish(id) } catch (_: Exception) { }
            java.io.File(appContext.noBackupFilesDir, "cleanup-ledger/$id.json").delete()
            return true
        }
        cleanupLedger.record(id)
        var complete = true
        // 1. workspace + internal artifact directories — revalidate eligibility first:
        // activation completing concurrently must protect the project mid-rollback.
        try {
            if (cleanupLedger.faultInjection == "workspace") throw java.io.IOException("injected cleanup fault at workspace")
            val rowNow = db.projectDao().getById(id)
            if (rowNow != null && rowNow.restoreState == "active") {
                return false // activated concurrently — refuse destruction, keep ledger evidence for review
            }
            val res = fileManager.deleteProjectStorage(id)
            // Verified per-category: workspace, history, generated state, snapshots,
            // staging, trash, rollback staging AND editor drafts — evidence is only
            // released when every category is confirmed gone.
            if (!res.complete) complete = false
        } catch (_: Exception) { complete = false }
        // 2. preview database and sidecar files.
        try {
            if (cleanupLedger.faultInjection == "preview_db") throw java.io.IOException("injected cleanup fault at preview_db")
            synchronized(this@ForgeRepository) { previews.remove(id)?.close() }
            appContext.deleteDatabase("preview_$id.db")
            val base = appContext.getDatabasePath("preview_$id.db").path
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                val f = java.io.File(base + suffix)
                if (f.exists()) f.delete()
                if (f.exists()) complete = false
            }
        } catch (_: Exception) { complete = false }
        // 3. editor drafts.
        try {
            if (cleanupLedger.faultInjection == "drafts") throw java.io.IOException("injected cleanup fault at drafts")
            clearEditorDraftsForProject(id)
            if (draftStoreHasResidue(id)) complete = false
        } catch (_: Exception) { complete = false }
        // 4. database row — NEVER for an activated project.
        try {
            if (cleanupLedger.faultInjection == "db_row" || restoreFaultInjection == "during_rollback") {
                throw java.io.IOException("injected cleanup fault at db_row")
            }
            // Atomic conditional deletion (round-5 P1-01): the eligibility check and
            // the deletion are a single database-serialized statement — no activation
            // can slip between them regardless of ordering or timing.
            val beforeRow = db.projectDao().getById(id)
            if (beforeRow != null) {
                db.projectDao().deleteByIdIfNotActive(id)
            }
            if (db.projectDao().getById(id) != null && beforeRow?.restoreState != "active") complete = false
        } catch (_: Exception) { complete = false }
        if (!complete) return false
        // 5. journal entry released last: journal + ledger together are the recovery
        // evidence and must survive until cleanup is verified complete.
        try {
            if (cleanupLedger.faultInjection == "journal") throw java.io.IOException("injected cleanup fault at journal")
            restoreJournal.finish(id)
        } catch (_: Exception) { return false }
        java.io.File(appContext.noBackupFilesDir, "cleanup-ledger/$id.json").delete()
        return !cleanupLedger.hasPending(id)
    }

    private fun draftStoreHasResidue(projectId: Long): Boolean =
        java.io.File(appContext.filesDir, "editor_drafts/$projectId").exists()

    /** Test hook: expose the cleanup ledger for fault-injection scenarios. */
    val cleanupLedgerForTesting: com.example.data.local.RestorationCleanupLedger
        get() = cleanupLedger

    suspend fun resumeInterruptedRestores(): List<String> = withContext(Dispatchers.IO) {
        val resumedNames = mutableListOf<String>()
        val journalCorrupt = restoreJournal.isCorrupt()
        val stuck = restoreJournal.interrupted()
        stuck.forEach { entry ->
            val row = db.projectDao().getById(entry.projectId)
            if (row != null && row.restoreState == "active") {
                // Activation completed before the interruption — only journal cleanup remains.
                restoreJournal.finish(entry.projectId)
            } else {
                // Durable rollback: verified per-artifact, ledger-retained until complete,
                // so a recovery interrupted by yet another restart still converges later.
                rollbackRestoredProject(entry.projectId)
                resumedNames.add(entry.name)
            }
        }
        // Rows stuck in "restoring" even WITHOUT a journal entry (crash inside the
        // begin-write window, or a corrupted/unreadable journal): rolled back too.
        // A partial restoration never survives startup recovery.
        val journaled = stuck.map { it.projectId }.toSet()
        db.projectDao().idsWithIncompleteRestore().filter { it !in journaled }.forEach { id ->
            rollbackRestoredProject(id)
            resumedNames.add("interrupted restoration #$id")
        }
        // Orphaned cleanup: ledger records without any journal entry or database row
        // (e.g. a rollback whose row deletion succeeded but whose filesystem cleanup was
        // interrupted). Retried until every artifact is verified gone.
        cleanupLedger.pending().filter { it !in journaled }.forEach { id ->
            val row = db.projectDao().getById(id)
            if (row == null || row.restoreState != "active") {
                rollbackRestoredProject(id)
            }
        }
        if (journalCorrupt) {
            // The journal itself was unreadable: recovery ran conservatively against the
            // database state, and the corruption is surfaced rather than read as "empty".
            resumedNames.add("(restore journal was corrupted — recovery ran conservatively)")
        }
        resumedNames
    }

    /** Chunked byte comparison — verification must stay memory-bounded like the pipeline it checks. */
    private fun sameBytes(a: java.io.File, b: java.io.File): Boolean {
        if (a.length() != b.length()) return false
        a.inputStream().use { ai ->
            b.inputStream().use { bi ->
                val ab = ByteArray(64 * 1024)
                val bb = ByteArray(64 * 1024)
                while (true) {
                    val an = ai.read(ab)
                    val bn = bi.read(bb)
                    if (an != bn) return false
                    if (an < 0) return true
                    if (!ab.copyOf(an).contentEquals(bb.copyOf(bn))) return false
                }
            }
        }
    }

    /** Insert a restored project row with its ORIGINAL blueprint and metadata. */
    private suspend fun insertRestoredProject(entry: com.example.data.local.PortableBackupManager.BackupEntry): Long {
        val models = db.localModelDao().getAllSnapshot()
        val archId = models.firstOrNull { it.role == "ARCHITECT" && it.isActiveForRole }?.id ?: "litert_gemma4_e2b"
        val coderId = models.firstOrNull { it.role == "CODER" && it.isActiveForRole }?.id ?: "litert_qwen3_0_6b"
        val embedId = models.firstOrNull { it.role == "EMBEDDING" && it.isActiveForRole }?.id ?: ""
        return db.projectDao().insert(
            AppProjectEntity(
                name = entry.name,
                description = entry.description,
                targetStack = entry.targetStack,
                blueprintJson = entry.blueprintJson,
                primaryModelId = archId,
                coderModelId = coderId,
                embedModelId = embedId,
                ragCollection = "architecture",
                restoreState = "restoring"
            )
        )
    }

    /**
     * v1 legacy restoration: rows-only JSON without schema or original ids. Records are
     * re-inserted through the standard path — original identifiers and creation dates
     * cannot be recovered because the legacy format never stored them. Every insert
     * result is verified; failures abort the entry rather than silently dropping rows.
     */
    private fun restoreLegacyRecordsIntoPreview(projectId: Long, legacyRecords: Map<String, String>) {
        val engine = previewEngine(projectId)
        legacyRecords.forEach { (table, json) ->
            val arr = org.json.JSONArray(json)
            for (i in 0 until arr.length()) {
                val row = arr.getJSONObject(i)
                val title = row.optString("title", "")
                val tag = row.optString("priority", row.optString("tag", ""))
                val status = row.optString("status", "Open")
                if (title.isNotBlank()) {
                    val res = engine.insertAppRecordResultSync(table, title, tag, status)
                    if (!res.ok) {
                        throw java.io.IOException("Legacy record insert failed in $table row ${i + 1}: ${res.message}")
                    }
                }
            }
        }
    }

    suspend fun exportProjectZipToUri(projectId: Long, uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val project = db.projectDao().getById(projectId) ?: return@withContext false
            ensureProjectFilesExist(projectId)
            val fileMap = fileManager.snapshotForExport(projectId)
            fileMap.putIfAbsent("forge/blueprint.json", project.blueprintJson)
            val blueprint = BlueprintCodec.fromJson(project.blueprintJson, project.name)
            fileMap["forge/app_spec.json"] = com.example.engine.AppSpecification.toSpecJson(blueprint, projectId)
            fileMap["forge/compatibility_report.md"] = com.example.engine.AppSpecification.compatibilityReportMarkdown(blueprint)
            if (fileMap.isEmpty()) return@withContext false
            val savedHtml = fileMap["app/index.html"] ?: return@withContext false
            if (savedHtml.isBlank()) return@withContext false
            var runner = "html_runner"
            while (fileMap.keys.any { it == runner || it.startsWith("$runner/") }) runner += "_"
            flutterGenerator.htmlRunner(savedHtml).forEach { (path, text) -> fileMap["$runner/$path"] = text }
            fileMap.putIfAbsent("FORGE-EXPORT.txt", """
                $runner/ contains a Flutter WebView runner for the exact saved HTML.
                It uses browser storage when the HTML provides a fallback. Android studio
                bridge calls, private notes and previous records do not travel with it.
                Run flutter create --platforms=android,ios forge_preview in an empty parent.
                Replace lib and pubspec.yaml with the copies under $runner/ and copy assets.
                Remove the sample widget test, run flutter pub get, then flutter run.
                Review custom JavaScript before running. Test data persistence on each target.
                Flutter sources are generated separately from the canvas. HTML and hand edits
                do not automatically translate into Dart. No runtime database or model is included.
                Generate platform runners with flutter create --platforms=android,ios in a
                separate project, copy pubspec.yaml and lib, then run flutter pub get and flutter analyze.
                This is source code. No signed executable or archive signature is included.
            """.trimIndent())
            val slug = project.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "forgelocal_app" }
            val prefixed = fileMap.entries.associate { (k, v) -> "$slug/$k" to v }
            fileManager.writeZipToSafUri(uri, prefixed)
        }

    // --- Optional Encrypted BYOK Cloud Keys (AndroidKeyStore Vault) ---

    suspend fun saveByokApiKey(provider: ByokProvider, apiKey: String) = withContext(Dispatchers.IO) {
        val label = "BYOK_${provider.name}"
        db.withTransaction {
            val existing = db.vaultSecretDao().getAllSnapshot().filter { it.label == label && it.category == "BYOK_API_KEY" }
            existing.forEach { db.vaultSecretDao().deleteById(it.id) }
            if (apiKey.isNotBlank()) {
                storeEncryptedSecret(
                    label = label,
                    category = "BYOK_API_KEY",
                    plainValue = apiKey.trim(),
                    pqcProtected = false
                )
            }
        }
    }

    suspend fun loadByokApiKey(provider: ByokProvider): String? = withContext(Dispatchers.IO) {
        val label = "BYOK_${provider.name}"
        val secret = db.vaultSecretDao().getAllSnapshot()
            .firstOrNull { it.label == label && it.category == "BYOK_API_KEY" }
            ?: return@withContext null
        try {
            cryptoEngine.decrypt(secret.cipherTextBase64, secret.ivBase64).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun hasByokApiKey(provider: ByokProvider): Boolean = loadByokApiKey(provider) != null

    // --- Local Models & Multi-Model Switching ---

    suspend fun localBuildPair(): Pair<LocalModelEntity, LocalModelEntity>? {
        val choices = db.localModelDao().getAllSnapshot().filter { it.isInstalled && it.isActiveForRole }
        val first = choices.singleOrNull { it.role == "ARCHITECT" } ?: return null
        val second = choices.singleOrNull { it.role == "CODER" } ?: return null
        if (first.localPath == second.localPath) return null
        return first to second
    }

    suspend fun switchActiveModel(model: LocalModelEntity) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val saved = db.localModelDao().getAllSnapshot().firstOrNull { it.id == model.id && it.isInstalled }
                ?: return@withTransaction
            db.localModelDao().clearActiveForRole(saved.role)
            db.localModelDao().setActiveModel(saved.id)
        }
    }

    /**
     * Imports a user-picked model file. Only `.litertlm`/LiteRT files are accepted because they
     * are the only format the app's runtime can genuinely execute today — GGUF/ONNX files are
     * rejected rather than registered as pretend-runnable models.
     */
    suspend fun importModelFileViaSaf(uri: Uri, displayName: String, role: String): LocalModelEntity =
        withContext(Dispatchers.IO) {
            val artifact = fileManager.importModelFromSafUri(uri, displayName)
            val format = artifact.detectedFormat
            if (format != "LITERTLM") {
                java.io.File(artifact.localPath).delete()
                throw IllegalArgumentException(
                    "Only .litertlm models can run on this device right now. " +
                        "GGUF and ONNX files are not supported by the built-in runtime."
                )
            }
            val id = "imported_${java.util.UUID.randomUUID()}"
            val entity = LocalModelEntity(
                id = id,
                name = artifact.displayName.substringBeforeLast('.'),
                family = "User Imported",
                role = role,
                format = format,
                quantization = "LOCAL_BIN",
                parameterSize = "Custom",
                fileSizeMb = artifact.sizeMb,
                localPath = artifact.localPath,
                sha256 = artifact.sha256Hex,
                isInstalled = true,
                isActiveForRole = false,
                engineType = "LITERT_LM"
            )
            try {
                db.localModelDao().insert(entity)
            } catch (failure: Exception) {
                java.io.File(artifact.localPath).delete()
                throw failure
            }
            liteRtRuntime.refreshDownloadedModels()
            entity
        }

    /**
     * Marks a catalog model installed only after its bytes genuinely exist on device
     * (verified download or import). The path, size, and checksum come from the real file.
     */
    suspend fun markCatalogModelInstalled(modelId: String, localPath: String, sizeMb: Int, sha256Hex: String) =
        withContext(Dispatchers.IO) {
            db.localModelDao().updateInstallStatus(modelId, true, localPath, sha256Hex)
        }

    suspend fun forgetRemovedFile(fileName: String) {
        db.localModelDao().getAllSnapshot().filter { it.localPath.substringAfterLast('/') == fileName }
            .forEach { markCatalogModelUninstalled(it) }
    }

    suspend fun markCatalogModelUninstalled(model: LocalModelEntity) = withContext(Dispatchers.IO) {
        if (model.id.startsWith("imported_")) db.localModelDao().deleteById(model.id)
        else db.localModelDao().updateInstallStatus(model.id, false, "", "")
        if (model.isActiveForRole) {
            // Auto-promote another installed model for this role if available so no role breaks
            val fallback = db.localModelDao().getAllSnapshot()
                .firstOrNull { it.role == model.role && it.isInstalled && it.id != model.id }
            if (fallback != null) {
                db.localModelDao().setActiveModel(fallback.id)
            }
        }
    }

    // --- Agent Pipelines & Fine-Tuning ---

    suspend fun createPipeline(name: String, description: String, steps: List<PipelineStepSpec>) =
        withContext(Dispatchers.IO) {
            db.agentPipelineDao().insert(
                AgentPipelineEntity(
                    name = name,
                    description = description,
                    stepsJson = aiOrchestrator.serializePipelineSteps(steps)
                )
            )
        }

    suspend fun deletePipeline(id: Long) = withContext(Dispatchers.IO) {
        db.agentPipelineDao().deleteById(id)
    }

    private suspend fun loadActiveLoraAdapter(): com.example.engine.LoadedLoraAdapter? =
        withContext(Dispatchers.IO) {
            val latest = db.fineTuneDao().getAllAdapters().firstOrNull() ?: return@withContext null
            val rawFile = fileManager.readAdapterArtifact(latest.localAdapterPath) ?: return@withContext null
            try {
                val wrapper = org.json.JSONObject(rawFile)
                val iv = wrapper.optString("iv")
                val cipher = wrapper.optString("cipher")
                if (iv.isBlank() || cipher.isBlank()) return@withContext null
                val decryptedJson = cryptoEngine.decrypt(cipher, iv)
                aiOrchestrator.parseLoraAdapterJson(decryptedJson)
            } catch (_: Exception) {
                null
            }
        }

    suspend fun runAgentPipeline(
        pipeline: AgentPipelineEntity,
        userGoal: String
    ): PipelineExecutionReport = withContext(Dispatchers.IO) {
        val steps = aiOrchestrator.parsePipelineSteps(pipeline.stepsJson)
        val models = db.localModelDao().getAllSnapshot()
        val chunks = db.vectorRagDao().getAllChunks()
        val ragHits = ragEngine.searchTopK(userGoal, chunks, topK = 3)
        val samples = db.fineTuneDao().getAllSamples()
        val activeLora = loadActiveLoraAdapter()

        val report = aiOrchestrator.executePipeline(
            userGoal = userGoal,
            steps = steps,
            installedModels = models,
            ragHits = ragHits,
            fineTuneSamples = samples,
            loadedLoraAdapter = activeLora
        )
        db.agentPipelineDao().update(
            pipeline.copy(
                lastOutput = report.synthesizedOutput,
                lastRunDurationMs = report.totalDurationMs
            )
        )
        report
    }

    suspend fun runDefaultGuidedPipeline(userGoal: String): PipelineExecutionReport =
        withContext(Dispatchers.IO) {
            val models = db.localModelDao().getAllSnapshot()
            val chunks = db.vectorRagDao().getAllChunks()
            val ragHits = ragEngine.searchTopK(userGoal, chunks, topK = 3)
            val samples = db.fineTuneDao().getAllSamples()
            val activeLora = loadActiveLoraAdapter()

            aiOrchestrator.executePipeline(
                userGoal = userGoal,
                steps = aiOrchestrator.defaultPipelineSteps(),
                installedModels = models,
                ragHits = ragHits,
                fineTuneSamples = samples,
                loadedLoraAdapter = activeLora
            )
        }

    suspend fun synthesizeLiveRagResponse(query: String, collection: String?): String =
        withContext(Dispatchers.IO) {
            val models = db.localModelDao().getAllSnapshot()
            val embedModel = models.firstOrNull { it.isInstalled && it.role == "EMBEDDING" && it.isActiveForRole }
                ?: models.firstOrNull { it.isInstalled && it.role == "EMBEDDING" }
            val coderModel = models.firstOrNull { it.isInstalled && it.role == "CODER" && it.isActiveForRole }
                ?: models.firstOrNull { it.isInstalled && it.role == "CODER" }
            val hits = searchVectors(query, collection, topK = 3)
            val samples = db.fineTuneDao().getAllSamples()
            val activeLora = loadActiveLoraAdapter()
            aiOrchestrator.synthesizeGroundedRagAnswer(
                query = query,
                embedModel = embedModel,
                coderModel = coderModel,
                ragHits = hits,
                loadedLoraAdapter = activeLora,
                fineTuneSamples = samples
            )
        }

    suspend fun addFineTuneSample(adapterName: String, instruction: String, expectedOutput: String) =
        withContext(Dispatchers.IO) {
            db.fineTuneDao().insertSample(
                FineTuneSampleEntity(
                    adapterName = adapterName,
                    instruction = instruction,
                    expectedOutput = expectedOutput
                )
            )
        }

    suspend fun deleteFineTuneSample(id: Long) = withContext(Dispatchers.IO) {
        db.fineTuneDao().deleteSampleById(id)
    }

    suspend fun runLocalFineTuning(
        adapterName: String,
        baseModelId: String,
        rankR: Int,
        alpha: Int,
        learningRate: Float,
        epochs: Int
    ): FineTuneAdapterEntity = withContext(Dispatchers.IO) {
        val samples = db.fineTuneDao().getAllSamples()
        val result = aiOrchestrator.trainLocalLoraAdapter(
            adapterName = adapterName,
            baseModelId = baseModelId,
            samples = samples,
            rankR = rankR,
            alpha = alpha,
            learningRate = learningRate,
            epochs = epochs
        )
        val encrypted = cryptoEngine.encrypt(result.adapterJson)
        val savedPath = fileManager.saveAdapterArtifact(
            adapterName,
            """{"iv":"${encrypted.ivBase64}","cipher":"${encrypted.cipherTextBase64}"}"""
        )
        val adapter = FineTuneAdapterEntity(
            name = adapterName,
            baseModelId = baseModelId,
            rankR = rankR,
            alpha = alpha,
            learningRate = learningRate,
            epochs = epochs,
            finalLoss = result.finalLoss,
            lossHistoryCsv = result.lossHistory.joinToString(",") { "%.4f".format(java.util.Locale.US, it) },
            sampleCount = samples.size.coerceAtLeast(1),
            weightsHash = result.weightsHash,
            localAdapterPath = savedPath
        )
        val id = db.fineTuneDao().insertAdapter(adapter)
        adapter.copy(id = id)
    }

    // --- Vector RAG & SQL ---

    suspend fun ingestDocument(title: String, collection: String, content: String): Int =
        withContext(Dispatchers.IO) {
            val encrypted = cryptoEngine.encrypt(content)
            val chunks = ragEngine.chunkDocument(content)
            db.withTransaction {
                val docId = db.vectorRagDao().insertDocument(
                    VectorDocumentEntity(
                        title = title,
                        collection = collection.ifBlank { "default" },
                        encryptedContentBase64 = encrypted.cipherTextBase64,
                        ivBase64 = encrypted.ivBase64,
                        plainPreview = content.take(140),
                        chunkCount = chunks.size
                    )
                )
                val entities = chunks.mapIndexed { idx, chunkText ->
                    val vec = ragEngine.embed(chunkText)
                    VectorChunkEntity(
                        documentId = docId,
                        documentTitle = title,
                        collection = collection.ifBlank { "default" },
                        chunkIndex = idx,
                        text = chunkText,
                        embeddingCsv = ragEngine.serializeVector(vec)
                    )
                }
                db.vectorRagDao().insertChunks(entities)
                entities.size
            }
        }

    suspend fun deleteVectorDocument(documentId: Long) = withContext(Dispatchers.IO) {
        db.withTransaction {
            db.vectorRagDao().deleteChunksForDocument(documentId)
            db.vectorRagDao().deleteDocumentById(documentId)
        }
    }

    suspend fun searchVectors(query: String, collection: String? = null, topK: Int = 5): List<RagSearchHit> =
        withContext(Dispatchers.IO) {
            val chunks = if (collection.isNullOrBlank() || collection == "All") {
                db.vectorRagDao().getAllChunks()
            } else {
                db.vectorRagDao().getChunksByCollection(collection)
            }
            ragEngine.searchTopK(query, chunks, topK)
        }

    suspend fun runSql(sql: String, dialect: SqlDialect = SqlDialect.POSTGRESQL): SqlQueryResult =
        sqlEngine.executeSql(sql, dialect)
    suspend fun listSqlTables(): List<SqlTableInfo> = sqlEngine.listTables()
    suspend fun insertSqlFormRow(table: String, title: String, priority: String): SqlQueryResult =
        sqlEngine.insertFormRecord(table, title, priority)

    // --- Encrypted Vault, PQC & ZKP ---

    suspend fun storeEncryptedSecret(
        label: String,
        category: String,
        plainValue: String,
        pqcProtected: Boolean
    ) = withContext(Dispatchers.IO) {
        val payload = cryptoEngine.encrypt(plainValue)
        db.vaultSecretDao().insert(
            VaultSecretEntity(
                label = label,
                category = category,
                cipherTextBase64 = payload.cipherTextBase64,
                ivBase64 = payload.ivBase64,
                pqcProtected = pqcProtected
            )
        )
    }

    suspend fun decryptSecret(secret: VaultSecretEntity): String = withContext(Dispatchers.IO) {
        try {
            cryptoEngine.decrypt(secret.cipherTextBase64, secret.ivBase64)
        } catch (_: Exception) {
            "[Encrypted with hardware key]"
        }
    }

    suspend fun deleteVaultSecret(id: Long) = withContext(Dispatchers.IO) {
        db.vaultSecretDao().deleteById(id)
    }

    fun generateLatticeKeyPair(): LatticeKeyPair = pqcEngine.generateLatticeKeyPair()

    /**
     * Catalog of models the app can genuinely run today: `.litertlm` files executed by the
     * LiteRT-LM runtime. Nothing is pre-installed or faked — entries start uninstalled with
     * no local path or checksum, and only become installed after a verified download or a
     * real user file import.
     */
    private fun defaultLocalModels(): List<LocalModelEntity> = listOf(
        LocalModelEntity(
            id = "litert_gemma4_e2b",
            name = "Gemma 4 E2B Instruct",
            family = "Gemma",
            role = "ARCHITECT",
            format = "LITERTLM",
            quantization = "INT4",
            parameterSize = "2B eff.",
            fileSizeMb = 2366,
            localPath = "",
            sha256 = "",
            isInstalled = false,
            isActiveForRole = true,
            engineType = "LITERT_LM",
            contextLength = 8192,
            threads = 4
        ),
        LocalModelEntity(
            id = "litert_qwen3_0_6b",
            name = "Qwen3 0.6B (Fast)",
            family = "Qwen",
            role = "CODER",
            format = "LITERTLM",
            quantization = "INT4",
            parameterSize = "0.6B",
            fileSizeMb = 585,
            localPath = "",
            sha256 = "",
            isInstalled = false,
            isActiveForRole = true,
            engineType = "LITERT_LM",
            contextLength = 8192,
            threads = 4
        )
    )

    companion object {
        private val saveWriteMutexes = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
        private val committedSaveGenerations = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val saveGenerationCounter = java.util.concurrent.atomic.AtomicLong(0)
        /** Process-wide rollback/activation mutex registry (round-6 C-04): independent
         *  repository instances share the same database and workspace, so the mutual
         *  exclusion must be shared across all instances in the process. */
        private val restorationMutexes = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.sync.Mutex>()
    }
}
