package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        AppProjectEntity::class,
        LocalModelEntity::class,
        AgentPipelineEntity::class,
        VectorDocumentEntity::class,
        VectorChunkEntity::class,
        FineTuneSampleEntity::class,
        FineTuneAdapterEntity::class,
        VaultSecretEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class ForgeDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun localModelDao(): LocalModelDao
    abstract fun agentPipelineDao(): AgentPipelineDao
    abstract fun vectorRagDao(): VectorRagDao
    abstract fun fineTuneDao(): FineTuneDao
    abstract fun vaultSecretDao(): VaultSecretDao

    companion object {
        @Volatile
        private var INSTANCE: ForgeDatabase? = null

        fun getInstance(context: Context): ForgeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ForgeDatabase::class.java,
                    "forgelocal_encrypted_studio.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
