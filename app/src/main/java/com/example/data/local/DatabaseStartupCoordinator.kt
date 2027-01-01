package com.example.data.local

import android.content.Context

/**
 * Round-7 F-02: authoritative database startup and recovery coordinator.
 *
 * One explicitly ordered startup sequence — recovery evaluation ALWAYS precedes
 * destructive cleanup, migration processing and ordinary initialization:
 *
 *  1. Discover database and migration artifacts; inspect durable evidence without
 *     modifying it.
 *  2. Controlled recovery completes or unwinds an interrupted activation.
 *  3. Genuinely ambiguous evidence halts startup in a recovery-required state that
 *     preserves every artifact and survives restarts — never a silent empty
 *     replacement, never automatic resurrection.
 *  4. Legitimately required migration executes and is verified.
 *  5. Retention cleanup is eligible only after every recovery decision is complete.
 *
 * Extracted from ForgeDatabase so instrumented tests can exercise the ACTUAL
 * startup sequence against isolated database names rather than asserting helpers.
 */
object DatabaseStartupCoordinator {

    /**
     * Executes the ordered startup sequence for [dbName]. Throws
     * [LegacyDatabaseMigration.MigrationRecoveryRequiredException] when startup cannot
     * safely proceed. Returns normally when the live database path is in a correct
     * authoritative state (present and valid, or legitimately absent for fresh install
     * or proven intentional deletion).
     */
    fun prepareStartup(context: Context, passphrase: ByteArray, dbName: String = LegacyDatabaseMigration.MAIN_DB_NAME) {
        // Steps 1-3: recovery evaluation and resolution BEFORE anything destructive.
        val recovered = LegacyDatabaseMigration.recoverAmbiguousActivation(context.applicationContext, dbName, passphrase)
        if (!recovered || LegacyDatabaseMigration.isRecoveryRequired(context.applicationContext, dbName)) {
            throw LegacyDatabaseMigration.MigrationRecoveryRequiredException(
                "Your data needs recovery before the app can safely start. " +
                    "Migration evidence is ambiguous and recovery material is preserved — " +
                    "nothing has been deleted or replaced. Please contact support rather than " +
                    "clearing app data, which would destroy the recovery material."
            )
        }
        // Step 4: legitimate migration — never reached while evidence is unresolved.
        val report = LegacyDatabaseMigration.migrateIfNeeded(context.applicationContext, passphrase, dbName)
        if (report.completionEvidencePending) {
            android.util.Log.w("StartupCoordinator", "migration completion evidence pending — repair pass")
        }
        // Post-migration recovery gate: migration processing must never introduce a
        // new ambiguous state silently.
        val recoveredAfter = LegacyDatabaseMigration.recoverAmbiguousActivation(context.applicationContext, dbName, passphrase)
        if (!recoveredAfter || LegacyDatabaseMigration.isRecoveryRequired(context.applicationContext, dbName)) {
            throw LegacyDatabaseMigration.MigrationRecoveryRequiredException(
                "Your data needs recovery before the app can safely start. " +
                    "Migration evidence is ambiguous and recovery material is preserved — " +
                    "nothing has been deleted or replaced. Please contact support rather than " +
                    "clearing app data, which would destroy the recovery material."
            )
        }
        // Step 5: authoritative live-database validation BEFORE any destructive cleanup.
        // Round-9 P0-01: an invalid live database with surviving recovery material is a
        // recovery-required halt — retention must never destroy the only usable material
        // on the strength of a file existing at the live path.
        val dbFile = context.applicationContext.getDatabasePath(dbName)
        val hasRecoveryMaterial = java.io.File(dbFile.parentFile, dbName + ".pre-encryption-backup").isFile ||
            java.io.File(dbFile.parentFile, "$dbName.migrated-plaintext").isFile
        val authority = LegacyDatabaseMigration.validateLiveDatabaseAuthority(
            dbFile, passphrase,
            completionEvidenceExists = java.io.File(dbFile.parentFile, dbName + ".migration-completed-at").isFile ||
                LegacyDatabaseMigration.readMigrationState(dbFile, dbName) in listOf(
                    LegacyDatabaseMigration.MigrationState.ACTIVATION_COMPLETED,
                    LegacyDatabaseMigration.MigrationState.COMPLETION_EVIDENCE_PENDING,
                    LegacyDatabaseMigration.MigrationState.RETENTION_CLEANUP_COMPLETED
                )
        )
        when (authority) {
            LegacyDatabaseMigration.LiveDatabaseAuthority.VALID,
            LegacyDatabaseMigration.LiveDatabaseAuthority.MISSING -> {
                // MISSING is legitimate here only after recovery/migration resolved cleanly
                // (fresh install or proven intentional deletion): retention has nothing to
                // destroy when no database and no recovery material exist.
            }
            LegacyDatabaseMigration.LiveDatabaseAuthority.INVALID_OR_UNREADABLE,
            LegacyDatabaseMigration.LiveDatabaseAuthority.EMPTY_SCHEMA_CONFLICT,
            LegacyDatabaseMigration.LiveDatabaseAuthority.SCHEMA_IDENTITY_MISMATCH -> {
                if (hasRecoveryMaterial) {
                    throw LegacyDatabaseMigration.MigrationRecoveryRequiredException(
                        "Your data needs recovery before the app can safely start. " +
                            "The live database could not be validated ($authority) and recovery " +
                            "material survives — nothing has been deleted or replaced. Please " +
                            "contact support rather than clearing app data."
                    )
                }
                throw LegacyDatabaseMigration.MigrationRecoveryRequiredException(
                    "Your data needs recovery before the app can safely start. " +
                        "The live database could not be validated ($authority). Nothing has been " +
                        "deleted or replaced. Please contact support rather than clearing app data."
                )
            }
            LegacyDatabaseMigration.LiveDatabaseAuthority.PLAINTEXT_UNMIGRATED -> {
                // Migration step above should have processed this; reaching it here means
                // migration could not complete — halt rather than proceed destructively.
                throw LegacyDatabaseMigration.MigrationRecoveryRequiredException(
                    "Your data needs recovery before the app can safely start. " +
                        "Database migration could not be completed and no data has been deleted. " +
                        "Please contact support rather than clearing app data."
                )
            }
        }
        // Step 6: retention cleanup last — gated internally on the same validation pathway.
        LegacyDatabaseMigration.enforceRetentionPolicy(context.applicationContext, dbName, passphrase)
    }
}
