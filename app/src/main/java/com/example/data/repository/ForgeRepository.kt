package com.example.data.repository

import android.net.Uri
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Single source of truth for ForgeLocal's local-first architecture.
 * Coordinates Room encrypted metadata storage, user SQLite workbench, vector RAG engine,
 * on-device LiteRT-LM neural runtime, optional BYOK engine, local workspace filesystem, PQC, and ZKP.
 */
class ForgeRepository(
    private val db: ForgeDatabase,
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

    suspend fun ensureSeededOfflineWorkspace() = withContext(Dispatchers.IO) {
        if (db.localModelDao().count() == 0) {
            db.localModelDao().insertAll(defaultLocalModels())
        }
        if (db.projectDao().count() == 0) {
            val starterBlueprint = AppBlueprint(
                appTitle = "FieldOps Offline",
                subtitle = "Zero-cloud Flutter + SQLite + Local RAG mobile app",
                blocks = listOf(
                    UiBlock("blk_hero", UiBlockType.HERO, "FieldOps Offline", "Autonomous full-stack app running locally with Flutter export"),
                    UiBlock("blk_kpi", UiBlockType.METRIC_ROW, "Local Node Telemetry", "SQLite 100% Local • AES-256-GCM • PQC Ready"),
                    UiBlock("blk_form", UiBlockType.SQL_FORM, "Log Field Task", "Persists directly into local SQLite `tasks` table", boundTable = "tasks"),
                    UiBlock("blk_list", UiBlockType.SQL_LIST, "Active Local Tasks", "Live reactive query from sandboxed SQLite", boundTable = "tasks"),
                    UiBlock("blk_rag", UiBlockType.LOCAL_AI_PANEL, "On-Device RAG Copilot", "Queries local vector chunks offline", boundCollection = "architecture"),
                    UiBlock("blk_sec", UiBlockType.PQC_ZKP_BADGE, "Post-Quantum & ZKP Seal", "Ring-LWE KEM + Schnorr NIZKP verification")
                )
            )
            val id = db.projectDao().insert(
                AppProjectEntity(
                    name = "FieldOps Offline",
                    description = "Full-stack offline task & knowledge app with Flutter cross-platform codegen, local SQLite, RAG search, and PQC signing.",
                    targetStack = "Flutter (Android/iOS/Desktop) + SQLite + Local RAG",
                    blueprintJson = BlueprintCodec.toJson(starterBlueprint),
                    primaryModelId = "model_gemma3_2b",
                    coderModelId = "model_qwen25_coder_3b",
                    embedModelId = "model_bge_small_v15",
                    ragCollection = "architecture",
                    pqcSignedFingerprint = pqcEngine.signArtifactHashBased(starterBlueprint.appTitle).publicKeyFingerprint,
                    zkpEnabled = true
                )
            )
            syncProjectFiles(id)
        }
        if (db.vectorRagDao().documentCount() == 0) {
            ingestDocument(
                title = "ForgeLocal Offline Architecture Spec",
                collection = "architecture",
                content = "ForgeLocal executes entirely on-device with zero cloud reliance. Persistent state uses local SQLite via Room and a dedicated user SQL sandbox. Cross-platform delivery generates modular Flutter Dart packages alongside SQL schemas. All local secrets use hardware-backed Android Keystore AES-256-GCM combined with Ring-LWE post-quantum key encapsulation and Schnorr zero-knowledge proofs."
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
                    description = "4-stage offline pipeline combining RAG embeddings, Architect reasoning, Flutter Coder synthesis, and PQC security verification.",
                    stepsJson = aiOrchestrator.serializePipelineSteps(aiOrchestrator.defaultPipelineSteps())
                )
            )
        }
        if (db.fineTuneDao().sampleCount() == 0) {
            db.fineTuneDao().insertSample(
                FineTuneSampleEntity(
                    adapterName = "flutter_offline_lora_v1",
                    instruction = "Build a privacy-first offline expense ledger in Flutter with local SQLite",
                    expectedOutput = "Create an encrypted local SQLite `expenses` table, Material 3 dark dashboard, and Ring-LWE PQC export envelope with zero network permissions."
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
        if (db.vaultSecretDao().count() == 0) {
            storeEncryptedSecret(
                label = "Local Master Workspace Seed",
                category = "PQC Root",
                plainValue = "forgelocal-offline-sovereign-root-v1",
                pqcProtected = true
            )
        }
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

            sqlEngine.executeSql(
                """
                CREATE TABLE IF NOT EXISTS $projectTable (
                    id SERIAL PRIMARY KEY,
                    title TEXT NOT NULL,
                    priority TEXT NOT NULL DEFAULT 'Gentle',
                    status TEXT NOT NULL DEFAULT 'Open',
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                );
                """.trimIndent(),
                SqlDialect.POSTGRESQL
            )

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
            val archId = models.firstOrNull { it.role == "ARCHITECT" && it.isActiveForRole }?.id ?: "model_gemma3_2b"
            val coderId = models.firstOrNull { it.role == "CODER" && it.isActiveForRole }?.id ?: "model_qwen25_coder_3b"
            val embedId = models.firstOrNull { it.role == "EMBEDDING" && it.isActiveForRole }?.id ?: "model_bge_small_v15"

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
                subtitle = "Hardware AES-256-GCM + Post-Quantum"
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
     * 3. Provisions the local SQL table, persists the project, generates cross-platform Flutter files, and signs with PQC.
     */
    suspend fun generateAppEndToEndFromPrompt(
        prompt: String,
        explicitName: String = "",
        targetStack: String = "Flutter + Built-in PostgreSQL & SQLite + Local AI"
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

        if (plan.sqlDdl.isNotBlank()) {
            sqlEngine.executeSql(plan.sqlDdl, SqlDialect.POSTGRESQL)
        }

        val archId = models.firstOrNull { it.role == "ARCHITECT" && it.isActiveForRole }?.id ?: "model_gemma3_2b"
        val coderId = models.firstOrNull { it.role == "CODER" && it.isActiveForRole }?.id ?: "model_qwen25_coder_3b"
        val embedId = models.firstOrNull { it.role == "EMBEDDING" && it.isActiveForRole }?.id ?: "model_bge_small_v15"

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
        buildAndSignProjectPqc(newId)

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

    suspend fun buildAndSignProjectPqc(projectId: Long): String = withContext(Dispatchers.IO) {
        val files = syncProjectFiles(projectId)
        val bundle = flutterGenerator.buildExportBundleText("Project_$projectId", files)
        val sig = pqcEngine.signArtifactHashBased(bundle)
        val existing = db.projectDao().getById(projectId)
        if (existing != null) {
            db.projectDao().update(
                existing.copy(
                    pqcSignedFingerprint = sig.publicKeyFingerprint,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        sig.publicKeyFingerprint
    }

    suspend fun deleteProject(projectId: Long) = withContext(Dispatchers.IO) {
        db.projectDao().deleteById(projectId)
        fileManager.deleteProjectDir(projectId)
    }

    suspend fun syncProjectFiles(projectId: Long): Map<String, String> = withContext(Dispatchers.IO) {
        val project = db.projectDao().getById(projectId) ?: return@withContext emptyMap()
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
        fileManager.writeProjectFiles(projectId, generated)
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

    suspend fun listWorkspaceFiles(projectId: Long): List<WorkspaceFileNode> =
        fileManager.listProjectFiles(projectId)

    suspend fun readWorkspaceFile(projectId: Long, relativePath: String): String =
        fileManager.readSingleFile(projectId, relativePath)

    suspend fun saveWorkspaceFile(projectId: Long, relativePath: String, content: String) =
        fileManager.writeSingleFile(projectId, relativePath, content)

    suspend fun deleteWorkspaceFile(projectId: Long, relativePath: String): Boolean =
        fileManager.deleteSingleFile(projectId, relativePath)

    suspend fun exportProjectBundleToUri(projectId: Long, uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val project = db.projectDao().getById(projectId) ?: return@withContext false
            val nodes = fileManager.listProjectFiles(projectId)
            val fileMap = linkedMapOf<String, String>()
            nodes.forEach { node ->
                fileMap[node.relativePath] = fileManager.readSingleFile(projectId, node.relativePath)
            }
            val bundle = flutterGenerator.buildExportBundleText(project.name, fileMap)
            fileManager.writeBundleToSafUri(uri, bundle)
        }

    suspend fun exportProjectZipToUri(projectId: Long, uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val project = db.projectDao().getById(projectId) ?: return@withContext false
            ensureProjectFilesExist(projectId)
            val nodes = fileManager.listProjectFiles(projectId)
            val fileMap = linkedMapOf<String, String>()
            nodes.forEach { node ->
                fileMap[node.relativePath] = fileManager.readSingleFile(projectId, node.relativePath)
            }
            if (fileMap.isEmpty()) return@withContext false
            val slug = project.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "forgelocal_app" }
            val prefixed = fileMap.entries.associate { (k, v) -> "$slug/$k" to v }
            fileManager.writeZipToSafUri(uri, prefixed)
        }

    // --- Optional Encrypted BYOK Cloud Keys (AndroidKeyStore Vault) ---

    suspend fun saveByokApiKey(provider: ByokProvider, apiKey: String) = withContext(Dispatchers.IO) {
        val label = "BYOK_${provider.name}"
        val existing = db.vaultSecretDao().getAllSnapshot().filter { it.label == label && it.category == "BYOK_API_KEY" }
        existing.forEach { db.vaultSecretDao().deleteById(it.id) }
        if (apiKey.isNotBlank()) {
            storeEncryptedSecret(
                label = label,
                category = "BYOK_API_KEY",
                plainValue = apiKey.trim(),
                pqcProtected = true
            )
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

    suspend fun switchActiveModel(model: LocalModelEntity) = withContext(Dispatchers.IO) {
        db.localModelDao().clearActiveForRole(model.role)
        db.localModelDao().setActiveModel(model.id)
    }

    suspend fun registerLocalModel(
        name: String,
        family: String,
        role: String,
        format: String,
        quantization: String,
        parameterSize: String,
        fileSizeMb: Int,
        localPath: String
    ) = withContext(Dispatchers.IO) {
        val id = "custom_${System.currentTimeMillis()}"
        val checksum = cryptoEngine.sha256Hex("$name|$localPath|$fileSizeMb").take(24)
        db.localModelDao().insert(
            LocalModelEntity(
                id = id,
                name = name,
                family = family,
                role = role,
                format = format,
                quantization = quantization,
                parameterSize = parameterSize,
                fileSizeMb = fileSizeMb,
                localPath = localPath,
                sha256 = checksum,
                isInstalled = true,
                isActiveForRole = false,
                engineType = when (format) {
                    "LITERT" -> "LITERT_NPU"
                    "ONNX" -> "ONNX_CPU"
                    else -> "LLAMA_CPP_READY"
                }
            )
        )
    }

    suspend fun importModelFileViaSaf(uri: Uri, displayName: String, role: String): LocalModelEntity =
        withContext(Dispatchers.IO) {
            val artifact = fileManager.importModelFromSafUri(uri, displayName)
            val format = artifact.detectedFormat
            val id = "imported_${System.currentTimeMillis()}"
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
                sha256 = artifact.sha256Hex.take(24),
                isInstalled = true,
                isActiveForRole = false,
                engineType = when (format) {
                    "LITERT" -> "LITERT_NPU"
                    "ONNX" -> "ONNX_CPU"
                    else -> "LLAMA_CPP_READY"
                }
            )
            db.localModelDao().insert(entity)
            entity
        }

    suspend fun toggleCatalogModelInstall(model: LocalModelEntity) = withContext(Dispatchers.IO) {
        val nextInstalled = !model.isInstalled
        val path = if (nextInstalled) "local_models/${model.id}.${model.format.lowercase()}" else ""
        val hash = if (nextInstalled) cryptoEngine.sha256Hex(model.id).take(24) else ""
        db.localModelDao().updateInstallStatus(model.id, nextInstalled, path, hash)
        if (!nextInstalled && model.isActiveForRole) {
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

    suspend fun deleteVectorDocument(documentId: Long) = withContext(Dispatchers.IO) {
        db.vectorRagDao().deleteChunksForDocument(documentId)
        db.vectorRagDao().deleteDocumentById(documentId)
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

    private fun defaultLocalModels(): List<LocalModelEntity> = listOf(
        LocalModelEntity(
            id = "model_gemma3_2b",
            name = "Gemma 3 2B Instruct",
            family = "Gemma",
            role = "ARCHITECT",
            format = "LITERT",
            quantization = "INT4_NPU",
            parameterSize = "2.6B",
            fileSizeMb = 1480,
            localPath = "local_models/gemma3_2b_int4.litert",
            sha256 = "8f4c19a0b3e2d76109e2a4c1",
            isInstalled = true,
            isActiveForRole = true,
            engineType = "LITERT_NPU",
            contextLength = 8192,
            threads = 4
        ),
        LocalModelEntity(
            id = "model_qwen25_coder_3b",
            name = "Qwen 2.5 Coder 3B",
            family = "Qwen",
            role = "CODER",
            format = "GGUF",
            quantization = "Q4_K_M",
            parameterSize = "3.1B",
            fileSizeMb = 1920,
            localPath = "local_models/qwen25_coder_3b_q4km.gguf",
            sha256 = "c19e04fb778132aa90e53d10",
            isInstalled = true,
            isActiveForRole = true,
            engineType = "LLAMA_CPP_READY",
            contextLength = 16384,
            threads = 6
        ),
        LocalModelEntity(
            id = "model_phi4_mini",
            name = "Phi-4 Mini Reasoning",
            family = "Phi",
            role = "ARCHITECT",
            format = "GGUF",
            quantization = "Q4_K_M",
            parameterSize = "3.8B",
            fileSizeMb = 2240,
            localPath = "",
            sha256 = "",
            isInstalled = false,
            isActiveForRole = false,
            engineType = "LLAMA_CPP_READY",
            contextLength = 16384,
            threads = 4
        ),
        LocalModelEntity(
            id = "model_deepseek_r1_15b",
            name = "DeepSeek-R1 Distill 1.5B",
            family = "DeepSeek",
            role = "CODER",
            format = "GGUF",
            quantization = "Q4_K_M",
            parameterSize = "1.5B",
            fileSizeMb = 980,
            localPath = "",
            sha256 = "",
            isInstalled = false,
            isActiveForRole = false,
            engineType = "LLAMA_CPP_READY",
            contextLength = 8192,
            threads = 4
        ),
        LocalModelEntity(
            id = "model_bge_small_v15",
            name = "BGE-Small Vector v1.5",
            family = "BGE",
            role = "EMBEDDING",
            format = "ONNX",
            quantization = "INT8",
            parameterSize = "33M",
            fileSizeMb = 34,
            localPath = "local_models/bge_small_int8.onnx",
            sha256 = "5e2a901bc44d01e88b21a70c",
            isInstalled = true,
            isActiveForRole = true,
            engineType = "ONNX_CPU",
            contextLength = 512,
            threads = 2
        ),
        LocalModelEntity(
            id = "model_mobilenet_ml_engine",
            name = "In-Service ML Intent & Vision",
            family = "LiteRT ML",
            role = "VISION_ML",
            format = "LITERT",
            quantization = "INT8",
            parameterSize = "14M",
            fileSizeMb = 18,
            localPath = "local_models/inservice_ml_router.tflite",
            sha256 = "2d77f809ac1355e0140a99ef",
            isInstalled = true,
            isActiveForRole = true,
            engineType = "LITERT_NPU",
            contextLength = 1024,
            threads = 2
        )
    )
}
