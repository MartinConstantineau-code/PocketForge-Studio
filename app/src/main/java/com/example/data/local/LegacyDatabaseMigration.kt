package com.example.data.local

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/**
 * Recoverable migration from the pre-encryption (plaintext SQLite) project database
 * to the SQLCipher-encrypted database.
 *
 * Guarantees:
 * - The original plaintext database is never modified until the encrypted replacement
 *   has been fully written, validated and re-opened successfully.
 * - The plaintext original is preserved as a backup file after migration; nothing is
 *   silently replaced with an empty database.
 * - An interrupted migration is detected and resumed on the next launch: the backup
 *   is restored and the migration re-runs from a clean state.
 * - Validation compares table inventory and per-table row counts before accepting.
 */
object LegacyDatabaseMigration {
    /** TEST-ONLY: invoked between the pre-copy digest and the copy. Never set in production. */
    @Volatile
    var preCopyHookForTesting: ((java.io.File) -> Unit)? = null

    const val MAIN_DB_NAME = "forgelocal_encrypted_studio.db"
    private const val BACKUP_SUFFIX = ".pre-encryption-backup"
    private const val TEMP_SUFFIX = ".migration-tmp"

    /** Plaintext SQLite files begin with this 16-byte header; encrypted files never do. */
    fun isPlaintextSqlite(file: File): Boolean {
        if (!file.isFile || file.length() < 16) return false
        val header = ByteArray(16)
        file.inputStream().use { it.read(header) }
        val magic = "SQLite format 3\u0000".toByteArray()
        return header.copyOf(16).contentEquals(magic)
    }

    data class MigrationReport(
        val migrated: Boolean,
        val tablesCopied: Int,
        val rowsCopied: Long,
        val backupPath: String?,
        /** True when migration activated but the completion marker could not be
         *  written — recovery evidence is incomplete and must be repaired on startup. */
        val completionEvidencePending: Boolean = false
    )

    /**
     * Retention policy for plaintext migration leftovers: keeping unencrypted copies
     * forever would silently defeat the encryption the migration establishes. Once the
     * encrypted database has been the live database for RETENTION_MS, the plaintext
     * backup and set-aside original are deleted. Before that point they are retained
     * so an interrupted or faulty migration stays recoverable.
     */
    private const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
    private const val MARKER_SUFFIX = ".migration-completed-at"
    private const val STATE_SUFFIX = ".migration-state"

    /**
     * Durable migration state machine (P0-06). The completion marker alone cannot
     * distinguish "migration never completed" from "completion evidence could not be
     * persisted" — and that ambiguity decides whether a plaintext backup may restore.
     * States are persisted BEFORE irreversible transitions so a restart always knows
     * which transition was in flight. The state file is append-only evidence: it is
     * never deleted by migration logic, only superseded by newer states.
     */
    enum class MigrationState {
        NEVER_STARTED,
        IN_PROGRESS,
        DESTINATION_VALIDATED,
        ACTIVATION_INTENT,
        ACTIVATION_COMPLETED,
        COMPLETION_EVIDENCE_PENDING,
        RETENTION_CLEANUP_COMPLETED
    }

    private fun stateFile(dbFile: File, dbName: String) = File(dbFile.parentFile, dbName + STATE_SUFFIX)

