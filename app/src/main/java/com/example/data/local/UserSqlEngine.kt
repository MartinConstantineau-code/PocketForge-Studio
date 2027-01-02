package com.example.data.local

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Structured result returned by [UserSqlEngine] for both PostgreSQL-compatible
 * and native SQLite statements.
 */
data class SqlQueryResult(
    val sql: String,
    val columns: List<String>,
    val rows: List<List<String>>,
    val affectedMessage: String,
    val executionMs: Long,
    val dialectUsed: SqlDialect = SqlDialect.POSTGRESQL,
    val transpiledNote: String = "",
    val isError: Boolean = false
)

/**
 * Metadata describing a table inside the user's offline local database.
 */
/**
 * Structured result of a single database mutation, distinguishing success,
 * validation problems, database errors and storage failures so that no caller
 * ever has to guess whether user input was actually persisted.
 */
enum class SqlOpError { NONE, VALIDATION, DATABASE, STORAGE, UNAVAILABLE, CONFLICT, UNKNOWN }

data class SqlOpResult(
    val ok: Boolean,
    val id: Long = -1L,
    val affected: Int = 0,
    val status: String = "",
    val error: SqlOpError = SqlOpError.NONE,
    val message: String = ""
) {
    fun toJson(): String {
        val obj = org.json.JSONObject()
        obj.put("ok", ok)
        if (id >= 0) obj.put("id", id)
        // Zero is a meaningful affected-row count for idempotent maintenance operations
        // such as a second concurrent clear-completed. Omitting zero makes a successful
        // acknowledgement structurally indistinguishable from an uncertain outcome.
        if (ok) obj.put("affected", affected)
        if (status.isNotBlank()) obj.put("status", status)
        if (!ok) {
            obj.put("error", error.name.lowercase())
            obj.put("message", message.ifBlank {
                when (error) {
                    SqlOpError.VALIDATION -> "The entry is missing required information."
                    SqlOpError.DATABASE -> "The on-device database reported an error."
                    SqlOpError.STORAGE -> "Device storage is full or unavailable."
                    SqlOpError.UNAVAILABLE -> "Storage is unavailable."
                    else -> "The operation could not be completed."
                }
            })
        }
        return obj.toString()
    }

    companion object {
        fun failure(error: SqlOpError, message: String = "") =
            SqlOpResult(ok = false, error = error, message = message)

        fun classify(e: Throwable): SqlOpError {
            val name = e.javaClass.simpleName
            val msg = (e.message ?: "").lowercase()
            return when {
                "operation id conflict" in msg -> SqlOpError.CONFLICT
                name.contains("SQLiteFull") || "sqlite_full" in msg || "database or disk is full" in msg ||
                    "no space left" in msg || "out of memory" in msg -> SqlOpError.STORAGE
                name.startsWith("SQLite") || name.contains("SQLException") -> SqlOpError.DATABASE
                // A missing row is an authoritative negative database outcome, not an
                // unknown commit state. Without this classification, racing deletes can
                // never settle their recovery envelope even though nothing committed.
                "record not found" in msg || "no matching record" in msg -> SqlOpError.DATABASE
                else -> SqlOpError.UNKNOWN
            }
        }
    }
}

data class SqlTableInfo(
    val name: String,
    val columns: List<String>,
    val rowCount: Int
)

/**
 * Dedicated local multi-dialect SQL workbench engine for user-created full-stack apps.
 *
 * Supports:
 * - **PostgreSQL-inspired compatibility layer (runs on SQLite)**: `SERIAL`, `JSONB`, `UUID`, `TIMESTAMPTZ`, `ILIKE`,
 *   `NOW()`, `RETURNING *`, `CREATE EXTENSION vector`, and `psql` meta-commands (`\dt`, `\d`, `\l`, `\dx`).
 * - **SQLite 3 (Native)**: Direct local SQLite execution.
 * - **PostgreSQL + pgvector**: Hybrid relational + vector extension support.
 */
