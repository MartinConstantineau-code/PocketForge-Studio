# PostgreSQL-Inspired Compatibility & Local SQL Engine

ForgeLocal lets you write **PostgreSQL-flavored SQL and native SQLite** offline on your Android device. The `PostgresCompatEngine` is a compatibility layer that translates PostgreSQL syntax onto local SQLite — it is not a real PostgreSQL server and does not implement the full PostgreSQL feature set.

---

## Why a Built-In PostgreSQL Compatibility Engine?

Android's sandboxed application model does not permit spawning a full standalone PostgreSQL server daemon (`postgres` background C process) inside a Google Play-compliant APK. To give developers genuine PostgreSQL ergonomics entirely offline on their smartphone—with zero cloud servers and zero setup—ForgeLocal implements **`PostgresCompatEngine`** directly on top of the local persistent SQLite storage engine.

### Supported Built-In PostgreSQL Features (Offline On-Device)

| PostgreSQL Feature | Built-In Behavior in ForgeLocal |
|---|---|
| `SERIAL` / `BIGSERIAL PRIMARY KEY` | Automatically transpiled to `INTEGER PRIMARY KEY AUTOINCREMENT` |
| `JSONB` / `JSON` / `UUID` / `TIMESTAMPTZ` / `VARCHAR(n)` | Mapped cleanly to persistent local storage types with full query support |
| `BOOLEAN` / `TRUE` / `FALSE` | Supported seamlessly in `CREATE TABLE`, `INSERT`, and `WHERE` |
| `NOW()` / `CURRENT_TIMESTAMP` | Evaluated to ISO-8601 UTC timestamp (`datetime('now')`) |
| `ILIKE` | Transpiled to case-insensitive `LOWER(col) LIKE LOWER(pattern)` |
| Type casts (`::text`, `::int`, `::jsonb`, `::uuid`) | Safely normalized for local execution |
| `CREATE EXTENSION IF NOT EXISTS vector;` | Recognized and routed to ForgeLocal's built-in 128-dim Vector RAG index |
| `psql` Meta-Commands (`\dt`, `\d <table>`, `\l`) | Executed natively to inspect local schemas, tables, and database info |
| `RETURNING *` | Supported on `INSERT` statements by returning the newly committed row |

---

## Cross-Platform Flutter Export

When you export a project from ForgeLocal, the generator automatically emits:
- `db/schema_postgres.sql` — Idiomatic PostgreSQL + `pgvector` DDL ready for production or local PostgreSQL instances.
- `db/schema.sql` — Native SQLite DDL for offline mobile execution via `sqflite`.
- `lib/data/local_sqlite_store.dart` — Offline Flutter persistence layer.
- `lib/data/postgres_dialect_adapter.dart` — Cross-platform Dart adapter supporting both embedded offline SQL and PostgreSQL-compatible query syntax.
