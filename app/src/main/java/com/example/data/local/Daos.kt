package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM app_projects WHERE restoreState = 'active' ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<AppProjectEntity>>

    @Query("SELECT * FROM app_projects WHERE id = :id")
    suspend fun getById(id: Long): AppProjectEntity?

    @Query("SELECT COUNT(*) FROM app_projects WHERE restoreState = 'active'")
    suspend fun count(): Int

    @Query("SELECT * FROM app_projects WHERE restoreState = 'active'")
    suspend fun getAllSnapshot(): List<AppProjectEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(project: AppProjectEntity): Long

    @Update
    suspend fun update(project: AppProjectEntity)

    @Query("DELETE FROM app_projects WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE app_projects SET deletionState = :state, deletionError = :error WHERE id = :id")
    suspend fun updateDeletionState(id: Long, state: String, error: String = "")

    @Query("SELECT deletionState FROM app_projects WHERE id = :id")
    suspend fun deletionState(id: Long): String?

    @Query("SELECT id FROM app_projects WHERE deletionState IN ('pending_deletion', 'deleting', 'deletion_incomplete')")
    suspend fun idsWithIncompleteDeletion(): List<Long>

    @Query("UPDATE app_projects SET restoreState = :state WHERE id = :id")
    suspend fun updateRestoreState(id: Long, state: String)

    /**
     * Atomic compare-and-set activation (round-5 P1-01): succeeds only while the row
     * is still in a pre-activation state. The database serializes this against any
     * concurrent conditional deletion, so activation and rollback can never both win.
     */
    @Query("UPDATE app_projects SET restoreState = 'active' WHERE id = :id AND restoreState != 'active'")
    suspend fun activateIfNotActive(id: Long): Int

    /**
     * Atomic conditional deletion: removes the row only while it is NOT activated.
     * Returns the number of rows deleted — 0 means activation won the race and the
     * rollback must not consider the row removed.
     */
    @Query("DELETE FROM app_projects WHERE id = :id AND restoreState != 'active'")
    suspend fun deleteByIdIfNotActive(id: Long): Int

    @Query("SELECT id FROM app_projects WHERE restoreState != 'active'")
    suspend fun idsWithIncompleteRestore(): List<Long>
}

@Dao
interface LocalModelDao {
    @Query("SELECT * FROM local_models ORDER BY isInstalled DESC, role ASC, name ASC")
    fun observeAll(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models")
    suspend fun getAllSnapshot(): List<LocalModelEntity>

    @Query("SELECT COUNT(*) FROM local_models")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(models: List<LocalModelEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(model: LocalModelEntity)

    @Query("UPDATE local_models SET isActiveForRole = 0 WHERE role = :role")
    suspend fun clearActiveForRole(role: String)

    @Query("UPDATE local_models SET isActiveForRole = 1, isInstalled = 1 WHERE id = :id")
    suspend fun setActiveModel(id: String)

    @Query("UPDATE local_models SET isInstalled = :installed, isActiveForRole = CASE WHEN :installed = 0 THEN 0 ELSE isActiveForRole END, localPath = :localPath, sha256 = :sha256 WHERE id = :id")
    suspend fun updateInstallStatus(id: String, installed: Boolean, localPath: String, sha256: String)

    @Query("DELETE FROM local_models WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AgentPipelineDao {
    @Query("SELECT * FROM agent_pipelines ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<AgentPipelineEntity>>

    @Query("SELECT COUNT(*) FROM agent_pipelines")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(pipeline: AgentPipelineEntity): Long

    @Update
    suspend fun update(pipeline: AgentPipelineEntity)

    @Query("DELETE FROM agent_pipelines WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface VectorRagDao {
    @Query("SELECT * FROM vector_documents ORDER BY createdAt DESC")
    fun observeDocuments(): Flow<List<VectorDocumentEntity>>

    @Query("SELECT * FROM vector_chunks")
    suspend fun getAllChunks(): List<VectorChunkEntity>

    @Query("SELECT * FROM vector_chunks WHERE collection = :collection")
    suspend fun getChunksByCollection(collection: String): List<VectorChunkEntity>

    @Query("SELECT COUNT(*) FROM vector_documents")
    suspend fun documentCount(): Int

    @Query("SELECT COUNT(*) FROM vector_chunks")
    fun observeChunkCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(doc: VectorDocumentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<VectorChunkEntity>)

    @Query("DELETE FROM vector_chunks WHERE documentId = :documentId")
    suspend fun deleteChunksForDocument(documentId: Long)

    @Query("DELETE FROM vector_documents WHERE id = :documentId")
    suspend fun deleteDocumentById(documentId: Long)
}

@Dao
interface FineTuneDao {
    @Query("SELECT * FROM finetune_samples ORDER BY createdAt DESC")
    fun observeSamples(): Flow<List<FineTuneSampleEntity>>

    @Query("SELECT * FROM finetune_samples")
    suspend fun getAllSamples(): List<FineTuneSampleEntity>

    @Query("SELECT * FROM finetune_adapters ORDER BY createdAt DESC")
    fun observeAdapters(): Flow<List<FineTuneAdapterEntity>>

    @Query("SELECT * FROM finetune_adapters ORDER BY createdAt DESC")
    suspend fun getAllAdapters(): List<FineTuneAdapterEntity>

    @Query("SELECT COUNT(*) FROM finetune_samples")
    suspend fun sampleCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSample(sample: FineTuneSampleEntity): Long

    @Query("DELETE FROM finetune_samples WHERE id = :id")
    suspend fun deleteSampleById(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAdapter(adapter: FineTuneAdapterEntity): Long

    @Query("DELETE FROM finetune_adapters WHERE id = :id")
    suspend fun deleteAdapterById(id: Long)
}

@Dao
interface VaultSecretDao {
    @Query("SELECT * FROM vault_secrets ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<VaultSecretEntity>>

    @Query("SELECT * FROM vault_secrets ORDER BY createdAt DESC")
    suspend fun getAllSnapshot(): List<VaultSecretEntity>

    @Query("SELECT COUNT(*) FROM vault_secrets")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(secret: VaultSecretEntity): Long

    @Query("DELETE FROM vault_secrets WHERE id = :id")
    suspend fun deleteById(id: Long)
}
