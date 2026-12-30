package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_projects")
data class AppProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String,
    val targetStack: String, // "Flutter + SQLite + Local AI", "Full-Stack Offline Mobile", etc.
    val blueprintJson: String,
    val primaryModelId: String,
    val coderModelId: String,
    val embedModelId: String,
    val ragCollection: String,
    val pqcSignedFingerprint: String = "",
    val zkpEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deletionState: String = "active",
    val deletionError: String = "",
    // Transactional restoration lifecycle: rows are inserted as "restoring" and only
    // activated after every file and record verifies. Normal queries exclude anything
    // that is not "active", so a partial restoration can never surface as a project.
    val restoreState: String = "active"
)

@Entity(tableName = "local_models")
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val name: String,
    val family: String,
    val role: String, // "ARCHITECT", "CODER", "EMBEDDING", "VISION_ML"
    val format: String, // "GGUF", "LITERT", "ONNX", "BUILT_IN"
    val quantization: String, // "Q4_K_M", "Q8_0", "INT8", "FP16"
    val parameterSize: String, // "2.6B", "3.0B", "109M", etc.
    val fileSizeMb: Int,
    val localPath: String,
    val sha256: String,
    val isInstalled: Boolean,
    val isActiveForRole: Boolean,
    val engineType: String, // "LLAMA_CPP_READY", "LITERT_NPU", "ONNX_CPU", "NATIVE_DSL_ENGINE"
    val contextLength: Int = 8192,
    val threads: Int = 4,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "agent_pipelines")
data class AgentPipelineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String,
    val stepsJson: String, // JSON array of {stepName, role, modelId, engine, promptTemplate}
    val lastOutput: String = "",
    val lastRunDurationMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "vector_documents")
data class VectorDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val collection: String,
    val encryptedContentBase64: String,
    val ivBase64: String,
    val plainPreview: String,
    val chunkCount: Int,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "vector_chunks")
data class VectorChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val documentTitle: String,
    val collection: String,
    val chunkIndex: Int,
    val text: String,
    val embeddingCsv: String // 128-dim L2-normalized vector serialized compactly
)

@Entity(tableName = "finetune_samples")
data class FineTuneSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val adapterName: String,
    val instruction: String,
    val expectedOutput: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "finetune_adapters")
data class FineTuneAdapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val baseModelId: String,
    val rankR: Int,
    val alpha: Int,
    val learningRate: Float,
    val epochs: Int,
    val finalLoss: Float,
    val lossHistoryCsv: String,
    val sampleCount: Int,
    val weightsHash: String,
    val localAdapterPath: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "vault_secrets")
data class VaultSecretEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val category: String,
    val cipherTextBase64: String,
    val ivBase64: String,
    val pqcProtected: Boolean,
    val createdAt: Long = System.currentTimeMillis()
)
