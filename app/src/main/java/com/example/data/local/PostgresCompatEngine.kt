package com.example.data.local

/**
 * Supported offline SQL database engines/dialects in ForgeLocal.
 */
enum class SqlDialect(val displayName: String, val badge: String) {
    POSTGRESQL("PostgreSQL-inspired (runs on SQLite)", "PGSQL"),
    SQLITE("SQLite 3 (Native)", "SQLITE"),
    PGVECTOR("PostgreSQL-inspired + vector column syntax", "PGVEC")
}

/**
 * Result of translating a PostgreSQL / psql command for on-device execution.
 */
sealed class PostgresTranspileOutcome {
    /** Meta-command like \dt, \d table, \l, \dx handled directly. */
    data class MetaCommand(val command: String, val argument: String = "") : PostgresTranspileOutcome()

    /** Extension activation like CREATE EXTENSION IF NOT EXISTS vector; */
    data class ExtensionStatement(val extensionName: String) : PostgresTranspileOutcome()

    /** Standard SQL translated to local executable form, with optional RETURNING support. */
    data class ExecutableSql(
        val originalSql: String,
        val executableSql: String,
        val returningTable: String? = null,
        val appliedRules: List<String> = emptyList()
    ) : PostgresTranspileOutcome()
}

/**
 * Built-in offline PostgreSQL compatibility engine.
 *
 * Translates common PostgreSQL DDL, DML, type casts, functions, and `psql` meta-commands
 * into local persistent SQLite-executable queries so users can author and test PostgreSQL
 * schemas and queries 100% offline directly on their smartphone.
 */
class PostgresCompatEngine {

