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
        val backupPath: String?
    )

    @Synchronized
    fun migrateIfNeeded(
        context: Context,
        passphrase: ByteArray,
        dbName: String = MAIN_DB_NAME
    ): MigrationReport {
        val dbFile = context.getDatabasePath(dbName)
        val backup = File(dbFile.parentFile, dbName + BACKUP_SUFFIX)
        val temp = File(dbFile.parentFile, dbName + TEMP_SUFFIX)

        // Interrupted-migration recovery: a previous attempt may have died at any point.
        // The invariant throughout is: if the backup exists, the original bytes are safe.
        if (!dbFile.exists() && backup.isFile) {
            // Crash after the original was moved aside but before activation: restore.
            backup.copyTo(dbFile, overwrite = true)
        }
        if (temp.exists()) temp.delete()
        if (!dbFile.isFile) return MigrationReport(migrated = false, tablesCopied = 0, rowsCopied = 0, backupPath = null)
        if (!isPlaintextSqlite(dbFile)) return MigrationReport(false, 0, 0, null)

        // 1. Preserve the original first.
        backup.delete()
        dbFile.copyTo(backup, overwrite = false)

        try {
            // 2. Open the plaintext original read-only with SQLCipher (empty key opens plaintext).
            System.loadLibrary("sqlcipher")
            val source = SQLiteDatabase.openDatabase(
                dbFile.absolutePath, "", null,
                SQLiteDatabase.OPEN_READONLY,
                null, null
            )
            // 3. Attach a fresh encrypted target and export everything into it.
            val hexKey = passphrase.joinToString("") { "%02x".format(it) }
            source.rawExecSQL("ATTACH DATABASE '${temp.absolutePath}' AS encrypted KEY \"x'$hexKey'\"")
            source.rawExecSQL("SELECT sqlcipher_export('encrypted')")
            source.rawExecSQL("DETACH DATABASE encrypted")
            val inventory = tableInventory(source)
            source.close()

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
            val totalRows = inventory.values.sum()
            return MigrationReport(true, inventory.size, totalRows, backup.absolutePath)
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
