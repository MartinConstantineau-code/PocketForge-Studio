# Changelog

## Phase 4 — data integrity, recovery and production hardening (2026-12-30)

### Release blockers fixed

- **Editor project isolation**: editor state is bound to project+path with session
  invalidation; stale async operations can no longer show or overwrite another
  project's content; drafts flush synchronously before any navigation.
- **Backup restoration**: restores now reproduce the original blueprint and files
  exactly (validated, verified, rollback on failure) instead of generating a fresh
  scaffold; optional complete mode includes application records; restore preview in UI.

### High priority

- **Persistence failure states** in generated apps: malformed/failed reads never
  treated as an empty database; mutations blocked until storage state is known-good;
  corruption reset requires explicit confirmation.
- **AI editing integrity**: one validation pipeline for patches and full rewrites —
  structural completeness, truncation detection, persistence-contract and
  storage-identifier pinning, duplicate section rejection; manual edits made during
  generation are never overwritten.
- **Draft durability**: collision-resistant draft identifiers, ownership verification,
  legacy draft migration, atomic writes, honest save-failure messages.
- **Legacy file preservation**: no filename-based exclusions anywhere; internal temp
  files live outside the workspace; unknown-provenance files archived never deleted;
  proposals included in backup/export.

### Medium priority

- **Deletion verification**: writes blocked for pending-deletion projects; interrupted
  deletions resume at startup; idempotent retries.
- **Retry dedupe**: stable operation ids prevent duplicate inserts, double toggles and
  re-submission after successful retry; newer input always preserved.

### Platform

- **Database migration safety**: recoverable plaintext→SQLCipher migration for the
  studio database, sandbox and per-project preview databases, with validation,
  backups and interruption recovery.
- **Flutter export parity**: generated sqflite layer now supports update/delete/clear
  and is verified executable against real SQLite in CI.
