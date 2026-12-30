# PostgreSQL-Inspired Compatibility & Local SQL Engine

ForgeLocal lets you write **PostgreSQL-flavored SQL and native SQLite** offline on your Android device. The `PostgresCompatEngine` is a compatibility layer that translates PostgreSQL syntax onto local SQLite — it is not a real PostgreSQL server and does not implement the full PostgreSQL feature set.

---

## Why a Built-In PostgreSQL Compatibility Engine?

The studio runs SQLite locally. PostgreSQL syntax translation covers a documented subset. The Data tab is a separate workbench. Each preview uses a dedicated database, accessible through the project console.

### Supported Built-In PostgreSQL Features (Offline On-Device)

| PostgreSQL Feature | Built-In Behavior in ForgeLocal |
|---|---|
| `SERIAL` / `BIGSERIAL PRIMARY KEY` | Automatically transpiled to `INTEGER PRIMARY KEY AUTOINCREMENT` |
| `JSONB` / `JSON` / `UUID` / `TIMESTAMPTZ` / `VARCHAR(n)` | Mapped cleanly to persistent local storage types with full query support |
| `BOOLEAN` / `TRUE` / `FALSE` | Supported seamlessly in `CREATE TABLE`, `INSERT`, and `WHERE` |
| `NOW()` / `CURRENT_TIMESTAMP` | Evaluated to ISO-8601 UTC timestamp (`datetime('now')`) |
| `ILIKE` | Transpiled to SQLite `LIKE` with SQLite case rules |
| Type casts (`::text`, `::int`, `::jsonb`, `::uuid`) | Safely normalized for local execution |
| `CREATE EXTENSION IF NOT EXISTS vector;` | Recognized as a compatibility statement. It does not install a PostgreSQL extension |
| `psql` Meta-Commands (`\dt`, `\d <table>`, `\l`) | Executed natively to inspect local schemas, tables, and database info |
| `RETURNING *` | Supported on `INSERT` statements by returning the newly committed row |

---

## Cross-Platform Flutter Export

When you export a project from ForgeLocal, the generator automatically emits:
- `db/schema_postgres.sql` — PostgreSQL-oriented DDL for review and adaptation.
- `db/schema.sql` — Native SQLite DDL for offline mobile execution via `sqflite`.
- `lib/data/local_sqlite_store.dart` — Offline Flutter persistence layer.
- `lib/data/postgres_dialect_adapter.dart` — Example query builder for the first bound table. It does not connect to a server.