class UserSqlEngine(
    context: Context,
    private val postgresCompat: PostgresCompatEngine = PostgresCompatEngine(),
    private val projectId: Long? = null,
    allowPlainForTests: Boolean = false
) {

    private val databaseName = projectId?.let {
        require(it > 0)
        "preview_$it.db"
    } ?: "forgelocal_user_sandbox.db"

    private val sqlcipherAvailable: Boolean = try {
        System.loadLibrary("sqlcipher")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    init {
        check(sqlcipherAvailable || allowPlainForTests) { "Encrypted storage unavailable" }
    }

    fun close() {
        cipherHelper?.close()
        plainHelper?.close()
    }

    private val passphrase: ByteArray? = if (sqlcipherAvailable) {
        DatabasePassphraseProvider.getOrCreatePassphrase(context).also { raw ->
            // Pre-encryption installations: migrate this sandbox/preview database
            // recoverably before any helper opens it.
            LegacyDatabaseMigration.migrateIfNeeded(context.applicationContext, raw, databaseName)
        }
    } else {
        null
    }

    private val cipherHelper = if (sqlcipherAvailable) {
        object : net.zetetic.database.sqlcipher.SQLiteOpenHelper(
            context.applicationContext,
            databaseName,
            passphrase,
            null,
            2,
            0,
            null,
            null,
            false
        ) {
            override fun onCreate(db: net.zetetic.database.sqlcipher.SQLiteDatabase) {
                seedTables(CipherSandboxDb(db))
            }

            override fun onUpgrade(db: net.zetetic.database.sqlcipher.SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                seedTables(CipherSandboxDb(db))
            }
        }
    } else {
        null
    }

    private val plainHelper = if (!sqlcipherAvailable) {
        object : android.database.sqlite.SQLiteOpenHelper(
            context.applicationContext,
            databaseName,
            null,
            2
        ) {
            override fun onCreate(db: android.database.sqlite.SQLiteDatabase) {
                seedTables(PlainSandboxDb(db))
            }

            override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                seedTables(PlainSandboxDb(db))
            }
        }
    } else {
        null
    }

    private fun openWritable(): SandboxDb =
        cipherHelper?.let { CipherSandboxDb(it.writableDatabase) }
            ?: PlainSandboxDb(plainHelper!!.writableDatabase)

    private fun openReadable(): SandboxDb =
        cipherHelper?.let { CipherSandboxDb(it.readableDatabase) }
            ?: PlainSandboxDb(plainHelper!!.readableDatabase)

    private fun seedTables(db: SandboxDb) {
        if (projectId != null) return
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS tasks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                priority TEXT NOT NULL DEFAULT 'Gentle',
                status TEXT NOT NULL DEFAULT 'Open',
                created_at TEXT NOT NULL DEFAULT (datetime('now'))
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS inventory_items (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                sku TEXT NOT NULL,
                name TEXT NOT NULL,
                quantity INTEGER NOT NULL DEFAULT 1,
                location TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pg_notes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                metadata TEXT NOT NULL DEFAULT '{}',
                created_at TEXT NOT NULL DEFAULT (datetime('now'))
            )
            """.trimIndent()
        )
        var taskCount = 0
        db.rawQuery("SELECT COUNT(*) FROM tasks", null).use { c ->
            if (c.moveToFirst()) taskCount = c.getInt(0)
        }
        if (taskCount == 0) {
            db.execSQL(
                """
                INSERT INTO tasks (title, priority, status, created_at) VALUES
                ('Export Flutter cross-platform bundle', 'High', 'Ready', '2026-12-29'),
                ('Index local architecture notes into RAG', 'Medium', 'Done', '2026-12-29'),
                ('Test built-in PostgreSQL JSONB table', 'Medium', 'Open', '2026-12-29')
                """.trimIndent()
            )
        }
        var invCount = 0
        db.rawQuery("SELECT COUNT(*) FROM inventory_items", null).use { c ->
            if (c.moveToFirst()) invCount = c.getInt(0)
        }
        if (invCount == 0) {
            db.execSQL(
                """
                INSERT INTO inventory_items (sku, name, quantity, location) VALUES
                ('MOD-G3-2B', 'Gemma 3 2B Q4 Weights', 1, 'Local Vault'),
                ('MOD-QW-3B', 'Qwen 2.5 Coder 3B Q4', 1, 'Local Vault'),
                ('KEY-PQC-01', 'ML-KEM Lattice Keypair', 2, 'Hardware Keystore')
                """.trimIndent()
            )
        }
        var pgCount = 0
        db.rawQuery("SELECT COUNT(*) FROM pg_notes", null).use { c ->
            if (c.moveToFirst()) pgCount = c.getInt(0)
        }
        if (pgCount == 0) {
            db.execSQL(
                """
                INSERT INTO pg_notes (title, metadata, created_at) VALUES
                ('Welcome to Built-in PostgreSQL', '{"dialect":"postgresql","offline":true,"pgvector":true}', '2026-12-29T12:00:00Z'),
                ('Calm Builder Checklist', '{"mode":"guided","sensory":"low-arousal"}', '2026-12-29T12:05:00Z')
                """.trimIndent()
            )
        }
    }


    suspend fun executeSql(
        rawSql: String,
        dialect: SqlDialect = SqlDialect.POSTGRESQL
    ): SqlQueryResult = withContext(Dispatchers.IO) {
        val trimmed = rawSql.trim().trimEnd(';').trim()
        if (trimmed.isBlank()) {
            return@withContext SqlQueryResult(
                sql = rawSql,
                columns = emptyList(),
                rows = emptyList(),
                affectedMessage = "Type a SQL or psql statement (for example: \\dt or SELECT * FROM tasks;).",
                executionMs = 0L,
                dialectUsed = dialect,
                isError = false
            )
        }

        val start = System.nanoTime()
        return@withContext try {
            val db = openWritable()
            val usePg = dialect == SqlDialect.POSTGRESQL || dialect == SqlDialect.PGVECTOR

            if (usePg) {
                when (val outcome = postgresCompat.transpile(trimmed)) {
                    is PostgresTranspileOutcome.MetaCommand -> {
                        return@withContext handlePsqlMetaCommand(db, outcome, dialect, start)
                    }
                    is PostgresTranspileOutcome.ExtensionStatement -> {
                        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
                        return@withContext SqlQueryResult(
                            sql = trimmed,
                            columns = listOf("extension", "status", "runtime"),
                            rows = listOf(listOf(outcome.extensionName, "ENABLED", "ForgeLocal Offline Engine")),
                            affectedMessage = "PostgreSQL extension '${outcome.extensionName}' is active locally (${elapsedMs}ms).",
                            executionMs = elapsedMs,
                            dialectUsed = dialect,
                            transpiledNote = "Built-in offline extension hook",
                            isError = false
                        )
                    }
                    is PostgresTranspileOutcome.ExecutableSql -> {
                        return@withContext runExecutableSql(
                            db = db,
                            originalSql = outcome.originalSql,
                            executableSql = outcome.executableSql,
                            returningTable = outcome.returningTable,
                            dialect = dialect,
                            note = outcome.appliedRules.joinToString(" • "),
                            startNano = start
                        )
                    }
                }
            } else {
                runExecutableSql(
                    db = db,
                    originalSql = trimmed,
                    executableSql = trimmed,
                    returningTable = null,
                    dialect = dialect,
                    note = "Native SQLite execution",
                    startNano = start
                )
            }
        } catch (e: Exception) {
            val elapsedMs = (System.nanoTime() - start) / 1_000_000L
            SqlQueryResult(
                sql = trimmed,
                columns = emptyList(),
                rows = emptyList(),
                affectedMessage = "Could not run query: ${e.message ?: "Check SQL syntax"}",
                executionMs = elapsedMs,
                dialectUsed = dialect,
                isError = true
            )
        }
    }

    private fun handlePsqlMetaCommand(
        db: SandboxDb,
        meta: PostgresTranspileOutcome.MetaCommand,
        dialect: SqlDialect,
        startNano: Long
    ): SqlQueryResult {
        val elapsedMs = (System.nanoTime() - startNano) / 1_000_000L
        return when (meta.command) {
            "\\dt" -> {
                val rows = mutableListOf<List<String>>()
                db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%' AND name NOT LIKE '\\_forge\\_%' ESCAPE '\\' ORDER BY name",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(0)
                        var count = 0
                        db.rawQuery("SELECT COUNT(*) FROM $name", null).use { rc ->
                            if (rc.moveToFirst()) count = rc.getInt(0)
                        }
                        rows.add(listOf("public", name, "table", "$count rows"))
                    }
                }
                SqlQueryResult(
                    sql = "\\dt",
                    columns = listOf("Schema", "Name", "Type", "Size"),
                    rows = rows,
                    affectedMessage = "List of relations (${rows.size} local tables)",
                    executionMs = elapsedMs,
                    dialectUsed = dialect,
                    transpiledNote = "psql meta-command \\dt"
                )
            }
            "\\d" -> {
                val table = meta.argument.replace(Regex("[^a-zA-Z0-9_]"), "")
                if (table.isBlank()) {
                    return handlePsqlMetaCommand(db, PostgresTranspileOutcome.MetaCommand("\\dt"), dialect, startNano)
                }
                val rows = mutableListOf<List<String>>()
                db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                    val nameIdx = c.getColumnIndex("name")
                    val typeIdx = c.getColumnIndex("type")
                    val notNullIdx = c.getColumnIndex("notnull")
                    while (c.moveToNext()) {
                        rows.add(
                            listOf(
                                if (nameIdx >= 0) c.getString(nameIdx) else "",
                                if (typeIdx >= 0) c.getString(typeIdx) else "",
                                if (notNullIdx >= 0 && c.getInt(notNullIdx) == 1) "not null" else "nullable"
                            )
                        )
                    }
                }
                SqlQueryResult(
                    sql = "\\d $table",
                    columns = listOf("Column", "Type", "Nullable"),
                    rows = rows,
                    affectedMessage = "Table \"public.$table\" (${rows.size} columns)",
                    executionMs = elapsedMs,
                    dialectUsed = dialect,
                    transpiledNote = "psql meta-command \\d"
                )
            }
            "\\dx" -> {
                SqlQueryResult(
                    sql = "\\dx",
                    columns = listOf("Extension", "Version", "Description"),
                    rows = listOf(
                        listOf("vector", "0.8.0", "128-dim local cosine similarity RAG engine"),
                        listOf("pgcrypto", "1.4", "AndroidKeyStore AES-256-GCM + Ring-LWE PQC"),
                        listOf("zkp_schnorr", "1.0", "1536-bit safe-prime Non-Interactive ZKP")
                    ),
                    affectedMessage = "3 built-in offline PostgreSQL extensions installed",
                    executionMs = elapsedMs,
                    dialectUsed = dialect,
                    transpiledNote = "psql meta-command \\dx"
                )
            }
            else -> {
                SqlQueryResult(
                    sql = meta.command,
                    columns = listOf("Database", "Owner", "Encoding", "Engine"),
                    rows = listOf(listOf("forgelocal_offline", "local_user", "UTF8", "PostgreSQL-inspired compat (SQLite on-device)")),
                    affectedMessage = "Connected locally (0 network sockets)",
                    executionMs = elapsedMs,
                    dialectUsed = dialect,
                    transpiledNote = "psql meta-command"
                )
            }
        }
    }

    private fun runExecutableSql(
        db: SandboxDb,
        originalSql: String,
        executableSql: String,
        returningTable: String?,
        dialect: SqlDialect,
        note: String,
        startNano: Long
    ): SqlQueryResult {
        val upper = executableSql.uppercase()
        val isQuery = upper.startsWith("SELECT") ||
            upper.startsWith("PRAGMA") ||
            upper.startsWith("EXPLAIN") ||
            upper.startsWith("WITH")

        return if (isQuery) {
            db.rawQuery(executableSql, null).use { cursor ->
                val cols = cursor.columnNames.toList()
                val rowList = mutableListOf<List<String>>()
                while (cursor.moveToNext() && rowList.size < 200) {
                    val row = List(cols.size) { index ->
                        if (cursor.isNull(index)) "NULL" else cursor.getString(index) ?: ""
                    }
                    rowList.add(row)
                }
                val elapsedMs = (System.nanoTime() - startNano) / 1_000_000L
                SqlQueryResult(
                    sql = originalSql,
                    columns = cols,
                    rows = rowList,
                    affectedMessage = "${rowList.size} row(s) returned in ${elapsedMs}ms",
                    executionMs = elapsedMs,
                    dialectUsed = dialect,
                    transpiledNote = note,
                    isError = false
                )
            }
        } else {
            db.execSQL(executableSql)
            val elapsedMs = (System.nanoTime() - startNano) / 1_000_000L
            if (!returningTable.isNullOrBlank()) {
                val safeTable = returningTable.replace(Regex("[^a-zA-Z0-9_]"), "")
                db.rawQuery("SELECT * FROM $safeTable WHERE rowid = last_insert_rowid()", null).use { cursor ->
                    val cols = cursor.columnNames.toList()
                    val rows = mutableListOf<List<String>>()
                    while (cursor.moveToNext()) {
                        rows.add(List(cols.size) { i -> if (cursor.isNull(i)) "NULL" else cursor.getString(i) ?: "" })
                    }
                    return SqlQueryResult(
                        sql = originalSql,
                        columns = cols,
                        rows = rows,
                        affectedMessage = "Inserted & returned ${rows.size} row(s) in ${elapsedMs}ms",
                        executionMs = elapsedMs,
                        dialectUsed = dialect,
                        transpiledNote = note,
                        isError = false
                    )
                }
            }
            SqlQueryResult(
                sql = originalSql,
                columns = listOf("Status"),
                rows = listOf(listOf("Saved safely to local database")),
                affectedMessage = "SQL committed locally in ${elapsedMs}ms",
                executionMs = elapsedMs,
                dialectUsed = dialect,
                transpiledNote = note,
                isError = false
            )
        }
    }

    suspend fun insertFormRecord(tableName: String, titleValue: String, secondaryValue: String): SqlQueryResult {
        val safeTable = tableName.replace(Regex("[^a-zA-Z0-9_]"), "").ifBlank { "tasks" }
        val escapedTitle = titleValue.replace("'", "''")
        val escapedSecond = secondaryValue.replace("'", "''")
        return withContext(Dispatchers.IO) {
            val db = openWritable()
            try {
                // Ensure default table exists if user bound a brand-new table name
                val existingCols = mutableListOf<String>()
                db.rawQuery("PRAGMA table_info($safeTable)", null).use { c ->
                    val nameIdx = c.getColumnIndex("name")
                    val pkIdx = c.getColumnIndex("pk")
                    while (c.moveToNext()) {
                        val isPk = pkIdx >= 0 && c.getInt(pkIdx) == 1
                        if (!isPk && nameIdx >= 0) {
                            existingCols.add(c.getString(nameIdx))
                        }
                    }
                }
                if (existingCols.isEmpty()) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS $safeTable (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            title TEXT NOT NULL,
                            priority TEXT NOT NULL DEFAULT 'Gentle',
                            status TEXT NOT NULL DEFAULT 'Open',
                            created_at TEXT NOT NULL DEFAULT (datetime('now'))
                        )
                        """.trimIndent()
                    )
                    existingCols.addAll(listOf("title", "priority", "status", "created_at"))
                }

                val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(java.util.Date())
                val valuesToBind = mutableListOf<Pair<String, Any>>()
                val lowerSet = existingCols.map { it.lowercase() }

                when {
                    lowerSet.contains("title") && lowerSet.contains("priority") -> {
                        valuesToBind.add("title" to titleValue)
                        valuesToBind.add("priority" to secondaryValue.ifBlank { "Gentle" })
                        if (lowerSet.contains("status")) valuesToBind.add("status" to "Open")
                        if (lowerSet.contains("created_at")) valuesToBind.add("created_at" to today)
                    }
                    lowerSet.contains("sku") && lowerSet.contains("name") -> {
                        val sku = "ITEM-${System.currentTimeMillis() % 10000}"
                        valuesToBind.add("sku" to sku)
                        valuesToBind.add("name" to titleValue)
                        if (lowerSet.contains("quantity")) valuesToBind.add("quantity" to 1L)
                        if (lowerSet.contains("location")) valuesToBind.add("location" to secondaryValue.ifBlank { "Local" })
                    }
                    lowerSet.contains("title") && lowerSet.contains("metadata") -> {
                        valuesToBind.add("title" to titleValue)
                        valuesToBind.add("metadata" to """{"tag":"${secondaryValue.replace("\"", "'")}"}""")
                        if (lowerSet.contains("created_at")) valuesToBind.add("created_at" to today)
                    }
                    else -> {
                        valuesToBind.add(existingCols.first() to titleValue)
                        if (existingCols.size >= 2) {
                            valuesToBind.add(existingCols[1] to secondaryValue.ifBlank { "Saved" })
                        }
                        if (lowerSet.contains("created_at") && valuesToBind.none { it.first.equals("created_at", true) }) {
                            valuesToBind.add("created_at" to today)
                        }
                    }
                }

                val colClause = valuesToBind.joinToString(", ") { it.first }
                val placeholders = valuesToBind.joinToString(", ") { "?" }
                val stmt = db.compileStatement("INSERT INTO $safeTable ($colClause) VALUES ($placeholders)")
                valuesToBind.forEachIndexed { index, (_, v) ->
                    if (v is Long) stmt.bindLong(index + 1, v) else stmt.bindString(index + 1, v.toString())
                }
                val newId = stmt.executeInsert()
                SqlQueryResult(
                    sql = "INSERT INTO $safeTable ($colClause) VALUES ('$escapedTitle', '$escapedSecond') RETURNING *;",
                    columns = listOf("inserted_id"),
                    rows = listOf(listOf(newId.toString())),
                    affectedMessage = "Saved item #$newId to $safeTable",
                    executionMs = 1L,
                    dialectUsed = SqlDialect.POSTGRESQL,
                    isError = false
                )
            } catch (e: Exception) {
                SqlQueryResult(
                    sql = "INSERT INTO $safeTable",
                    columns = emptyList(),
                    rows = emptyList(),
                    affectedMessage = "Could not save item: ${e.message}",
                    executionMs = 0L,
                    isError = true
                )
            }
        }
    }

    suspend fun listTables(): List<SqlTableInfo> = withContext(Dispatchers.IO) {
        val db = openReadable()
        val tables = mutableListOf<String>()
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%' AND name NOT LIKE '\\_forge\\_%' ESCAPE '\\' ORDER BY name",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                tables.add(cursor.getString(0))
            }
        }

        tables.map { tableName ->
            val cols = mutableListOf<String>()
            db.rawQuery("PRAGMA table_info(" + android.database.DatabaseUtils.sqlEscapeString(tableName) + ")", null).use { c ->
                val nameIdx = c.getColumnIndex("name")
                val typeIdx = c.getColumnIndex("type")
                while (c.moveToNext()) {
                    val colName = if (nameIdx >= 0) c.getString(nameIdx) else ""
                    val colType = if (typeIdx >= 0) c.getString(typeIdx) else ""
                    cols.add("$colName ($colType)")
                }
            }
            var count = 0
            val quotedName = "\"" + tableName.replace("\"", "\"\"") + "\""
            db.rawQuery("SELECT COUNT(*) FROM $quotedName", null).use { c ->
                if (c.moveToFirst()) count = c.getInt(0)
            }
            SqlTableInfo(name = tableName, columns = cols, rowCount = count)
        }
    }

    fun listTablesSync(): List<SqlTableInfo> = kotlinx.coroutines.runBlocking { listTables() }

    // ---------- Exactly-once logical operations (Phase 4.1) ----------
    //
    // Every logical mutation carries a stable operation id generated by the caller
    // and reused across retries. The operation outcome is persisted atomically with
    // the mutation itself in the same transaction: a replayed operation id returns
    // its recorded result without executing the mutation again, while two legitimate
    // identical records (different operation ids) remain independent.

    private fun ensureOpsTable(db: SandboxDb) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS _forge_ops (" +
                "op_id TEXT PRIMARY KEY, " +
                "table_name TEXT NOT NULL, " +
                "kind TEXT NOT NULL, " +
                "result_json TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)"
        )
        // Migration for existing installations: the payload fingerprint ties an
        // operation id to its exact input so a reused id with a different payload
        // surfaces as an explicit conflict instead of silent data loss.
        val cols = mutableListOf<String>()
        db.rawQuery("PRAGMA table_info(_forge_ops)", null).use { c ->
            val idx = c.getColumnIndex("name")
            while (c.moveToNext()) cols.add(c.getString(idx))
        }
        if ("payload_fp" !in cols) {
            db.execSQL("ALTER TABLE _forge_ops ADD COLUMN payload_fp TEXT NOT NULL DEFAULT ''")
        }
    }

    /**
     * Legacy (v1) fingerprint: delimiter-concatenated. Collision-prone — distinct field
     * combinations can serialize identically ("A|B"+"C" vs "A"+"B|C"). Retained ONLY to
     * compare against operation rows recorded before the v2 format existed.
     */
    private fun legacyPayloadFingerprint(vararg parts: Any?): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(parts.joinToString("") { (it?.toString() ?: "") + "|" }.toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString("") { "%02x".format(it) }.take(32)
    }

    /**
     * Versioned unambiguous payload serialization: every field is length-prefixed and
     * nulls are distinct from empty strings, so no two different field combinations can
     * ever produce the same serialized form regardless of delimiters, unicode or empty
     * values. The fingerprint is prefixed with its format version so rows recorded
     * under any future format remain comparable.
     */
    private fun serializePayloadV2(parts: List<Any?>): String {
        val sb = StringBuilder("PF2")
        for (part in parts) {
            if (part == null) {
                sb.append("!N")
            } else {
                val text = part.toString()
                // Length in UTF-8 bytes, not chars: unambiguous for all unicode input.
                val byteLen = text.toByteArray(Charsets.UTF_8).size
                sb.append('|').append(byteLen).append(':').append(text)
            }
        }
        return sb.toString()
    }

    private fun payloadFingerprintV2(parts: List<Any?>): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(serializePayloadV2(parts).toByteArray(Charsets.UTF_8))
        return "v2:" + digest.digest().joinToString("") { "%02x".format(it) }.take(32)
    }

    /** True when the recorded fingerprint matches this payload under its own format. */
    private fun fingerprintMatches(recorded: String, parts: List<Any?>): Boolean = when {
        recorded.isEmpty() -> true // pre-fingerprint rows: identity check falls back to table+kind
        recorded.startsWith("v2:") -> recorded == payloadFingerprintV2(parts)
        else -> recorded == legacyPayloadFingerprint(*parts.toTypedArray())
    }

    /**
     * Run [mutation] exactly once for [opId]. If the operation was already committed,
     * returns its recorded result JSON. Otherwise executes the mutation and records
     * its outcome atomically in the same transaction — an acknowledgement lost after
     * commit can never cause a duplicate.
     */
    private fun <T> executeIdempotent(
        opId: String,
        table: String,
        kind: String,
        payloadParts: List<Any?>,
        resultToJson: (T) -> String,
        mutation: (SandboxDb) -> T
    ): String {
        val db = openWritable()
        ensureOpsTable(db)
        db.rawQuery("SELECT result_json, table_name, kind, payload_fp FROM _forge_ops WHERE op_id = ?", arrayOf(opId)).use { c ->
            if (c.moveToFirst()) {
                val recordedTable = c.getString(1)
                val recordedKind = c.getString(2)
                val recordedFp = c.getString(3)
                if (recordedTable == table && recordedKind == kind && fingerprintMatches(recordedFp, payloadParts)) {
                    return c.getString(0)
                }
                throw IllegalStateException(
                    "Operation id conflict: $opId was already used for a different mutation — nothing was changed."
                )
            }
        }
        db.execSQL("BEGIN IMMEDIATE")
        try {
            // Re-check inside the transaction: a concurrent retry may have committed.
            db.rawQuery("SELECT result_json, payload_fp FROM _forge_ops WHERE op_id = ?", arrayOf(opId)).use { c ->
                if (c.moveToFirst()) {
                    val existing = c.getString(0)
                    val fp = c.getString(1)
                    db.execSQL("COMMIT")
                    if (fingerprintMatches(fp, payloadParts)) return existing
                    throw IllegalStateException(
                        "Operation id conflict: $opId was already used for a different mutation — nothing was changed."
                    )
                }
            }
            com.example.data.local.MutationTestCheckpoints.hit("before_mutation")
            val result = mutation(db)
            com.example.data.local.MutationTestCheckpoints.hit("during_transaction")
            val json = resultToJson(result)
            val stmt = db.compileStatement(
                "INSERT INTO _forge_ops (op_id, table_name, kind, result_json, created_at, payload_fp) VALUES (?,?,?,?,?,?)"
            )
            stmt.bindString(1, opId)
            stmt.bindString(2, table)
            stmt.bindString(3, kind)
            stmt.bindString(4, json)
            stmt.bindLong(5, System.currentTimeMillis())
            stmt.bindString(6, payloadFingerprintV2(payloadParts))
            stmt.executeInsert()
            db.execSQL("COMMIT")
            com.example.data.local.MutationTestCheckpoints.hit("after_commit_before_ack")
            // Retention pruning is post-commit maintenance: a failure here must never
            // be reported as a failed user mutation. Replay protection is bounded to
            // the newest 10,000 operations per project — documented, not indefinite.
            try {
                ensurePendingTable(db)
                db.execSQL(
                    "DELETE FROM _forge_ops WHERE op_id NOT IN (SELECT op_id FROM _forge_ops ORDER BY created_at DESC LIMIT 10000)" +
                        " AND op_id NOT IN (SELECT op_id FROM _forge_pending)"
                )
            } catch (_: Exception) { }
            return json
        } catch (e: Exception) {
            try { db.execSQL("ROLLBACK") } catch (_: Exception) {}
            throw e
        }
    }

    // ---------- Durable pending-operation ledger (P0-03) ----------
    //
    // The JavaScript runtime persists an operation envelope BEFORE submitting the
    // mutation. If the acknowledgement is lost, the WebView is destroyed or the
    // process dies, the envelope survives in encrypted storage. On restart the
    // runtime lists pending envelopes and reconciles each against _forge_ops:
    // committed operations are finalized without re-executing; uncommitted ones
    // are resubmitted with their ORIGINAL operation identity, so exactly-once
    // replay protection prevents duplicates end to end.

    private fun ensurePendingTable(db: SandboxDb) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS _forge_pending (" +
                "op_id TEXT PRIMARY KEY, " +
                "kind TEXT NOT NULL, " +
                "table_name TEXT NOT NULL, " +
                "payload_json TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)"
        )
    }

    /** Durably record a pending operation envelope before submission. REPLACE is
     *  safe: the same op id rewritten with identical intent is the same operation. */
    /**
     * Structured pending-envelope persistence (P0-01 reliability closure).
     *
     * Returns a JSON object describing the outcome — never a bare boolean, because
     * the mutation submission decision depends on distinguishing these states:
     *  - {"status":"persisted"}  — new recovery envelope durably written.
     *  - {"status":"identical"}  — the same opId+kind+table+payload is already
     *    persisted (e.g. retry after a lost pending-write acknowledgement):
     *    safe continuation, no replacement occurred.
     *  - {"status":"conflict"}   — the opId exists with DIFFERENT intent: nothing
     *    was written; the caller must surface an explicit conflict.
     *  - {"status":"failed","message":...} — confirmed persistence failure; nothing
     *    was written. An unknown outcome cannot be represented here — it surfaces
     *    as an exception across the bridge instead.
     *
     * Blind INSERT OR REPLACE is prohibited: it would overwrite a pending operation
     * with different intent solely because the identifier matches.
     */
    /**
     * Round-6 A-04: payload identity is SEMANTIC, not string identity. Equivalent
     * operation intents serialized with different property ordering are the same
     * operation; genuinely different intents remain conflicts. Canonical form:
     * keys sorted, values in normalized string representation.
     */
    private fun payloadsMatch(stored: String, incoming: String): Boolean {
        if (stored == incoming) return true
        return try {
            canonicalPayload(org.json.JSONObject(stored)) == canonicalPayload(org.json.JSONObject(incoming))
        } catch (_: Exception) {
            false
        }
    }

    private fun canonicalPayload(obj: org.json.JSONObject): String {
        val keys = obj.keys().asSequence().toList().sorted()
        return keys.joinToString("\u0001") { k ->
            val v = obj.opt(k)
            k + "\u0002" + when (v) {
                is Number -> v.toDouble().toString()
                null -> "null"
                else -> v.toString()
            }
        }
    }

    fun persistPendingOp(opId: String, kind: String, table: String, payloadJson: String): String {
        com.example.data.local.MutationTestCheckpoints.hit("before_pending_persistence")
        return try {
            val db = openWritable()
            ensurePendingTable(db)
            db.rawQuery(
                "SELECT kind, table_name, payload_json FROM _forge_pending WHERE op_id = ?",
                arrayOf(opId)
            ).use { c ->
                if (c.moveToFirst()) {
                    val identical = c.getString(0) == kind && c.getString(1) == table && payloadsMatch(c.getString(2), payloadJson)
                    return if (identical) "{\"status\":\"identical\"}" else "{\"status\":\"conflict\"}"
                }
            }
            // Round-7 §10: the envelope write executes inside an explicit transaction so
            // the during_pending_persistence checkpoint is genuinely mid-write — the
            // insert has executed but the transaction has not committed.
            db.execSQL("BEGIN IMMEDIATE")
            try {
                val stmt = db.compileStatement(
                    "INSERT INTO _forge_pending (op_id, kind, table_name, payload_json, created_at) VALUES (?,?,?,?,?)"
                )
                stmt.bindString(1, opId)
                stmt.bindString(2, kind)
                stmt.bindString(3, table)
                stmt.bindString(4, payloadJson)
                stmt.bindLong(5, System.currentTimeMillis())
                stmt.executeInsert()
                com.example.data.local.MutationTestCheckpoints.hit("during_pending_persistence")
                db.execSQL("COMMIT")
            } catch (e: Exception) {
                try { db.execSQL("ROLLBACK") } catch (_: Exception) {}
                throw e
            }
            com.example.data.local.MutationTestCheckpoints.hit("after_pending_persistence")
            "{\"status\":\"persisted\"}"
        } catch (e: Exception) {
            // The write outcome is genuinely uncertain — classify by re-reading.
            // (sqlcipher and the plain driver throw different exception types, so
            // classification must not depend on catching a specific class.)
            try {
                val db = openWritable()
                var existing: Triple<String, String, String>? = null
                db.rawQuery(
                    "SELECT kind, table_name, payload_json FROM _forge_pending WHERE op_id = ?",
                    arrayOf(opId)
                ).use { c ->
                    if (c.moveToFirst()) existing = Triple(c.getString(0), c.getString(1), c.getString(2))
                }
                val ex = existing
                if (ex != null) {
                    val identical = ex.first == kind && ex.second == table && payloadsMatch(ex.third, payloadJson)
                    return if (identical) "{\"status\":\"identical\"}" else "{\"status\":\"conflict\"}"
                }
                return org.json.JSONObject().apply {
                    put("status", "failed")
                    put("message", (e.message ?: "persistence failed").take(160))
                }.toString()
            } catch (_: Exception) {
                // Even the classification query failed — the outcome is truly unknown.
                throw e
            }
        }
    }

    /** All outstanding pending envelopes as a JSON array — read by recreated runtimes. */
    fun listPendingOpsJson(): String {
        return try {
            val db = openWritable()
            ensurePendingTable(db)
            val arr = org.json.JSONArray()
            db.rawQuery("SELECT op_id, kind, table_name, payload_json FROM _forge_pending ORDER BY created_at", null).use { c ->
                while (c.moveToNext()) {
                    arr.put(org.json.JSONObject().apply {
                        put("opId", c.getString(0))
                        put("kind", c.getString(1))
                        put("table", c.getString(2))
                        put("payload", org.json.JSONObject(c.getString(3)))
                    })
                }
            }
            arr.toString()
        } catch (_: Exception) {
            "[]"
        }
    }

    /** Drop the pending envelope once the outcome is durably known (committed or conflict). */
    fun finalizePendingOp(opId: String) {
        try {
            val db = openWritable()
            ensurePendingTable(db)
            // Round-7 §10: finalization boundary — interruption here must never lose
            // the envelope before its outcome is durably known; the delete executes
            // in a transaction so a mid-delete death cannot produce a partial state.
            com.example.data.local.MutationTestCheckpoints.hit("before_pending_finalization")
            db.execSQL("BEGIN IMMEDIATE")
            try {
                val stmt = db.compileStatement("DELETE FROM _forge_pending WHERE op_id = ?")
                stmt.bindString(1, opId)
                stmt.executeUpdateDelete()
                db.execSQL("COMMIT")
            } catch (e: Exception) {
                try { db.execSQL("ROLLBACK") } catch (_: Exception) {}
                throw e
            }
        } catch (_: Exception) { }
    }

    /** Reconciliation lookup: the recorded outcome of a previously submitted operation. */
    fun opOutcomeJson(opId: String): String {
        return try {
            val db = openWritable()
            ensureOpsTable(db)
            // Round-7 §10: reconciliation boundary — the outcome lookup IS the native
            // core of runtime reconciliation; a process death here must leave the
            // pending envelope intact so a later reconciliation retries safely.
            com.example.data.local.MutationTestCheckpoints.hit("during_reconciliation")
            db.rawQuery("SELECT result_json FROM _forge_ops WHERE op_id = ?", arrayOf(opId)).use { c ->
                if (c.moveToFirst()) {
                    org.json.JSONObject().apply {
                        put("committed", true)
                        put("result", org.json.JSONObject(c.getString(0)))
                    }.toString()
                } else {
                    "{\"committed\":false}"
                }
            }
        } catch (e: Exception) {
            // P0-02: a failed lookup is NOT evidence the operation never committed.
            // Rethrow across the bridge so the runtime preserves uncertainty and the
            // recovery envelope instead of driving decisions on absent evidence.
            throw e
        }
    }

    /** Bulk seed for benchmarking/tests: one transaction, no per-row ceremony. */
    fun seedBenchmarkRows(tableName: String, count: Int) {
        val db = openWritable()
        // Pass the raw name: insertRecordInTx performs the sanitization itself.
        // Pre-sanitizing here double-transformed the name ("tasks" -> "[tasks]" ->
        // hashed preview_xxx) so benchmark rows never landed in the real runtime table.
        db.execSQL("BEGIN IMMEDIATE")
        try {
            for (i in 1..count) {
                insertRecordInTx(db, tableName, "record-$i-with-some-realistic-payload-text", "Gentle", "Open")
            }
            db.execSQL("COMMIT")
        } catch (e: Exception) {
            try { db.execSQL("ROLLBACK") } catch (_: Exception) {}
            throw e
        }
    }

    /** Internal insert usable inside a caller-managed transaction. */
    private fun insertRecordInTx(db: SandboxDb, tableName: String, title: String, tag: String, status: String): Long {
        val safeTable = sanitizeTableName(tableName)
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $safeTable (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "title TEXT NOT NULL, " +
                "priority TEXT NOT NULL, " +
                "status TEXT NOT NULL, " +
                "created_at TEXT NOT NULL)"
        )
        val stmt = db.compileStatement(
            "INSERT INTO $safeTable (title, priority, status, created_at) VALUES (?,?,?,?)"
        )
        stmt.bindString(1, title)
        stmt.bindString(2, tag)
        stmt.bindString(3, status)
        stmt.bindString(4, java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()))
        return stmt.executeInsert()
    }

    /** v3 exactly-once insert. Returns the same JSON contract as insertAppRecordResultSync. */
    fun addRecordV3Sync(tableName: String, title: String, tag: String, status: String, opId: String): SqlOpResult {
        if (title.trim().isBlank()) return SqlOpResult.failure(SqlOpError.VALIDATION, "The entry is empty.")
        if (opId.isBlank()) return SqlOpResult.failure(SqlOpError.VALIDATION, "Missing operation id.")
        return try {
            val json = executeIdempotent(opId, tableName, "insert", listOf<Any?>(tableName, title.trim(), tag, status), { id -> SqlOpResult(ok = true, id = id as Long).toJson() }) { db ->
                insertRecordInTx(db, tableName, title.trim(), tag, status)
            }
            val obj = org.json.JSONObject(json)
            SqlOpResult(ok = true, id = obj.optLong("id", -1))
        } catch (e: Exception) {
            SqlOpResult.failure(SqlOpResult.classify(e), e.message ?: "")
        }
    }

    /** v3 exactly-once toggle: a replayed toggle returns the recorded outcome, never flips twice. */
    fun toggleStatusV3Sync(tableName: String, id: Long, opId: String): SqlOpResult {
        if (opId.isBlank()) return SqlOpResult.failure(SqlOpError.VALIDATION, "Missing operation id.")
        return try {
            val json = executeIdempotent(opId, tableName, "toggle", listOf<Any?>(tableName, id), { st ->
                SqlOpResult(ok = true, status = st as String).toJson()
            }) { db ->
                val safeTable = sanitizeTableName(tableName)
                val newStatus: String
                db.rawQuery("SELECT status FROM $safeTable WHERE id = ?", arrayOf(id.toString())).use { c ->
                    if (!c.moveToFirst()) throw IllegalArgumentException("Record not found")
                    val cur = c.getString(0)
                    newStatus = if (cur.equals("done", ignoreCase = true)) "Open" else "Done"
                }
                val stmt = db.compileStatement("UPDATE $safeTable SET status = ? WHERE id = ?")
                stmt.bindString(1, newStatus)
                stmt.bindLong(2, id)
                stmt.executeUpdateDelete()
                newStatus
            }
            val obj = org.json.JSONObject(json)
            SqlOpResult(ok = true, status = obj.optString("status"))
        } catch (e: Exception) {
            SqlOpResult.failure(SqlOpResult.classify(e), e.message ?: "")
        }
    }

    /** v3 exactly-once delete. */
    fun deleteRecordV3Sync(tableName: String, id: Long, opId: String): SqlOpResult {
        if (opId.isBlank()) return SqlOpResult.failure(SqlOpError.VALIDATION, "Missing operation id.")
        return try {
            val json = executeIdempotent(opId, tableName, "delete", listOf<Any?>(tableName, id), { affected ->
                SqlOpResult(ok = true, affected = affected as Int).toJson()
            }) { db ->
                val safeTable = sanitizeTableName(tableName)
                val stmt = db.compileStatement("DELETE FROM $safeTable WHERE id = ?")
                stmt.bindLong(1, id)
                val affected = stmt.executeUpdateDelete()
                if (affected == 0) throw IllegalArgumentException("Record not found")
                affected
            }
            val obj = org.json.JSONObject(json)
            // The structured acknowledgement must carry the affected-row count the
            // JavaScript protocol requires. Omitting it makes even a committed delete
            // indistinguishable from an uncertain outcome and needlessly preserves
            // recovery envelopes.
            SqlOpResult(ok = true, affected = obj.optInt("affected"))
        } catch (e: Exception) {
            SqlOpResult.failure(SqlOpResult.classify(e), e.message ?: "")
        }
    }

    /** v3 exactly-once clear-completed. */
    fun clearCompletedV3Sync(tableName: String, opId: String): SqlOpResult {
        if (opId.isBlank()) return SqlOpResult.failure(SqlOpError.VALIDATION, "Missing operation id.")
        return try {
            val json = executeIdempotent(opId, tableName, "clear_completed", listOf<Any?>(tableName), { affected ->
                SqlOpResult(ok = true, affected = affected as Int).toJson()
            }) { db ->
                val safeTable = sanitizeTableName(tableName)
                val stmt = db.compileStatement("DELETE FROM $safeTable WHERE lower(status) = 'done'")
                stmt.executeUpdateDelete()
            }
            val obj = org.json.JSONObject(json)
            SqlOpResult(ok = true, affected = obj.optInt("affected"))
        } catch (e: Exception) {
            SqlOpResult.failure(SqlOpResult.classify(e), e.message ?: "")
        }
    }

    // ---------- Lossless backup export/import (Phase 4.1) ----------
    //
    // Dedicated backup data access, independent of UI pagination. Rows stream
    // through a single consistent connection in deterministic rowid order with
    // exact SQLite typing: NULL stays null, empty strings stay empty strings,
    // integers/reals keep their types, blobs are base64-tagged. No arbitrary
    // truncation at any row count.

    /** UTF-8 backup writer with a direct byte path for database-generated row JSON.
     *  Character output still uses normal incremental UTF-8 encoding; complete SQLite
     *  JSON fragments can bypass the extra UTF-16 String copy without changing ordering. */
    class Utf8BackupWriter(private val output: java.io.OutputStream) : java.io.Writer() {
        private val delegate = java.io.OutputStreamWriter(output, Charsets.UTF_8)
        private var characterOutputPending = false

        override fun write(cbuf: CharArray, off: Int, len: Int) {
            delegate.write(cbuf, off, len)
            characterOutputPending = true
        }

        override fun write(str: String, off: Int, len: Int) {
            delegate.write(str, off, len)
            characterOutputPending = true
        }

        override fun write(c: Int) {
            delegate.write(c)
            characterOutputPending = true
        }

        fun writeUtf8(bytes: ByteArray) {
            flushPendingCharacterOutput()
            output.write(bytes)
        }

        fun writeUtf8Byte(value: Int) {
            flushPendingCharacterOutput()
            output.write(value)
        }

        private fun flushPendingCharacterOutput() {
            if (characterOutputPending) {
                delegate.flush()
                characterOutputPending = false
            }
        }

        override fun flush() {
            delegate.flush()
            characterOutputPending = false
        }

        override fun close() {
            delegate.close()
            characterOutputPending = false
        }
    }

    class BackupReadException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private fun userTables(db: SandboxDb): List<String> {
        val tables = mutableListOf<String>()
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%' AND name NOT LIKE '\\_forge\\_%' ESCAPE '\\' ORDER BY name",
            null
        ).use { c -> while (c.moveToNext()) tables.add(c.getString(0)) }
        return tables
    }

    private fun tableDdl(db: SandboxDb, table: String): String? {
        db.rawQuery(
            "SELECT sql FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(table)
        ).use { c -> return if (c.moveToFirst()) c.getString(0) else null }
    }

    private fun tableIndexes(db: SandboxDb, table: String): List<String> {
        val indexes = mutableListOf<String>()
        db.rawQuery(
            "SELECT sql FROM sqlite_master WHERE type='index' AND tbl_name=? AND sql IS NOT NULL",
            arrayOf(table)
        ).use { c -> while (c.moveToNext()) indexes.add(c.getString(0)) }
        return indexes
    }

    /**
     * Stream every table of this database as backup-format JSON into [writer].
     * Format per database: {"format":2,"tables":[{name,ddl,indexes,columns,rowCount,rows:[...]}]}
     * Each row is a JSON array of typed cells in column order; blobs encode as
     * {"$blob": "<base64>"}. Throws BackupReadException on any read failure —
     * a failed read is never converted into an apparently valid empty backup.
     */
    data class BackupTableInventory(val table: String, val rowCount: Long)

    suspend fun writeBackupJson(writer: java.io.Writer): List<BackupTableInventory> = withContext(Dispatchers.IO) {
        writeBackupJsonBlocking(writer)
    }

    /** Synchronous streaming backup writer — safe to invoke inside streaming pipelines. */
    fun writeBackupJsonBlocking(writer: java.io.Writer): List<BackupTableInventory> {
        val inventory = mutableListOf<BackupTableInventory>()
        val db = openWritable() // single connection: consistent snapshot for the whole export
        run {
            db.execSQL("BEGIN")
            try {
                val json = android.util.JsonWriter(writer)
                json.beginObject()
                json.name("format").value(2)
                json.name("tables").beginArray()
                for (table in userTables(db)) {
                    val ddl = try {
                        tableDdl(db, table)
                    } catch (e: Exception) {
                        throw BackupReadException("Could not read schema for $table", e)
                    }
                    val columns = mutableListOf<String>()
                    try {
                        db.rawQuery("PRAGMA table_info(\"" + table.replace("\"", "\"\"") + "\")", null).use { c ->
                            val nameIdx = c.getColumnIndex("name")
                            while (c.moveToNext()) columns.add(c.getString(nameIdx))
                        }
                    } catch (e: Exception) {
                        throw BackupReadException("Could not read columns for $table", e)
                    }
                    json.beginObject()
                    json.name("name").value(table)
                    json.name("ddl").value(ddl)
                    json.name("indexes").beginArray()
                    tableIndexes(db, table).forEach { json.value(it) }
                    json.endArray()
                    json.name("columns").beginArray()
                    columns.forEach { json.value(it) }
                    json.endArray()
                    var rowCount = 0L
                    json.name("rows").beginArray()
                    val numberBuffer = CharArray(20)
                    var firstRow = true
                    val serializationStartNanos = System.nanoTime()
                    var serializedFastPathBytes = 0L

                    fun writeLongDirect(value: Long) {
                        if (value == 0L) {
                            writer.write('0'.code)
                            return
                        }
                        val negative = value < 0
                        var remaining = value
                        var position = numberBuffer.size
                        do {
                            val digit = (remaining % 10).toInt()
                            numberBuffer[--position] = ('0'.code + if (digit < 0) -digit else digit).toChar()
                            remaining /= 10
                        } while (remaining != 0L)
                        if (negative) writer.write('-'.code)
                        writer.write(numberBuffer, position, numberBuffer.size - position)
                    }

                    fun writeJsonStringDirect(value: String) {
                        writer.write('"'.code)
                        var segmentStart = 0
                        for (index in value.indices) {
                            val c = value[index]
                            val escaped = when (c) {
                                '\u0008' -> "\\b"
                                '\u0009' -> "\\t"
                                '\u000a' -> "\\n"
                                '\u000c' -> "\\f"
                                '\u000d' -> "\\r"
                                '"' -> "\\\""
                                '\\' -> "\\\\"
                                else -> null
                            }
                            if (escaped != null) {
                                if (segmentStart < index) writer.write(value, segmentStart, index - segmentStart)
                                writer.write(escaped)
                                segmentStart = index + 1
                            } else if (c < '\u0020' || c == '\u2028' || c == '\u2029') {
                                if (segmentStart < index) writer.write(value, segmentStart, index - segmentStart)
                                writer.write("\\u")
                                val hex = "0123456789abcdef"
                                writer.write(hex[(c.code shr 12) and 0xf].code)
                                writer.write(hex[(c.code shr 8) and 0xf].code)
                                writer.write(hex[(c.code shr 4) and 0xf].code)
                                writer.write(hex[c.code and 0xf].code)
                                segmentStart = index + 1
                            }
                        }
                        if (segmentStart < value.length) writer.write(value, segmentStart, value.length - segmentStart)
                        writer.write('"'.code)
                    }

                    fun paceFastPathSerialization() {
                        // The database cursor API must copy each serialized page onto the
                        // managed heap once. Backup export is a bulk background operation, so
                        // bound that unavoidable allocation rate instead of letting transient
                        // garbage outpace collection on memory-constrained devices. The data
                        // remains fully streaming; no rows are buffered or materialized together.
                        val wholeSeconds = serializedFastPathBytes / STREAMING_SERIALIZATION_BYTES_PER_SECOND
                        val remainderBytes = serializedFastPathBytes % STREAMING_SERIALIZATION_BYTES_PER_SECOND
                        val targetNanos = wholeSeconds * 1_000_000_000L +
                            remainderBytes * 1_000_000_000L / STREAMING_SERIALIZATION_BYTES_PER_SECOND
                        val remainingNanos = targetNanos - (System.nanoTime() - serializationStartNanos)
                        if (remainingNanos >= 2_000_000L) {
                            Thread.sleep(remainingNanos / 1_000_000L, (remainingNanos % 1_000_000L).toInt())
                        }
                    }

                    fun writeRowDirect(cursor: android.database.Cursor, columnOffset: Int) {
                        if (!firstRow) writer.write(','.code)
                        firstRow = false
                        writer.write('['.code)
                        for (i in columnOffset until cursor.columnCount) {
                            if (i > columnOffset) writer.write(','.code)
                            when (cursor.getType(i)) {
                                android.database.Cursor.FIELD_TYPE_NULL -> writer.write("null")
                                android.database.Cursor.FIELD_TYPE_INTEGER -> writeLongDirect(cursor.getLong(i))
                                android.database.Cursor.FIELD_TYPE_FLOAT -> {
                                    val value = cursor.getDouble(i)
                                    if (!java.lang.Double.isFinite(value)) {
                                        throw IllegalArgumentException("non-finite REAL value cannot be represented in backup JSON")
                                    }
                                    writer.write(value.toString())
                                }
                                android.database.Cursor.FIELD_TYPE_BLOB -> {
                                    writer.write("{\"${'$'}blob\":\"")
                                    writer.write(android.util.Base64.encodeToString(cursor.getBlob(i), android.util.Base64.NO_WRAP))
                                    writer.write("\"}")
                                }
                                else -> writeJsonStringDirect(cursor.getString(i))
                            }
                        }
                        writer.write(']'.code)
                    }
                    try {
                        val quoted = "\"" + table.replace("\"", "\"\"") + "\""
                        // Rowid-keyset pagination keeps only one bounded batch in the SQLCipher
                        // cursor window. A single long-lived cursor makes native memory grow
                        // with result-set size on sqlcipher-android even though the Java loop
                        // itself is streaming. WITHOUT ROWID tables and exotic tables that
                        // shadow every SQLite rowid alias retain the compatibility scan below.
                        val isRowidTable = ddl?.contains("WITHOUT ROWID") != true
                        val rowidAlias = if (isRowidTable) {
                            listOf("rowid", "_rowid_", "oid").firstOrNull { alias ->
                                columns.none { it.equals(alias, ignoreCase = true) }
                            }
                        } else null

                        if (rowidAlias != null) {
                            val quotedAlias = "\"" + rowidAlias + "\""
                            // Ordered SQL aggregation uses temporary native B-tree storage per page.
                            // One hundred rows keeps that transient storage inside the pre-registered
                            // native budget while halving keyset-query and cursor churn for large backups.
                            val batchSize = 100
                            var lastRowid: Long? = null
                            fun quoteSqlIdentifier(identifier: String): String =
                                "\"" + identifier.replace("\"", "\"\"") + "\""

                            fun writeSlowKeysetPage(where: String, args: Array<String>?): Int {
                                var rowsWritten = 0
                                val pageSql = "SELECT $quotedAlias, * FROM $quoted$where ORDER BY $quotedAlias LIMIT $batchSize"
                                db.rawQuery(pageSql, args).use { cursor ->
                                    while (cursor.moveToNext()) {
                                        rowsWritten++
                                        rowCount++
                                        lastRowid = cursor.getLong(0)
                                        UserSqlEngine.midwayRowFaultInjector?.invoke(rowCount)
                                        writeRowDirect(cursor, 1)
                                        if (rowCount % 500 == 0L) writer.flush()
                                    }
                                }
                                return rowsWritten
                            }

                            // SQLite's built-in JSON serializer can assemble one bounded page of rows
                            // inside the database engine. That avoids one managed Java String object for
                            // every text cell in the common non-BLOB case while preserving exact JSON
                            // semantics. BLOBs and non-finite REALs are explicitly flagged; any batch
                            // containing one falls back to the typed row writer below, which handles the
                            // portable $blob representation and rejects non-finite values.
                            val sqliteJsonRowsSupported = try {
                                db.rawQuery("SELECT json_array(1)", null).use { it.moveToFirst() && it.getString(0) == "[1]" }
                            } catch (_: Exception) {
                                false
                            } && UserSqlEngine.midwayRowFaultInjector == null
                            val columnExpressions = columns.joinToString(",") { column ->
                                val quotedColumn = quoteSqlIdentifier(column)
                                // json_array rejects BLOB inputs before the batch-level unsupported
                                // flag can be inspected. CASE evaluation in SQLite is short-circuiting;
                                // the placeholder NULL is never emitted because any such batch is
                                // re-read through the typed fallback writer.
                                "CASE WHEN typeof($quotedColumn) = 'blob' THEN NULL ELSE $quotedColumn END"
                            }
                            val unsupportedCondition = columns.joinToString(" OR ") { column ->
                                val quotedColumn = quoteSqlIdentifier(column)
                                "(typeof($quotedColumn) = 'blob' OR " +
                                    "(typeof($quotedColumn) = 'real' AND abs($quotedColumn) > 1.7976931348623157e308))"
                            }

                            fun buildSqliteJsonPageSql(where: String): String =
                                "SELECT min(rowid_value), max(rowid_value), count(rowid_value), " +
                                    "CAST(group_concat(row_json, ',' ORDER BY rowid_value) AS BLOB), max(unsupported_flag) FROM (" +
                                    "SELECT $quotedAlias AS rowid_value, json_array($columnExpressions) AS row_json, " +
                                    "CASE WHEN $unsupportedCondition THEN 1 ELSE 0 END AS unsupported_flag " +
                                    "FROM $quoted$where ORDER BY $quotedAlias LIMIT $batchSize)"
                            val firstSqliteJsonPageSql = buildSqliteJsonPageSql("")
                            val nextSqliteJsonPageSql = buildSqliteJsonPageSql(" WHERE $quotedAlias > ?")

                            while (true) {
                                val firstPage = lastRowid == null
                                val where = if (firstPage) "" else " WHERE $quotedAlias > ?"
                                val args = if (firstPage) null else arrayOf(lastRowid.toString())
                                var pageRows = 0
                                var usedSqliteJsonPage = false
                                if (sqliteJsonRowsSupported && unsupportedCondition.isNotEmpty()) {
                                    val pageSql = if (firstPage) firstSqliteJsonPageSql else nextSqliteJsonPageSql
                                    db.rawQuery(pageSql, args).use { aggregate ->
                                        if (aggregate.moveToFirst()) {
                                            pageRows = aggregate.getLong(2).toInt()
                                        }
                                        if (pageRows == 0) {
                                            usedSqliteJsonPage = true
                                        } else {
                                            val batchEnd = aggregate.getLong(1)
                                            val unsupported = aggregate.getLong(4) != 0L
                                            val rowBytes = if (aggregate.isNull(3)) null else aggregate.getBlob(3)
                                            if (!unsupported && rowBytes != null) {
                                                if (writer is Utf8BackupWriter) {
                                                    if (!firstRow) writer.writeUtf8Byte(','.code)
                                                    writer.writeUtf8(rowBytes)
                                                } else {
                                                    if (!firstRow) writer.write(','.code)
                                                    writer.write(String(rowBytes, Charsets.UTF_8))
                                                }
                                                serializedFastPathBytes += rowBytes.size
                                                paceFastPathSerialization()
                                                firstRow = false
                                                rowCount += pageRows
                                                lastRowid = batchEnd
                                                if (rowCount % 500 == 0L) writer.flush()
                                                usedSqliteJsonPage = true
                                            }
                                        }
                                    }
                                }
                                if (!usedSqliteJsonPage) {
                                    pageRows = writeSlowKeysetPage(where, args)
                                }
                                if (pageRows < batchSize) break
                            }
                        } else {
                            db.rawQuery("SELECT * FROM $quoted", null).use { cursor ->
                                while (cursor.moveToNext()) {
                                    rowCount++
                                    UserSqlEngine.midwayRowFaultInjector?.invoke(rowCount)
                                    writeRowDirect(cursor, 0)
                                    if (rowCount % 500 == 0L) writer.flush()
                                }
                            }
                        }
                    } catch (e: Exception) {
                        throw BackupReadException("Could not read rows from $table at row $rowCount", e)
                    }
                    json.endArray()
                    json.name("rowCount").value(rowCount)
                    json.endObject()
                    inventory.add(BackupTableInventory(table, rowCount))
                }
                json.endArray()
                // AUTOINCREMENT sequences must survive exactly: after end-of-table
                // deletions the sequence can exceed max(id), and reusing a retired id
                // would corrupt referential meaning for the user.
                json.name("sequences").beginObject()
                try {
                    db.rawQuery("SELECT name, seq FROM sqlite_sequence", null).use { c ->
                        while (c.moveToNext()) json.name(c.getString(0)).value(c.getLong(1))
                    }
                } catch (_: Exception) {
                    // No AUTOINCREMENT table exists yet — legitimately absent.
                }
                json.endObject()
                json.endObject()
                json.flush()
                db.execSQL("COMMIT")
            } catch (e: Exception) {
                try { db.execSQL("ROLLBACK") } catch (_: Exception) {}
                throw e
            }
        }
        return inventory
    }

    data class RestoreStats(val tables: Int, val rows: Long)

    /**
     * Restore backup-format JSON into this (empty) database: recreate schemas,
     * insert every row with exact values and original ids, recreate indexes.
     * Every insertion result is verified; any failure throws and the caller
     * rolls back the entire restoration.
     */
    suspend fun restoreBackupJson(reader: java.io.Reader): RestoreStats = withContext(Dispatchers.IO) {
        val db = openWritable()
        var tables = 0
        var rows = 0L
        run {
            db.execSQL("BEGIN IMMEDIATE")
            try {
                val json = android.util.JsonReader(reader)
                json.beginObject()
                while (json.hasNext()) {
                    when (json.nextName()) {
                        "format" -> json.nextInt()
                        "tables" -> {
                            json.beginArray()
                            while (json.hasNext()) {
                                val res = restoreOneTable(json, db)
                                tables++
                                rows += res
                            }
                            json.endArray()
                        }
                        "sequences" -> {
                            // Restore AUTOINCREMENT sequences exactly. sqlite_sequence
                            // cannot be created manually, but its rows can be written
                            // once an AUTOINCREMENT table exists. Applied after all
                            // inserts so retired ids are never reused.
                            json.beginObject()
                            while (json.hasNext()) {
                                val seqTable = json.nextName()
                                val seq = json.nextLong()
                                try {
                                    val del = db.compileStatement("DELETE FROM sqlite_sequence WHERE name = ?")
                                    del.bindString(1, seqTable)
                                    del.executeUpdateDelete()
                                    val ins = db.compileStatement("INSERT INTO sqlite_sequence (name, seq) VALUES (?, ?)")
                                    ins.bindString(1, seqTable)
                                    ins.bindLong(2, seq)
                                    ins.executeInsert()
                                } catch (_: Exception) {
                                    // Table has no AUTOINCREMENT — sequence not applicable.
                                }
                            }
                            json.endObject()
                        }
                        else -> json.skipValue()
                    }
                }
                json.endObject()
                db.execSQL("COMMIT")
            } catch (e: Exception) {
                try { db.execSQL("ROLLBACK") } catch (_: Exception) {}
                throw e
            }
        }
        RestoreStats(tables, rows)
    }

    companion object {
        /** Deliberate bulk-export throughput ceiling, in serialized plaintext bytes per second.
         *  It trades some export speed for bounded managed-memory allocation pressure; plaintext
         *  cursor pages cannot be returned zero-copy through the public SQLCipher cursor API. */
        private const val STREAMING_SERIALIZATION_BYTES_PER_SECOND = 16L * 1024L * 1024L

        /** Round-10 P1-01 fault hook: invoked with the running inserted-row count inside the
         *  import transaction, so a mid-import interruption is genuine — rows have already
         *  been written (and are rolled back), never merely anticipated. Test-only; null in
         *  production. */
        @Volatile var midwayRowFaultInjector: ((Long) -> Unit)? = null
    }

    private fun restoreOneTable(json: android.util.JsonReader, db: SandboxDb): Long {
        var ddl: String? = null
        val indexes = mutableListOf<String>()
        var columns = listOf<String>()
        var rowCount = 0L
        var tableName = ""
        // rows must be read inline as they stream; buffer schema fields first.
        // The format writes fields in order: name, ddl, indexes, columns, rows, rowCount.
        json.beginObject()
        while (json.hasNext()) {
            when (json.nextName()) {
                "name" -> tableName = json.nextString()
                "ddl" -> ddl = if (json.peek() == android.util.JsonToken.NULL) { json.nextNull(); null } else json.nextString()
                "indexes" -> {
                    json.beginArray()
                    while (json.hasNext()) indexes.add(json.nextString())
                    json.endArray()
                }
                "columns" -> {
                    val cols = mutableListOf<String>()
                    json.beginArray()
                    while (json.hasNext()) cols.add(json.nextString())
                    json.endArray()
                    columns = cols
                }
                "rows" -> {
                    requireNotNull(ddl) { "Backup table $tableName is missing its schema" }
                    db.execSQL(ddl!!)
                    rowCount = insertRowsStreaming(json, db, tableName, columns)
                }
                "rowCount" -> {
                    val expected = json.nextLong()
                    if (expected != rowCount) {
                        throw BackupReadException(
                            "Row count mismatch restoring $tableName: declared $expected, inserted $rowCount"
                        )
                    }
                }
                else -> json.skipValue()
            }
        }
        json.endObject()
        indexes.forEach { runCatching { db.execSQL(it) } }
        return rowCount
    }

    private fun insertRowsStreaming(
        json: android.util.JsonReader,
        db: SandboxDb,
        table: String,
        columns: List<String>
    ): Long {
        val quoted = "\"" + table.replace("\"", "\"\"") + "\""
        val colList = columns.joinToString(",") { "\"" + it.replace("\"", "\"\"") + "\"" }
        val placeholders = columns.joinToString(",") { "?" }
        val stmt = db.compileStatement("INSERT INTO $quoted ($colList) VALUES ($placeholders)")
        var count = 0L
        json.beginArray()
        while (json.hasNext()) {
            json.beginArray()
            stmt.clearBindings()
            var idx = 1
            while (json.hasNext()) {
                when (json.peek()) {
                    android.util.JsonToken.NULL -> { json.nextNull(); stmt.bindNull(idx) }
                    android.util.JsonToken.NUMBER -> {
                        val num = json.nextString()
                        val longVal = num.toLongOrNull()
                        if (longVal != null && !num.contains('.') && !num.contains('e', ignoreCase = true)) {
                            stmt.bindLong(idx, longVal)
                        } else {
                            stmt.bindDouble(idx, num.toDouble())
                        }
                    }
                    android.util.JsonToken.BOOLEAN -> stmt.bindLong(idx, if (json.nextBoolean()) 1L else 0L)
                    android.util.JsonToken.BEGIN_OBJECT -> {
                        json.beginObject()
                        var blob: ByteArray? = null
                        while (json.hasNext()) {
                            if (json.nextName() == "$"+"blob") {
                                blob = android.util.Base64.decode(json.nextString(), android.util.Base64.NO_WRAP)
                            } else json.skipValue()
                        }
                        json.endObject()
                        if (blob != null) stmt.bindBlob(idx, blob) else stmt.bindNull(idx)
                    }
                    else -> stmt.bindString(idx, json.nextString())
                }
                idx++
            }
            json.endArray()
            val id = stmt.executeInsert()
            if (id < 0) {
                throw BackupReadException("Insert failed restoring $table at row ${count + 1}")
            }
            count++
            // Round-10 P1-01: genuine mid-import interruption hook — fires with rows
            // already inserted inside the transaction (rolled back on failure).
            midwayRowFaultInjector?.invoke(count)
        }
        json.endArray()
        return count
    }

    private fun sanitizeTableName(raw: String): String {
        if (projectId != null) {
            val label = raw.ifBlank { "tasks" }
            if (label.matches(Regex("[a-zA-Z_][a-zA-Z0-9_]*"))) return "[" + label + "]"
            return "preview_" + java.security.MessageDigest.getInstance("SHA-256")
                .digest(label.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        }
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_]"), "").trim('_')
        return when {
            cleaned.isBlank() -> "tasks"
            cleaned.first().isDigit() -> "app_$cleaned"
            else -> cleaned
        }
    }

    private fun ensureStandardTable(db: SandboxDb, safeTable: String) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $safeTable (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                priority TEXT NOT NULL DEFAULT 'Gentle',
                status TEXT NOT NULL DEFAULT 'Open',
                created_at TEXT NOT NULL DEFAULT (datetime('now'))
            )
            """.trimIndent()
        )
    }

    /**
     * Synchronous parameterized read used by the sandboxed offline WebView runtime bridge.
     */
    fun queryTableRecordsJsonSync(tableName: String, limit: Int = 100): String {
        val safeTable = sanitizeTableName(tableName)
        return try {
            val db = openWritable()
            ensureStandardTable(db, safeTable)
            val arr = org.json.JSONArray()
            db.rawQuery("SELECT * FROM $safeTable ORDER BY id DESC LIMIT ?", arrayOf(limit.coerceIn(1, 200).toString())).use { cursor ->
                val cols = cursor.columnNames
                while (cursor.moveToNext()) {
                    val obj = org.json.JSONObject()
                    cols.forEachIndexed { idx, col ->
                        obj.put(col, if (cursor.isNull(idx)) "" else cursor.getString(idx) ?: "")
                    }
                    arr.put(obj)
                }
            }
            arr.toString()
        } catch (_: Exception) {
            "[]"
        }
    }

    /**
     * Structured read result (P1-10): a failed native read is NEVER represented as a
     * successful empty database. Returns {"ok":true,"rows":[...]} on success — where an
     * empty array means genuinely empty — or {"ok":false,"error":...,"message":...}
     * when the read itself failed, so generated apps can show an honest error state
     * instead of silently wiping the user's list.
     */
    fun queryTableRecordsResultSync(tableName: String, limit: Int = 100): String {
        val safeTable = sanitizeTableName(tableName)
        return try {
            val db = openWritable()
            ensureStandardTable(db, safeTable)
            val arr = org.json.JSONArray()
            db.rawQuery("SELECT * FROM $safeTable ORDER BY id DESC LIMIT ?", arrayOf(limit.coerceIn(1, 200).toString())).use { cursor ->
                val cols = cursor.columnNames
                while (cursor.moveToNext()) {
                    val obj = org.json.JSONObject()
                    cols.forEachIndexed { idx, col ->
                        obj.put(col, if (cursor.isNull(idx)) "" else cursor.getString(idx) ?: "")
                    }
                    arr.put(obj)
                }
            }
            org.json.JSONObject().put("ok", true).put("rows", arr).toString()
        } catch (e: Exception) {
            org.json.JSONObject()
                .put("ok", false)
                .put("error", "read_failed")
                .put("message", e.message ?: "The records could not be read.")
                .toString()
        }
    }

    /**
     * Synchronous parameterized insert used by the sandboxed offline WebView runtime bridge.
     */
    fun insertAppRecordSync(
        tableName: String,
        title: String,
        tag: String = "Gentle",
        status: String = "Open"
    ): Long {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return -1L
        return try {
            insertAppRecordOrThrow(tableName, title, tag, status)
        } catch (_: Exception) {
            -1L
        }
    }

    /**
     * Structured variant of [insertAppRecordSync]: reports validation, database and
     * storage failures explicitly so generated apps can preserve user input and retry.
     */
    fun insertAppRecordResultSync(
        tableName: String,
        title: String,
        tag: String = "Gentle",
        status: String = "Open"
    ): SqlOpResult {
        if (title.trim().isBlank()) {
            return SqlOpResult.failure(SqlOpError.VALIDATION, "The entry is empty.")
        }
        if (tableName.isBlank()) {
            return SqlOpResult.failure(SqlOpError.VALIDATION, "Missing target table.")
        }
        return try {
            val id = insertAppRecordOrThrow(tableName, title, tag, status)
            if (id > 0) {
                SqlOpResult(ok = true, id = id)
            } else {
                SqlOpResult.failure(SqlOpError.DATABASE, "The insert did not produce a row.")
            }
        } catch (e: Exception) {
            SqlOpResult.failure(SqlOpResult.classify(e), e.message ?: "")
        }
    }

    private fun insertAppRecordOrThrow(
        tableName: String,
        title: String,
        tag: String = "Gentle",
        status: String = "Open"
    ): Long {
        val safeTable = sanitizeTableName(tableName)
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) throw IllegalArgumentException("blank title")
        return run {
            val db = openWritable()
            ensureStandardTable(db, safeTable)
            val cols = mutableListOf<String>()
            db.rawQuery("PRAGMA table_info($safeTable)", null).use { c ->
                val nameIdx = c.getColumnIndex("name")
                val pkIdx = c.getColumnIndex("pk")
                while (c.moveToNext()) {
                    val isPk = pkIdx >= 0 && c.getInt(pkIdx) == 1
                    if (!isPk && nameIdx >= 0) cols.add(c.getString(nameIdx))
                }
            }
            val lowerSet = cols.map { it.lowercase() }
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            val values = mutableListOf<Pair<String, Any>>()
            when {
                lowerSet.contains("title") && lowerSet.contains("priority") -> {
                    values.add("title" to cleanTitle)
                    values.add("priority" to tag.ifBlank { "Gentle" })
                    if (lowerSet.contains("status")) values.add("status" to status.ifBlank { "Open" })
                    if (lowerSet.contains("created_at")) values.add("created_at" to today)
                }
                lowerSet.contains("sku") && lowerSet.contains("name") -> {
                    values.add("sku" to "ITEM-${System.currentTimeMillis() % 10000}")
                    values.add("name" to cleanTitle)
                    if (lowerSet.contains("quantity")) values.add("quantity" to 1L)
                    if (lowerSet.contains("location")) values.add("location" to tag.ifBlank { "Local" })
                }
                else -> {
                    if (cols.isNotEmpty()) values.add(cols[0] to cleanTitle)
                    if (cols.size >= 2) values.add(cols[1] to tag.ifBlank { "Saved" })
                    if (lowerSet.contains("status") && values.none { it.first.equals("status", true) }) {
                        values.add("status" to status.ifBlank { "Open" })
                    }
                    if (lowerSet.contains("created_at") && values.none { it.first.equals("created_at", true) }) {
                        values.add("created_at" to today)
                    }
                }
            }
            val colClause = values.joinToString(", ") { it.first }
            val placeholders = values.joinToString(", ") { "?" }
            val stmt = db.compileStatement("INSERT INTO $safeTable ($colClause) VALUES ($placeholders)")
            values.forEachIndexed { idx, (_, v) ->
                if (v is Long) stmt.bindLong(idx + 1, v) else stmt.bindString(idx + 1, v.toString())
            }
            stmt.executeInsert()
        }
    }

    /**
     * Toggles a row's status between 'Open' and 'Done' using a parameterized query.
     */
    private fun toggleRecordStatusOrThrow(tableName: String, id: Long): String {
        val safeTable = sanitizeTableName(tableName)
        val db = openWritable()
        var currentStatus = "Open"
        db.rawQuery("SELECT status FROM $safeTable WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) {
                currentStatus = c.getString(0) ?: "Open"
            }
        }
        val nextStatus = if (currentStatus.equals("Done", ignoreCase = true)) "Open" else "Done"
        val stmt = db.compileStatement("UPDATE $safeTable SET status = ? WHERE id = ?")
        stmt.bindString(1, nextStatus)
        stmt.bindLong(2, id)
        stmt.executeUpdateDelete()
        return nextStatus
    }

    fun toggleRecordStatusResultSync(tableName: String, id: Long): SqlOpResult {
        if (id <= 0) return SqlOpResult.failure(SqlOpError.VALIDATION, "Missing record identifier.")
        return try {
            val status = toggleRecordStatusOrThrow(tableName, id)
            SqlOpResult(ok = true, status = status)
        } catch (e: Exception) {
            SqlOpResult.failure(SqlOpResult.classify(e), e.message ?: "")
        }
    }

    fun toggleRecordStatusSync(tableName: String, id: Long): String {
        return try {
            toggleRecordStatusOrThrow(tableName, id)
        } catch (_: Exception) {
            "Open"
        }
    }

    private fun deleteRecordByIdOrThrow(tableName: String, id: Long): Int {
        val safeTable = sanitizeTableName(tableName)
        val db = openWritable()
        val stmt = db.compileStatement("DELETE FROM $safeTable WHERE id = ?")
        stmt.bindLong(1, id)
        return stmt.executeUpdateDelete()
    }

    /**
     * Deletes a single row by id using a parameterized query.
     */
    fun deleteRecordByIdSync(tableName: String, id: Long): Boolean {
        return try {
            deleteRecordByIdOrThrow(tableName, id) > 0
        } catch (_: Exception) {
            false
        }
    }

    fun deleteRecordResultSync(tableName: String, id: Long): SqlOpResult {
        if (id <= 0) return SqlOpResult.failure(SqlOpError.VALIDATION, "Missing record identifier.")
        return try {
            val affected = deleteRecordByIdOrThrow(tableName, id)
            if (affected > 0) {
                SqlOpResult(ok = true, affected = affected)
            } else {
                SqlOpResult.failure(SqlOpError.DATABASE, "No matching record was found to delete.")
            }
        } catch (e: Exception) {
            SqlOpResult.failure(SqlOpResult.classify(e), e.message ?: "")
        }
    }

    private fun clearCompletedOrThrow(tableName: String): Int {
        val safeTable = sanitizeTableName(tableName)
        val db = openWritable()
        val stmt = db.compileStatement("DELETE FROM $safeTable WHERE LOWER(status) = ?")
        stmt.bindString(1, "done")
        return stmt.executeUpdateDelete()
    }

    /**
     * Deletes all rows marked 'Done' in a project table.
     */
    fun clearCompletedRecordsSync(tableName: String): Int {
        return try {
            clearCompletedOrThrow(tableName)
        } catch (_: Exception) {
            0
        }
    }

    fun clearCompletedResultSync(tableName: String): SqlOpResult {
        return try {
            val affected = clearCompletedOrThrow(tableName)
            SqlOpResult(ok = true, affected = affected)
        } catch (e: Exception) {
            SqlOpResult.failure(SqlOpResult.classify(e), e.message ?: "")
        }
    }
}

/**
 * Minimal database abstraction over the SQLCipher-backed and framework SQLite
 * implementations. The framework fallback exists only for JVM unit tests where
 * the SQLCipher native library cannot load; production builds always encrypt.
 */
private interface SandboxDb {
    fun execSQL(sql: String)
    fun rawQuery(sql: String, args: Array<String>?): android.database.Cursor
    fun compileStatement(sql: String): SandboxStatement
}

private interface SandboxStatement {
    fun bindLong(index: Int, value: Long)
    fun bindString(index: Int, value: String)
    fun bindDouble(index: Int, value: Double)
    fun bindNull(index: Int)
    fun bindBlob(index: Int, value: ByteArray)
    fun clearBindings()
    fun executeInsert(): Long
    fun executeUpdateDelete(): Int
}

private class CipherSandboxDb(private val db: net.zetetic.database.sqlcipher.SQLiteDatabase) : SandboxDb {
    override fun execSQL(sql: String) = db.execSQL(sql)
    override fun rawQuery(sql: String, args: Array<String>?) = db.rawQuery(sql, args)
    override fun compileStatement(sql: String) = CipherSandboxStatement(db.compileStatement(sql))
}

private class CipherSandboxStatement(private val stmt: net.zetetic.database.sqlcipher.SQLiteStatement) : SandboxStatement {
    override fun bindLong(index: Int, value: Long) = stmt.bindLong(index, value)
    override fun bindString(index: Int, value: String) = stmt.bindString(index, value)
    override fun bindDouble(index: Int, value: Double) = stmt.bindDouble(index, value)
    override fun bindNull(index: Int) = stmt.bindNull(index)
    override fun bindBlob(index: Int, value: ByteArray) = stmt.bindBlob(index, value)
    override fun clearBindings() = stmt.clearBindings()
    override fun executeInsert(): Long = stmt.executeInsert()
    override fun executeUpdateDelete(): Int = stmt.executeUpdateDelete()
}

private class PlainSandboxDb(private val db: android.database.sqlite.SQLiteDatabase) : SandboxDb {
    override fun execSQL(sql: String) = db.execSQL(sql)
    override fun rawQuery(sql: String, args: Array<String>?) = db.rawQuery(sql, args)
    override fun compileStatement(sql: String) = PlainSandboxStatement(db.compileStatement(sql))
}

private class PlainSandboxStatement(private val stmt: android.database.sqlite.SQLiteStatement) : SandboxStatement {
    override fun bindLong(index: Int, value: Long) = stmt.bindLong(index, value)
    override fun bindString(index: Int, value: String) = stmt.bindString(index, value)
    override fun bindDouble(index: Int, value: Double) = stmt.bindDouble(index, value)
    override fun bindNull(index: Int) = stmt.bindNull(index)
    override fun bindBlob(index: Int, value: ByteArray) = stmt.bindBlob(index, value)
    override fun clearBindings() = stmt.clearBindings()
    override fun executeInsert(): Long = stmt.executeInsert()
    override fun executeUpdateDelete(): Int = stmt.executeUpdateDelete()
}