    private fun persistMigrationState(dbFile: File, dbName: String, state: MigrationState): Boolean {
        return try {
            val f = stateFile(dbFile, dbName)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(state.name + "|" + System.currentTimeMillis())
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true); tmp.delete()
            }
            f.isFile && f.readText().startsWith(state.name)
        } catch (_: Exception) {
            false
        }
    }

    fun readMigrationState(dbFile: File, dbName: String): MigrationState? {
        return try {
            val f = stateFile(dbFile, dbName)
            if (!f.isFile) return null
            val name = f.readText().substringBefore("|").trim()
            MigrationState.entries.firstOrNull { it.name == name }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Whether available evidence proves the migration activated. The completion
     * marker OR a durable post-activation state both count; absence of both means
     * the migration never irreversibly completed.
     */
    private fun migrationCompletionEvidence(dbFile: File, dbName: String): Boolean {
        if (File(dbFile.parentFile, dbName + MARKER_SUFFIX).isFile) return true
        return when (readMigrationState(dbFile, dbName)) {
            MigrationState.ACTIVATION_COMPLETED,
            MigrationState.COMPLETION_EVIDENCE_PENDING,
            MigrationState.RETENTION_CLEANUP_COMPLETED -> true
            else -> false
        }
    }

    /**
     * Round-5 P0-04: restoration authorization requires POSITIVE evidence that the
     * irreversible activation never began — never the mere absence of completion
     * evidence. Returns one of:
     *  - PRE_ACTIVATION: state proves activation never started — plaintext restore safe
     *  - ACTIVATED: completion evidence exists — restore would resurrect deleted data
     *  - AMBIGUOUS: evidence missing, incomplete or corrupted — never silently restore
     *  - EVIDENCE_FAILURE: durable evidence could not be written or read at all
     */
    enum class RestorationEvidence { PRE_ACTIVATION, ACTIVATED, AMBIGUOUS, EVIDENCE_FAILURE }

    fun restorationEvidence(dbFile: File, dbName: String): RestorationEvidence {
        val stateFilePresent = stateFile(dbFile, dbName).isFile
        val state = readMigrationState(dbFile, dbName)
        if (stateFilePresent && state == null) return RestorationEvidence.AMBIGUOUS // corrupted evidence
        return when (state) {
            null -> {
                // No state machine evidence at all. Legacy completion marker still
                // proves activation; its absence is ambiguous rather than authorizing,
                // because a process death between activation and the first durable
                // write is exactly the window this evidence hierarchy exists for.
                if (File(dbFile.parentFile, dbName + MARKER_SUFFIX).isFile) RestorationEvidence.ACTIVATED
                else RestorationEvidence.AMBIGUOUS
            }
            MigrationState.NEVER_STARTED,
            MigrationState.IN_PROGRESS,
            MigrationState.DESTINATION_VALIDATED -> RestorationEvidence.PRE_ACTIVATION
            MigrationState.ACTIVATION_INTENT -> RestorationEvidence.AMBIGUOUS
            MigrationState.ACTIVATION_COMPLETED,
            MigrationState.COMPLETION_EVIDENCE_PENDING,
            MigrationState.RETENTION_CLEANUP_COMPLETED -> RestorationEvidence.ACTIVATED
        }
    }

    /**
     * Round-8 P0-01 defect B: genuine candidate validation. A nonempty file is NEVER
     * evidence of a valid encrypted database — the candidate must open with the correct
     * key, pass SQLCipher/SQLite integrity verification and expose a readable schema.
     * Corrupted, truncated or wrong-key candidates are rejected without destruction.
     */
    fun validateEncryptedCandidate(candidate: File, passphrase: ByteArray): Boolean {
        if (!candidate.isFile || candidate.length() < 100L) return false
        return try {
            System.loadLibrary("sqlcipher")
            val db = SQLiteDatabase.openDatabase(
                candidate.absolutePath, passphrase, null,
                SQLiteDatabase.OPEN_READONLY, null, null
            )
            val integrity = try {
                db.rawQuery("PRAGMA integrity_check", null).use { c ->
                    c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)
                }
            } catch (_: Exception) { false }
            val schemaReadable = try {
                db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { c -> c.moveToFirst() }
            } catch (_: Exception) { false }
            db.close()
            integrity && schemaReadable
        } catch (_: Exception) {
            false
        }
    }

    /** Genuine plaintext SQLite validation — header alone is never sufficient. */
    fun validatePlaintextCandidate(candidate: File): Boolean {
        if (!candidate.isFile || candidate.length() < 100L) return false
        return try {
            val db = android.database.sqlite.SQLiteDatabase.openDatabase(
                candidate.absolutePath, null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            )
            val integrity = try {
                db.rawQuery("PRAGMA integrity_check", null).use { c ->
                    c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)
                }
            } catch (_: Exception) { false }
            db.close()
            integrity
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Round-9 P0-01/P0-02: authoritative live-database validation. A database path
     * existing, a nonempty file, or the absence of a plaintext SQLite header NEVER
     * establishes authority. Authority requires: successful open with the expected
     * encryption key, successful integrity verification, readable schema inventory,
     * and — when durable migration evidence implies application data was copied —
     * a non-empty schema. This single validation pathway is shared by startup and
     * retention so no conflicting duplicate logic can diverge.
     */
    enum class LiveDatabaseAuthority {
        /** Opened with the correct key, integrity verified, schema consistent with evidence. */
        VALID,
        /** No file at the live path — legitimate for fresh install or proven deletion only. */
        MISSING,
        /** File exists but cannot be opened with the expected key or fails integrity. */
        INVALID_OR_UNREADABLE,
        /** Valid encrypted database but zero application tables despite completion evidence
         *  implying data was copied — an empty schema can never silently satisfy authority. */
        EMPTY_SCHEMA_CONFLICT,
        /** Plaintext database at the live path — migration still required, not yet authoritative. */
        PLAINTEXT_UNMIGRATED,
        /** Valid encrypted database whose tables contradict durable migration provenance —
         *  a valid-but-unrelated database can never be authoritative. */
        SCHEMA_IDENTITY_MISMATCH
    }

    fun validateLiveDatabaseAuthority(dbFile: File, passphrase: ByteArray?, completionEvidenceExists: Boolean): LiveDatabaseAuthority {
        if (!dbFile.isFile) return LiveDatabaseAuthority.MISSING
        if (isPlaintextSqlite(dbFile)) return LiveDatabaseAuthority.PLAINTEXT_UNMIGRATED
        if (passphrase == null || dbFile.length() < 100L) return LiveDatabaseAuthority.INVALID_OR_UNREADABLE
        return try {
            System.loadLibrary("sqlcipher")
            val db = SQLiteDatabase.openDatabase(
                dbFile.absolutePath, passphrase, null,
                SQLiteDatabase.OPEN_READONLY, null, null
            )
            val integrity = try {
                db.rawQuery("PRAGMA integrity_check", null).use { c ->
                    c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)
                }
            } catch (_: Exception) { false }
            if (!integrity) {
                db.close()
                return LiveDatabaseAuthority.INVALID_OR_UNREADABLE
            }
            val tableNames = try {
                val names = mutableListOf<String>()
                db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%'",
                    null
                ).use { c -> while (c.moveToNext()) names.add(c.getString(0)) }
                names
            } catch (_: Exception) {
                db.close()
                return LiveDatabaseAuthority.INVALID_OR_UNREADABLE
            }
            db.close()
            if (tableNames.isEmpty() && completionEvidenceExists) return LiveDatabaseAuthority.EMPTY_SCHEMA_CONFLICT
            // Round-10 P0-03: schema-identity validation against durable migration provenance.
            // A valid encrypted database containing unrelated tables can never be authoritative
            // for a migration whose source inventory is durably recorded. Databases predating
            // provenance evidence (legitimate historical installations) degrade to structural
            // validation — the documented compatibility path.
            val inventoryFile = java.io.File(dbFile.parentFile, dbFile.name + ".migration-inventory")
            if (inventoryFile.isFile) {
                try {
                    val invObj = org.json.JSONObject(inventoryFile.readText())
                    val required = invObj.keys().asSequence().toList()
                    if (required.isNotEmpty() && !required.all { it in tableNames }) {
                        return LiveDatabaseAuthority.SCHEMA_IDENTITY_MISMATCH
                    }
                } catch (_: Exception) { /* unreadable provenance degrades to structural */ }
            }
            LiveDatabaseAuthority.VALID
        } catch (_: Exception) {
            LiveDatabaseAuthority.INVALID_OR_UNREADABLE
        }
    }

    /** True when the authority verdict permits destruction of surviving recovery material. */
    fun authorityPermitsCleanup(authority: LiveDatabaseAuthority): Boolean =
        authority == LiveDatabaseAuthority.VALID

    /**
     * Round-11 P0-3: DESTRUCTION authorization is strictly stronger than startup authority.
     * Ordinary backward-compatible startup may proceed with structural validation alone
     * (legitimate historical installations predate provenance evidence), but deleting
     * recovery material requires positive identity: durable migration provenance that is
     * present, parseable and consistent with the live database. Any evidentiary gap —
     * missing, corrupted or unpersisted inventory — means authority is UNCERTAIN, and
     * uncertain authority never authorizes destruction.
     */
    fun destructionAuthorized(dbFile: File, authority: LiveDatabaseAuthority, passphrase: ByteArray?): Boolean {
        if (authority != LiveDatabaseAuthority.VALID) return false
        // Path 1: durable migration provenance, present and parseable.
        val inventoryFile = java.io.File(dbFile.parentFile, dbFile.name + ".migration-inventory")
        if (inventoryFile.isFile) {
            try {
                val invObj = org.json.JSONObject(inventoryFile.readText())
                if (invObj.keys().hasNext()) return true // schema consistency already verified by authority validation
            } catch (_: Exception) {
                // Corrupted provenance is uncertain authority — fall through to identity path.
            }
        }
        // Path 2: full application-schema identity — legitimate historical installations
        // predate provenance evidence. Room's identity hash plus required application
        // tables and columns is positive application identity; anything less is uncertain.
        if (passphrase == null) return false
        return try {
            System.loadLibrary("sqlcipher")
            val db = SQLiteDatabase.openDatabase(
                dbFile.absolutePath, passphrase, null,
                SQLiteDatabase.OPEN_READONLY, null, null
            )
            try {
                val tables = mutableListOf<String>()
                db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                    while (c.moveToNext()) tables.add(c.getString(0))
                }
                // Room-maintained identity is positive application evidence.
                val hasRoomIdentity = "room_master_table" in tables
                // Required application tables with their required columns.
                val hasProjects = "projects" in tables && try {
                    db.rawQuery("PRAGMA table_info(projects)", null).use { c ->
                        val cols = mutableListOf<String>()
                        while (c.moveToNext()) cols.add(c.getString(1))
                        "id" in cols && "name" in cols
                    }
                } catch (_: Exception) { false }
                hasRoomIdentity && hasProjects
            } finally {
                db.close()
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Round-6 C-01: controlled recovery for the ambiguous activation crash window.
     * Returns true when the live database path is in a definitively correct state
     * afterward (either a validated activation completed or a pre-activation original
     * restored). Returns false when the state remains genuinely ambiguous and the
     * caller MUST NOT proceed to silent empty-database creation.
     *
     * Positive recovery rules — never silent replacement, never resurrection:
     *  - ACTIVATION_INTENT evidence + validated encrypted destination surviving +
     *    live path missing → the activation was interrupted mid-commit; completing
     *    the rename finishes exactly the operation the user already consented to.
     *  - set-aside original surviving + NO validated destination → activation never
     *    completed; restoring the original returns to provable pre-activation state
     *    and migration reprocesses normally.
     *  - completion evidence present → intentional deletion or later loss; no action.
     */
    fun recoverAmbiguousActivation(
        context: Context,
        dbName: String = MAIN_DB_NAME,
        passphrase: ByteArray? = null
    ): Boolean {
        val dbFile = context.getDatabasePath(dbName)
        if (dbFile.exists()) return true // live database present — nothing ambiguous
        val backup = File(dbFile.parentFile, dbName + BACKUP_SUFFIX)
        val originalAside = File(dbFile.parentFile, "$dbName.migrated-plaintext")
        val temp = File(dbFile.parentFile, dbName + TEMP_SUFFIX)
        // No recovery material in any form: a legitimate fresh installation or a clean
        // post-completion state — nothing to recover, nothing is ambiguous.
        if (!backup.isFile && !originalAside.isFile && !temp.isFile) return true
        val evidence = restorationEvidence(dbFile, dbName)

        // Round-8 P0-01: candidates are VALIDATED before any irreversible promotion —
        // a nonempty or headerless file is never evidence of a valid encrypted database.
        val tempValid = temp.isFile && passphrase != null && validateEncryptedCandidate(temp, passphrase)
        val asideValid = originalAside.isFile && validatePlaintextCandidate(originalAside)
        val backupValid = backup.isFile && validatePlaintextCandidate(backup)

        fun restoreOriginal(source: File): Boolean {
            if (source.renameTo(dbFile)) {
                persistMigrationState(dbFile, dbName, MigrationState.IN_PROGRESS)
                return true
            }
            return false
        }

        return when (evidence) {
            RestorationEvidence.ACTIVATED -> true // intentional deletion or later loss — legitimate fresh start
            RestorationEvidence.PRE_ACTIVATION -> {
                // Round-8 P0-01 defect A — stranded original: pre-activation evidence means
                // the encrypted activation was never validated, so the plaintext original is
                // authoritative when it survives and validates. Restore and reprocess; never
                // proceed to empty creation beside unresolved material.
                when {
                    asideValid -> restoreOriginal(originalAside)
                    backupValid -> backup.copyTo(dbFile, overwrite = true).let { true }
                    originalAside.isFile || backup.isFile || temp.isFile -> false // material exists but none valid — halt
                    else -> true
                }
            }
            RestorationEvidence.AMBIGUOUS,
            RestorationEvidence.EVIDENCE_FAILURE -> {
                when {
                    // Validated encrypted destination survived — completing the activation
                    // finishes exactly the operation migration evidence supports.
                    tempValid -> {
                        if (temp.renameTo(dbFile)) {
                            persistMigrationState(dbFile, dbName, MigrationState.ACTIVATION_COMPLETED)
                            true
                        } else false
                    }
                    // The validated original survives — unwinding returns to the provable
                    // pre-activation state; migration reprocesses normally.
                    asideValid -> restoreOriginal(originalAside)
                    else -> false // genuinely ambiguous or corrupt candidates — halt, preserve everything
                }
            }
        }
    }

    /**
     * Whether startup must halt in a recovery-required condition instead of opening
     * a database: live database missing, recovery material present in any form, and
     * controlled recovery could not establish a correct state. Opening Room now would
     * silently create an empty replacement alongside legitimate recovery material.
     */
    fun isRecoveryRequired(context: Context, dbName: String = MAIN_DB_NAME): Boolean {
        val dbFile = context.getDatabasePath(dbName)
        if (dbFile.exists()) return false
        val backup = File(dbFile.parentFile, dbName + BACKUP_SUFFIX)
        val originalAside = File(dbFile.parentFile, "$dbName.migrated-plaintext")
        val temp = File(dbFile.parentFile, dbName + TEMP_SUFFIX)
        val materialExists = backup.isFile || originalAside.isFile || temp.isFile
        if (!materialExists) return false
        val evidence = restorationEvidence(dbFile, dbName)
        // Intentional deletion with proven completion is a legitimate fresh start.
        if (evidence == RestorationEvidence.ACTIVATED) return false
        if (evidence == RestorationEvidence.PRE_ACTIVATION) return false
        return true
    }

    /** Explicit operational condition surfaced when startup cannot safely proceed. */
    class MigrationRecoveryRequiredException(message: String) : IllegalStateException(message)

    @Synchronized
    fun enforceRetentionPolicy(context: Context, dbName: String = MAIN_DB_NAME, passphrase: ByteArray? = null) {
        val dbFile = context.getDatabasePath(dbName)
        val marker = File(dbFile.parentFile, dbName + MARKER_SUFFIX)
        if (!marker.isFile) {
            // Evidence repair: an encrypted live database alongside plaintext migration
            // leftovers proves the migration completed even if the marker write failed.
            // Recreate the durable evidence rather than relying on its absence — the
            // absence of the marker must never be interpretable as "migration never
            // completed" when plaintext backups still exist.
            val backupExists = File(dbFile.parentFile, dbName + BACKUP_SUFFIX).isFile ||
                File(dbFile.parentFile, "$dbName.migrated-plaintext").isFile
            // Round-9 P0-02: completion evidence may only be reconstructed for a live
            // database that passes authoritative validation — never for a merely nonempty
            // file lacking a plaintext header.
            if (backupExists && dbFile.isFile &&
                validateLiveDatabaseAuthority(dbFile, passphrase, completionEvidenceExists = false) == LiveDatabaseAuthority.VALID
            ) {
                stampMigrationCompleted(dbFile, dbName)
            }
            return
        }
        val completedAt = runCatching { marker.readText().trim().toLong() }.getOrDefault(0L)
        if (completedAt <= 0L) return
        if (System.currentTimeMillis() - completedAt < RETENTION_MS) return
        // Round-9 P0-01: retention cleanup is eligible ONLY after positive authoritative
        // validation of the live database — successful key-based open, integrity verification
        // and schema consistency. A path existing, a nonempty file or a missing plaintext
        // header can never authorize destruction of the only surviving recovery material.
        val authority = validateLiveDatabaseAuthority(dbFile, passphrase, completionEvidenceExists = true)
        if (!authorityPermitsCleanup(authority)) {
            android.util.Log.w(
                "LegacyMigration",
                "retention cleanup BLOCKED for $dbName: live database authority is $authority — " +
                    "surviving recovery material preserved"
            )
            return
        }
        // Round-11 P0-3: startup authority alone never authorizes destruction — positive
        // identity evidence (migration provenance or full application-schema identity) is
        // required. Uncertain authority preserves recovery copies indefinitely.
        if (!destructionAuthorized(dbFile, authority, passphrase)) {
            android.util.Log.w(
                "LegacyMigration",
                "retention cleanup BLOCKED for $dbName: insufficient identity evidence for destruction — recovery material preserved"
            )
            return
        }
        // Verified, ordered retention cleanup (P1-09): plaintext artifacts are deleted
        // FIRST and each deletion is verified. The completion marker is removed ONLY
        // after both plaintext copies are confirmed gone — if any deletion fails, the
        // marker survives and cleanup retries on the next startup. The reverse order
        // (marker first) would destroy the evidence that separates an interrupted
        // migration from a completed one, allowing the plaintext backup to resurrect
        // data the user already deleted.
        val plaintextArtifacts = listOf(
            File(dbFile.parentFile, dbName + BACKUP_SUFFIX),
            File(dbFile.parentFile, "$dbName.migrated-plaintext")
        )
        var artifactsGone = true
        plaintextArtifacts.forEach { artifact ->
            if (artifact.exists()) artifact.delete()
            if (artifact.exists()) artifactsGone = false
        }
        if (!artifactsGone) return
        marker.delete()
        persistMigrationState(dbFile, dbName, MigrationState.RETENTION_CLEANUP_COMPLETED)
        // Marker deletion failure is harmless: the plaintext artifacts are already
        // verified gone, so nothing can resurrect; the next startup retries.
    }

    /** Record successful migration completion for the retention policy clock.
     *  Returns false when the evidence could not be persisted — callers must treat
     *  that as an explicit state (completion evidence pending), never silence it:
     *  the marker's absence has multiple meanings, so a failed write is reported and
     *  the evidence-repair path in enforceRetentionPolicy recreates it on startup
     *  while plaintext leftovers still exist. */
    private fun sha256File(f: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun stampMigrationCompleted(dbFile: File, dbName: String): Boolean {
        return try {
            File(dbFile.parentFile, dbName + MARKER_SUFFIX).writeText(System.currentTimeMillis().toString())
            File(dbFile.parentFile, dbName + MARKER_SUFFIX).isFile
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun migrateIfNeeded(
        context: Context,
        passphrase: ByteArray,
        dbName: String = MAIN_DB_NAME
    ): MigrationReport {
        // Round-7 F-02: NO destructive cleanup, evidence rewriting or recovery-material
        // deletion happens here. The startup coordinator (ForgeDatabase) evaluates
        // durable evidence and resolves recovery BEFORE migration is ever invoked, and
        // retention cleanup runs only after every recovery decision is complete.
        val dbFile = context.getDatabasePath(dbName)
        val backup = File(dbFile.parentFile, dbName + BACKUP_SUFFIX)
        val temp = File(dbFile.parentFile, dbName + TEMP_SUFFIX)

        // Interrupted-migration recovery applies ONLY while the migration never
        // completed. Once the completion marker exists, a missing live database means
        // intentional deletion or post-migration data loss — restoring the plaintext
        // backup here would resurrect state the user deliberately removed, including
        // deleted projects, and re-expose plaintext indefinitely.
        if (!dbFile.exists() && backup.isFile) {
            // Round-5 P0-04: restoration requires POSITIVE proof the irreversible
            // activation never began. Absence of completion evidence alone is NEVER
            // sufficient — it is exactly the signature of a process death inside the
            // evidence-writing window, and restoring there would resurrect state that
            // activation already superseded (or that a user deliberately deleted).
            when (restorationEvidence(dbFile, dbName)) {
                RestorationEvidence.PRE_ACTIVATION -> backup.copyTo(dbFile, overwrite = true)
                RestorationEvidence.ACTIVATED,
                RestorationEvidence.AMBIGUOUS,
                RestorationEvidence.EVIDENCE_FAILURE -> {
                    // Do not restore — and do NOT rewrite the durable evidence either
                    // (round-7 F-02): overwriting ACTIVATION_INTENT or corrupted state
                    // here would invalidate exactly the information the recovery
                    // coordinator needs to make a safe decision. The evidence is
                    // preserved; the startup coordinator surfaces the condition.
                }
            }
        }
        // Round-7 F-02: the temporary encrypted destination is recovery material.
        // It is never deleted here — when migration legitimately reprocesses a
        // plaintext original it replaces the temp inside the copy step itself, and
        // disposition in every other state belongs to the recovery coordinator.
        if (!dbFile.isFile) return MigrationReport(migrated = false, tablesCopied = 0, rowsCopied = 0, backupPath = null)
        if (!isPlaintextSqlite(dbFile)) return MigrationReport(false, 0, 0, null)

        // Round-10 P0-02: a corrupted or truncated live database that retains its SQLite
        // header must NEVER destroy a previously healthy backup. The sequence is:
        // validate the live original FIRST, checkpoint committed WAL state into the main
        // file, stage the replacement backup separately, validate the staged copy, and
        // only then replace the previous recovery copy through a filesystem transition
        // the recovery coordinator can unwind. The prior backup survives every failure.
        if (!validatePlaintextCandidate(dbFile)) {
            android.util.Log.w(
                "LegacyMigration",
                "live plaintext database failed validation — migration halted, existing backup preserved"
            )
            return MigrationReport(migrated = false, tablesCopied = 0, rowsCopied = 0, backupPath = null)
        }
        persistMigrationState(dbFile, dbName, MigrationState.IN_PROGRESS)

        // Round-11 P0-1: GENUINELY consistent snapshot. The prior implementation ignored
        // the checkpoint result and suppressed failures, so a database with committed
        // uncheckpointed WAL content could be copied incompletely while still passing
        // integrity_check on the copy — reproduced independently by the audit.
        // Protocol: open read-write, demand a COMPLETE checkpoint (busy=0 and every WAL
        // frame checkpointed), verify the WAL sidecar is empty or absent, copy the main
        // file, then verify the source was not concurrently modified during the copy.
        // Any inconsistency halts migration safely with all recovery material preserved.
        run {
            val rw = try {
                android.database.sqlite.SQLiteDatabase.openDatabase(
                    dbFile.absolutePath, null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READWRITE
                )
            } catch (e: Exception) {
                throw IllegalStateException("snapshot consistency cannot be established: database not writable-openable — migration halted, backup preserved", e)
            }
            try {
                val journalMode = rw.rawQuery("PRAGMA journal_mode", null).use { c ->
                    if (c.moveToFirst()) c.getString(0)?.lowercase() else ""
                }
                if (journalMode == "wal") {
                    // wal_checkpoint(TRUNCATE) returns (busy, log_frames, checkpointed_frames).
                    val cur = rw.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)
                    val (busy, logFrames, ckptFrames) = cur.use { c ->
                        if (c.moveToFirst()) Triple(c.getInt(0), c.getInt(1), c.getInt(2)) else Triple(1, -1, -1)
                    }
                    if (busy != 0) {
                        throw IllegalStateException(
                            "snapshot consistency cannot be established: checkpoint busy (active readers/writers) — " +
                                "migration halted safely, existing backup preserved"
                        )
                    }
                    if (logFrames != ckptFrames) {
                        throw IllegalStateException(
                            "snapshot consistency cannot be established: incomplete checkpoint ($ckptFrames/$logFrames frames) — migration halted safely"
                        )
                    }
                }
            } finally {
                rw.close()
            }
            // Post-close verification: the WAL sidecar must now be empty or absent —
            // a non-empty sidecar means committed content outside the main file.
            val walFile = java.io.File(dbFile.absolutePath + "-wal")
            if (walFile.exists() && walFile.length() > 0) {
                throw IllegalStateException(
                    "snapshot consistency cannot be established: non-empty WAL sidecar after checkpoint — migration halted safely"
                )
            }
        }

        // Staged replacement: the previous backup is preserved until the staged copy is
        // independently validated. Rename-over replaces atomically on supported filesystems.
        val stagedBackup = File(dbFile.parentFile, dbName + BACKUP_SUFFIX + ".staged")
        stagedBackup.delete()
        // Concurrent-write invalidation: digest the source immediately before the copy
        // and again after — any divergence means a writer modified the database mid-copy
        // and the snapshot is invalid.
        val preCopyDigest = sha256File(dbFile)
        preCopyHookForTesting?.invoke(dbFile)
        dbFile.copyTo(stagedBackup, overwrite = false)
        val postCopyDigest = sha256File(dbFile)
        if (preCopyDigest != postCopyDigest) {
            stagedBackup.delete()
            throw IllegalStateException(
                "snapshot consistency cannot be established: source modified during copy — migration halted safely, backup preserved"
            )
        }
        if (!validatePlaintextCandidate(stagedBackup)) {
            stagedBackup.delete()
            throw IllegalStateException(
                "Staged migration backup failed validation — previous backup preserved, migration aborted."
            )
        }
        // Round-11 P0-2: RECOVERABLE replacement protocol — at least one complete,
        // readable recovery generation survives every interruption point. The prior
        // implementation deleted the existing backup BEFORE activation and fell back
        // to destructive copy-over; a failure in that window left zero generations.
        // Protocol: (1) retain the previous generation under a survivor name,
        // (2) activate the staged generation by rename only (never copy-over),
        // (3) revalidate the activated generation, (4) only then release the survivor.
        // Any failure restores the survivor — the previous generation is never
        // destroyed before its replacement is verified in place.
        val survivor = File(dbFile.parentFile, dbName + BACKUP_SUFFIX + ".previous")
        // Crash recovery of the replacement protocol itself: if a previous interruption
        // left the survivor generation without an active backup, restore it BEFORE anything
        // else — the invariant is that a valid generation is never absent.
        if (survivor.isFile && !backup.isFile) {
            survivor.renameTo(backup)
        }
        survivor.delete()
        if (backup.isFile) {
            if (!backup.renameTo(survivor)) {
                stagedBackup.delete()
                throw IllegalStateException(
                    "replacement protocol halted: previous generation could not be preserved — nothing was changed"
                )
            }
        }
        if (!stagedBackup.renameTo(backup)) {
            // Activation failed — restore the survivor generation exactly as it was.
            if (survivor.isFile) survivor.renameTo(backup)
            stagedBackup.delete()
            throw IllegalStateException("replacement backup activation failed — previous generation restored, migration aborted")
        }
        if (!validatePlaintextCandidate(backup)) {
            // Activated generation invalid — remove it and restore the survivor.
            backup.delete()
            if (survivor.isFile) survivor.renameTo(backup)
            throw IllegalStateException("activated replacement failed validation — previous generation restored, migration aborted")
        }
        // Replacement verified in place — only now may the survivor generation be released.
        survivor.delete()

        try {
            // 2. Read the plaintext original with the system SQLite library (plaintext
            // always opens) and copy it into the encrypted target written by SQLCipher
            // with the real raw key. This avoids any empty-key ambiguity: no database is
            // ever opened with the wrong key semantics.
            System.loadLibrary("sqlcipher")
            val plain = android.database.sqlite.SQLiteDatabase.openDatabase(
                dbFile.absolutePath, null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            )
            val inventory = tableInventoryPlain(plain)
            temp.delete()
            val target = SQLiteDatabase.openOrCreateDatabase(temp.absolutePath, passphrase, null, null)
            copyAllTables(plain, target)
            target.close()
            plain.close()

            // 4. Validate the encrypted copy by re-opening it with the real passphrase.
            val check = SQLiteDatabase.openDatabase(
                temp.absolutePath, passphrase, null,
                SQLiteDatabase.OPEN_READONLY, null, null
            )
            val migratedInventory = tableInventory(check)
            check.close()

            val missing = inventory.filter { (table, rows) ->
                (migratedInventory[table] ?: -1L) != rows
            }
            if (missing.isNotEmpty()) {
                throw IllegalStateException(
                    "Migration validation failed for: ${missing.keys.joinToString()}. Original preserved."
                )
            }

            // 5. Activate atomically: original aside (backup already exists), encrypted in place.
            // Round-5 P0-04: the predecessor evidence must be durable BEFORE the
            // irreversible transition, and its write result must be verified — an
            // ignored failure would leave the post-activation ambiguity this state
            // machine exists to prevent. If intent evidence cannot be persisted,
            // abort before anything irreversible: the original is untouched.
            val validatedWritten = persistMigrationState(dbFile, dbName, MigrationState.DESTINATION_VALIDATED)
            if (!validatedWritten) {
                throw IllegalStateException("Migration evidence could not be persisted — activation aborted before any irreversible step. Original unchanged.")
            }
            val intentWritten = persistMigrationState(dbFile, dbName, MigrationState.ACTIVATION_INTENT)
            if (!intentWritten) {
                throw IllegalStateException("Activation-intent evidence could not be persisted — activation aborted. Original unchanged.")
            }
            val originalAside = File(dbFile.parentFile, "$dbName.migrated-plaintext")
            originalAside.delete()
            if (!dbFile.renameTo(originalAside)) {
                throw IllegalStateException("Could not set aside the original database. Nothing was changed.")
            }
            if (!temp.renameTo(dbFile)) {
                // Roll back activation; nothing user-owned is lost.
                originalAside.renameTo(dbFile)
                throw IllegalStateException("Could not activate the encrypted database. Original restored.")
            }
            // Durable state BEFORE the completion marker: activation is the irreversible
            // transition, so its evidence must exist even if the process dies before the
            // marker write or the marker write itself fails.
            // Round-10 P0-03: durable migration provenance — the source table inventory
            // is persisted as activation evidence. Startup validation uses it to distinguish
            // a genuine migrated database from a valid-but-unrelated encrypted database:
            // authority requires the migration-time tables to still exist. Row counts are
            // intentionally NOT enforced on ordinary startups (data legitimately changes);
            // inventory equality is verified only as migration-time provenance.
            try {
                val invObj = org.json.JSONObject()
                inventory.forEach { (table, rows) -> invObj.put(table, rows) }
                java.io.File(dbFile.parentFile, dbName + ".migration-inventory").writeText(invObj.toString())
            } catch (_: Exception) { /* inventory evidence failure degrades validation to structural-only */ }
            val activationRecorded = persistMigrationState(dbFile, dbName, MigrationState.ACTIVATION_COMPLETED)
            val stamped = stampMigrationCompleted(dbFile, dbName)
            if (!stamped || !activationRecorded) {
                // Explicit operational condition, never silence: completion evidence is
                // pending and the resurrection guard must rely on the state machine.
                persistMigrationState(dbFile, dbName, MigrationState.COMPLETION_EVIDENCE_PENDING)
            }
            val totalRows = inventory.values.sum()
            return MigrationReport(true, inventory.size, totalRows, backup.absolutePath, completionEvidencePending = !stamped)
        } catch (e: Exception) {
            temp.delete()
            if (!dbFile.exists() && backup.isFile) backup.copyTo(dbFile, overwrite = true)
            throw IllegalStateException(
                "Database encryption migration failed safely — your original database is unchanged at " +
                    dbFile.absolutePath + " (backup: " + backup.absolutePath + "). Cause: " + (e.message ?: e),
                e
            )
        }
    }

    private fun copyAllTables(
        plain: android.database.sqlite.SQLiteDatabase,
        target: SQLiteDatabase
    ) {
        val schema = mutableMapOf<String, String>()
        plain.rawQuery(
            "SELECT name, sql FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND sql IS NOT NULL",
            null
        ).use { c -> while (c.moveToNext()) schema[c.getString(0)] = c.getString(1) }
        schema.forEach { (table, ddl) -> target.execSQL(ddl) }
        // Preserve AUTOINCREMENT counters so re-inserted rows keep their key space.
        val hasSeq = plain.rawQuery(
            "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='sqlite_sequence'", null
        ).use { c -> c.moveToFirst() && c.getLong(0) > 0L }
        if (hasSeq) {
            plain.rawQuery("SELECT name, seq FROM sqlite_sequence", null).use { c ->
                while (c.moveToNext()) {
                    val values = android.content.ContentValues()
                    values.put("name", c.getString(0))
                    values.put("seq", c.getLong(1))
                    runCatching { target.insert("sqlite_sequence", null, values) }
                }
            }
        }
        schema.keys.forEach { table ->
            plain.rawQuery("SELECT * FROM \"$table\"", null).use { c ->
                while (c.moveToNext()) {
                    val values = android.content.ContentValues()
                    for (i in 0 until c.columnCount) {
                        val col = c.getColumnName(i)
                        when (c.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_INTEGER -> values.put(col, c.getLong(i))
                            android.database.Cursor.FIELD_TYPE_FLOAT -> values.put(col, c.getDouble(i))
                            android.database.Cursor.FIELD_TYPE_BLOB -> values.put(col, c.getBlob(i))
                            android.database.Cursor.FIELD_TYPE_NULL -> values.putNull(col)
                            else -> values.put(col, c.getString(i))
                        }
                    }
                    target.insert(table, null, values)
                }
            }
        }
    }

    private fun tableInventoryPlain(db: android.database.sqlite.SQLiteDatabase): Map<String, Long> {
        val tables = mutableListOf<String>()
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'",
            null
        ).use { c -> while (c.moveToNext()) tables.add(c.getString(0)) }
        return tables.associateWith { table ->
            db.rawQuery("SELECT COUNT(*) FROM \"$table\"", null).use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            }
        }
    }

    private fun tableInventory(db: SQLiteDatabase): Map<String, Long> {
        val tables = mutableListOf<String>()
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'",
            null
        ).use { c -> while (c.moveToNext()) tables.add(c.getString(0)) }
        return tables.associateWith { table ->
            db.rawQuery("SELECT COUNT(*) FROM \"$table\"", null).use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            }
        }
    }
}
