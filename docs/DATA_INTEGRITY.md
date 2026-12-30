# Data integrity

The rules this codebase follows, and where each is enforced.

## Never silently discard user data

- Generated apps report save success only after the database confirms the write
  (`SqlOpResult` contract, `addRecordV2` bridge methods, `forge_persistence.js`).
  Failures show a retryable error banner; form input is cleared only on confirmed
  success.
- Editor drafts are written atomically (tmp + rename) and survive process death.
- Rejected regeneration proposals are archived in file history, not deleted.
- Unsupported functionality in exports is always disclosed in
  `forge/compatibility_report.md` and surfaced in the UI.

## Never report success before confirming it

- `deleteProject` verifies the absence of the preview database file, workspace tree,
  history, generation state, snapshots, staging and drafts before removing the project
  row. Failure leaves the project in `deletion_incomplete` with the exact unverified
  steps; the UI says so and offers retry.
- Backup restore validates the manifest checksums and AEAD tag before importing
  anything; wrong passphrases and corruption are loud errors.

## Regeneration integrity

- Regeneration is staged: the complete resulting tree is built in a staging area and
  activated through a journaled two-rename swap. An interruption mid-swap is recovered
  at startup (original tree restored or activation completed).
- The pre-regeneration tree is kept as a snapshot (last 3). Undo restores it.
- Ownership classification (`generator_owned` / `user_authored` / `pending_alternative`)
  is recorded in a versioned manifest outside the editable tree. User-modified generated
  files are never overwritten: new output becomes a proposal.

## Editor integrity

- Per project+file drafts, debounced 800 ms autosave, atomic writes, retention pruning
  (30 days / 40 files per project).
- Conflict detection: a draft records the hash of the file it was based on; if the
  committed file changed since, the editor warns before overwriting.
- Undo/redo is bounded and grouped by typing pauses.

## Known limits

See KNOWN_LIMITATIONS.md for the honest list.

## Phase 4 additions

- **Editor session isolation**: drafts and saves are bound to (project, path) with
  session tokens; cross-project overwrite is structurally impossible.
- **Backup restoration integrity**: blueprints restored byte-for-byte, validation gate
  on checksums, post-write verification, full rollback on failure.
- **Persistence failure states**: a failed or malformed read never authorizes overwrite
  of stored records in generated applications.
- **Migration safety**: pre-encryption plaintext databases migrate recoverably with the
  original preserved; an encrypted database with lost keys fails loudly rather than
  being replaced by an empty one.
- **Retry dedupe**: stable operation ids; retried operations never duplicate or
  double-apply.
- **Deletion lifecycle**: writes blocked for pending-deletion projects; interrupted
  deletions resume at startup.

## Phase 4.1 additions

- **Exactly-once operations (v3 bridge contract)**: every logical mutation carries a stable
  operation id whose outcome is persisted atomically with the mutation in the same SQLite
  transaction. A retry after a lost acknowledgement returns the recorded result instead of
  re-executing — inserts cannot duplicate, toggles cannot double-flip, deletes and clears
  cannot re-run. The operation log is durable across process restarts and retention-capped.
  Two legitimate identical entries remain independent: content is never used as duplicate proof.
- **Structured read contract**: `listRecordsV2` returns `{"ok":true,"rows":[...]}` or
  `{"ok":false,"error":"read_failed"}`. A failed native read is never represented as a
  successful empty database; the runtime enters `read_failed`/`temporarily_unavailable`
  with mutations paused until storage is healthy again.
- **Draft durability**: navigation (close/switch project) flushes pending editor drafts
  synchronously before cancelling debounced writes — no work typed within the debounce
  window is ever silently discarded.
- **Restoration journal**: restore state transitions are durable; interrupted restores
  roll back on the next startup before any project list is shown.
