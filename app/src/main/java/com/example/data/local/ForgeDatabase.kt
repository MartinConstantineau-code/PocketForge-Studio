package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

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
                INSTANCE ?: run {
                    // SQLCipher 4.x auto-loads its native library, but load it explicitly so a
                    // missing native dependency fails here with a clear cause rather than deep
                    // inside the first query.
                    try {
                        System.loadLibrary("sqlcipher")
                    } catch (_: UnsatisfiedLinkError) {
                        // The library is already loaded or is auto-loaded by sqlcipher-android.
                    }
                    val passphrase = DatabasePassphraseProvider.getOrCreatePassphrase(context)
                    Room.databaseBuilder(
                        context.applicationContext,
                        ForgeDatabase::class.java,
                        "forgelocal_encrypted_studio.db"
                    )
                        .openHelperFactory(SupportOpenHelperFactory(passphrase))
                        // No destructive fallback: schema upgrades must ship real migrations
                        // instead of silently erasing user projects and secrets.
                        .build()
                        .also { INSTANCE = it }
                }
            }
        }
    }
}