    fun transpile(rawSql: String): PostgresTranspileOutcome {
        val trimmed = rawSql.trim().trimEnd(';').trim()

        // 1. Support psql meta-commands (\dt, \d <table>, \l, \dx)
        if (trimmed.startsWith("\\")) {
            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            return PostgresTranspileOutcome.MetaCommand(
                command = parts[0].lowercase(),
                argument = parts.getOrNull(1)?.trim().orEmpty()
            )
        }

        // 2. Support PostgreSQL CREATE EXTENSION statements (e.g., vector, pgcrypto, uuid-ossp)
        val extRegex = Regex(
            pattern = "^CREATE\\s+EXTENSION\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?\"?([a-zA-Z0-9_-]+)\"?$",
            option = RegexOption.IGNORE_CASE
        )
        extRegex.matchEntire(trimmed)?.let { match ->
            return PostgresTranspileOutcome.ExtensionStatement(match.groupValues[1].lowercase())
        }

        val rules = mutableListOf<String>()
        // Hide quoted data and comments before translating syntax. Restore in one pass.
        var prefix = "__forge_literal_"
        while (trimmed.contains(prefix)) prefix += "_"
        val saved = mutableListOf<String>()
        val quoted = Regex("""'(?:''|[^'])*'|"(?:""|[^"])*"|--[^\r\n]*|/\*[\s\S]*?\*/""")
        var sql = quoted.replace(trimmed) {
            saved.add(it.value)
            "${prefix}${saved.lastIndex}__"
        }
        fun restore(value: String) = Regex("${prefix}([0-9]+)__").replace(value) {
            saved[it.groupValues[1].toInt()]
        }

        // 3. Detect INSERT ... RETURNING * (or RETURNING cols)
        var returningTable: String? = null
        val returningRegex = Regex("\\s+RETURNING\\s+.+$", RegexOption.IGNORE_CASE)
        if (returningRegex.containsMatchIn(sql)) {
            val insertMatch = Regex(
                "INSERT\\s+INTO\\s+\"?([a-zA-Z0-9_]+)\"?",
                RegexOption.IGNORE_CASE
            ).find(sql)
            returningTable = insertMatch?.groupValues?.getOrNull(1)
            sql = sql.replace(returningRegex, "")
            rules.add("RETURNING -> last_insert_rowid()")
        }

        // 4. SERIAL / BIGSERIAL / SMALLSERIAL PRIMARY KEY -> INTEGER PRIMARY KEY AUTOINCREMENT
        val serialPkRegex = Regex(
            "\\b(BIGSERIAL|SMALLSERIAL|SERIAL)\\s+PRIMARY\\s+KEY\\b",
            RegexOption.IGNORE_CASE
        )
        if (serialPkRegex.containsMatchIn(sql)) {
            sql = sql.replace(serialPkRegex, "INTEGER PRIMARY KEY AUTOINCREMENT")
            rules.add("SERIAL PK -> AUTOINCREMENT")
        }
        val bareSerialRegex = Regex("\\b(BIGSERIAL|SMALLSERIAL|SERIAL)\\b", RegexOption.IGNORE_CASE)
        if (bareSerialRegex.containsMatchIn(sql)) {
            sql = sql.replace(bareSerialRegex, "INTEGER")
            rules.add("SERIAL -> INTEGER")
        }

        // 5. PostgreSQL rich data types -> SQLite storage affinities
        val typeMappings = listOf(
            Regex("\\bTIMESTAMP\\s+WITH\\s+TIME\\s+ZONE\\b", RegexOption.IGNORE_CASE) to ("TEXT" to "TIMESTAMPTZ -> TEXT"),
            Regex("\\bTIMESTAMPTZ\\b", RegexOption.IGNORE_CASE) to ("TEXT" to "TIMESTAMPTZ -> TEXT"),
            Regex("\\bJSONB\\b", RegexOption.IGNORE_CASE) to ("TEXT" to "JSONB -> TEXT"),
            Regex("\\bUUID\\b", RegexOption.IGNORE_CASE) to ("TEXT" to "UUID -> TEXT"),
            Regex("\\bBOOLEAN\\b", RegexOption.IGNORE_CASE) to ("INTEGER" to "BOOLEAN -> INTEGER"),
            Regex("\\bVECTOR\\s*\\(\\s*\\d+\\s*\\)", RegexOption.IGNORE_CASE) to ("TEXT" to "VECTOR(n) -> TEXT"),
            Regex("\\bBYTEA\\b", RegexOption.IGNORE_CASE) to ("BLOB" to "BYTEA -> BLOB"),
            Regex("\\bDOUBLE\\s+PRECISION\\b", RegexOption.IGNORE_CASE) to ("REAL" to "DOUBLE PRECISION -> REAL")
        )
        typeMappings.forEach { (regex, replacement) ->
            if (regex.containsMatchIn(sql)) {
                sql = sql.replace(regex, replacement.first)
                rules.add(replacement.second)
            }
        }

        // 6. DEFAULT NOW() -> DEFAULT (datetime('now')) and general NOW() -> datetime('now')
        val defaultNowRegex = Regex("\\bDEFAULT\\s+NOW\\s*\\(\\s*\\)", RegexOption.IGNORE_CASE)
        if (defaultNowRegex.containsMatchIn(sql)) {
            sql = sql.replace(defaultNowRegex, "DEFAULT (datetime('now'))")
            rules.add("DEFAULT NOW() -> DEFAULT (datetime('now'))")
        }
        val nowRegex = Regex("\\bNOW\\s*\\(\\s*\\)", RegexOption.IGNORE_CASE)
        if (nowRegex.containsMatchIn(sql)) {
            sql = sql.replace(nowRegex, "datetime('now')")
            rules.add("NOW() -> datetime('now')")
        }

        // 7. ILIKE -> LIKE ... COLLATE NOCASE
        val ilikeRegex = Regex("\\bILIKE\\b", RegexOption.IGNORE_CASE)
        if (ilikeRegex.containsMatchIn(sql)) {
            sql = sql.replace(ilikeRegex, "LIKE")
            rules.add("ILIKE -> case-insensitive LIKE")
        }

        // 8. PostgreSQL ::type casts (e.g., '42'::int, metadata::jsonb, col::text)
        val castRegex = Regex("::[a-zA-Z0-9_]+(?:\\(\\d+\\))?")
        if (castRegex.containsMatchIn(sql)) {
            sql = sql.replace(castRegex, "")
            rules.add("::cast normalized")
        }

        return PostgresTranspileOutcome.ExecutableSql(
            originalSql = trimmed,
            executableSql = restore(sql),
            returningTable = returningTable?.let { restore(it).trim('"') },
            appliedRules = rules.distinct()
        )
    }
}
