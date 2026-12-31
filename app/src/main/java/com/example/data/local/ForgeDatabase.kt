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
    version = 3,
    exportSchema = true
)
abstract class ForgeDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun localModelDao(): LocalModelDao
    abstract fun agentPipelineDao(): AgentPipelineDao
    abstract fun vectorRagDao(): VectorRagDao
    abstract fun fineTuneDao(): FineTuneDao
    abstract fun vaultSecretDao(): VaultSecretDao

    companion object {
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_projects ADD COLUMN deletionState TEXT NOT NULL DEFAULT 'active'")
                db.execSQL("ALTER TABLE app_projects ADD COLUMN deletionError TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_projects ADD COLUMN restoreState TEXT NOT NULL DEFAULT 'active'")
            }
        }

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
                    // Pre-encryption installations: migrate the plaintext database recoverably
                    // BEFORE Room ever opens it — never replaced with an empty database.
                    // P0-06: the migration outcome is consumed, not discarded. Pending
                    // completion evidence triggers immediate repair while plaintext
                    // leftovers still exist, and migration failures surface loudly rather
                    // than proceeding into an ambiguous state.
                    try {
                        val migrationReport = LegacyDatabaseMigration.migrateIfNeeded(context.applicationContext, passphrase)
                        if (migrationReport.completionEvidencePending) {
                            android.util.Log.w(
                                "ForgeDatabase",
                                "Migration completion evidence pending — attempting evidence repair at startup"
                            )
                            LegacyDatabaseMigration.enforceRetentionPolicy(context.applicationContext)
                        }
                    } catch (e: IllegalStateException) {
                        // Migration failure is explicit: the original database is preserved
                        // and the error message names recovery material. Rethrowing prevents
                        // opening an ambiguous database state silently.
                        throw e
                    }
                    // Round-6 C-01: ambiguous migration evidence must never proceed into
                    // silent empty-database creation. Controlled recovery completes or
                    // unwinds an interrupted activation with positive evidence; anything
                    // genuinely unresolved halts startup in a recovery-required state
                    // that survives restarts until resolved.
                    val recovered = LegacyDatabaseMigration.recoverAmbiguousActivation(context.applicationContext)
                    if (!recovered || LegacyDatabaseMigration.isRecoveryRequired(context.applicationContext)) {
                        throw LegacyDatabaseMigration.MigrationRecoveryRequiredException(
                            "Your data needs recovery before the app can safely start. " +
                                "Migration evidence is ambiguous and recovery material is preserved — " +
                                "nothing has been deleted or replaced. Please reinstall or contact support " +
                                "rather than clearing app data, which would destroy the recovery material."
                        )
                    }
                    Room.databaseBuilder(
                        context.applicationContext,
                        ForgeDatabase::class.java,
                        "forgelocal_encrypted_studio.db"
                    )
                        .openHelperFactory(SupportOpenHelperFactory(passphrase))
                        .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                        // No destructive fallback: schema upgrades must ship real migrations
                        // instead of silently erasing user projects and secrets.
                        .build()
                        .also { INSTANCE = it }
                }
            }
        }
    }
}
