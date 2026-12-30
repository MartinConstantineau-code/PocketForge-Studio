# Phase 4 implementation notes

## Editor isolation (release blocker 1)

- The editor is bound to `(projectId, canonical relative path)` through
  `editorOwnerProjectId` in the workspace runtime state; saves are disabled until the
  binding is established (`editorLoading`), and `onEditorTextChange` ignores input for
  any other owner.
- A monotonic session counter invalidates stale async completions: any load that
  finishes after a newer navigation is dropped.
- Switching files flushes the outgoing draft synchronously *before* replacing state,
  so the ~800 ms debounce can no longer lose the latest edits.
- Draft filenames are `sha256(relativePath)`-derived — collisions between distinct
  paths are impossible; legacy sanitized-name drafts are migrated and ownership is
  verified (project id + stored path) before a draft is loaded.
- A manual save that fails now verifies the fallback draft write before claiming
  anything, and says so plainly when even the draft could not be written.

## Backup restoration (release blocker 2)

- Restoration inserts the backed-up `blueprintJson` directly into the project row —
  no scaffold generation, no `createProject` detour. The restored visual editor
  reproduces the backed-up blocks, bindings and settings.
- A validation gate refuses the whole import if any checksum fails or any
  manifest-declared file is missing. No silent omissions.
- Every restored file is verified by re-reading after writing; any failure rolls the
  project back completely (row, workspace, preview database) and nothing half-restored
  ever appears as a successful import.
- Restore preview: the UI shows exactly what a backup contains before committing.
- Two modes: structure-only (default) and complete (including application records,
  dumped per table and restored into the project preview database).
- Secrets, API keys and provider credentials are never included in portable backups.

## Persistence states (finding 4)

`forge_persistence.js` v3 implements explicit states — uninitialized, loading, ready,
empty, temporarily_unavailable, read_failed, invalid_data, write_failed,
recovery_required — exposed via `getState()`:

- Missing key = legitimately empty. Throwing read = temporarily_unavailable/read_failed.
  Malformed JSON or unexpected structure = invalid_data.
- Mutations are blocked unless the state is mutable. Corrupted storage is only ever
  reset through an explicit `confirmResetCorrupted()` call.
- After an uncertain write failure, the runtime re-reads storage before mutating again
  so a commit that actually landed is merged instead of overwritten.

## Retry dedupe (finding 8)

- Every logical operation carries a stable operation id. A retried add dedupes by opId
  (localStorage) or exact-match recent rows (bridge); toggle retries detect the
  already-flipped row instead of flipping back; remove retries on absent records
  report deduplicated success.
- Generated apps clear submitted inputs after a confirmed successful retry — but only
  inputs unchanged since the failure. Anything typed afterwards is newer input and is
  always preserved.

## AI editing integrity (finding 5)

- One validation pipeline (`validateCandidateHtml`) for patches AND full-document
  rewrites: ordered/balanced document skeleton validation, truncation detection,
  persistence runtime and offline-bridge preservation, and storage identifier pinning
  (table names and storage keys extracted from the source app — a rewrite that renames
  them is rejected because it would orphan user data).
- Duplicate or conflicting patch section identifiers are rejected instead of merged.
- Manual edits made while generation runs are never overwritten: the file is re-read
  before applying and the newer manual version wins with an honest status message.
- Every AI change is recoverable through the undo snapshot stack and the archived
  file history.

## Legacy files (finding 6)

- Internal temp files moved out of the editable workspace entirely; no filename prefix
  is ever excluded from listing, backup or export. Legacy `.forge-*.part` orphans
  migrate to a visible `recovered/` folder — never deleted.
- Proposal deletion is provenance-gated: files of unknown origin are archived before
  removal. Proposals are now included in exports and backups.

## Deletion lifecycle (finding 7)

- Writes of any kind are refused for projects pending/incomplete deletion at the
  repository boundary (`requireWritable`), so delayed operations cannot recreate
  deleted content.
- Incomplete deletions resume at startup (`resumeIncompleteDeletions`); retries are
  idempotent because every verification step checks for absence.

## Database migration safety

- `LegacyDatabaseMigration` converts pre-encryption plaintext databases (main studio
  database, user sandbox and per-project preview databases) using SQLite header
  detection, `sqlcipher_export`, per-table inventory validation, backup-first
  preservation, atomic activation and interrupted-migration recovery.
- An encrypted database whose key metadata is missing fails loudly — it is never
  silently replaced with an empty database.
