# Phase 4.1 Corrective Audit — Implementation Record

This document records the corrective engineering round following the independent
acceptance audit of revision `bc173257d0e2b2424c744687a06d9f0f085b94e8`. Work was
performed inside pull request #7 on branch `devin/phase-4-1-data-integrity-verification`;
the pull request was never closed, merged, or replaced.

## Finding 1 (P0) — WebView integration test failure

**Root cause (confirmed):** the original harness passed record ids as JSON strings to
a bridge method declared with a `Long` parameter; the JavaScriptInterface conversion
silently fails for non-numeric types, so the toggle never executed and the record
stayed `Open`. The engine-level replay test had a second, deeper flaw: it compared
two resulting states without first proving the initial mutation succeeded — it could
pass when BOTH attempts failed.

**Correction:** the WebView test was rewritten as a full matrix
(`WebViewBridgeInstrumentedTest.fullExactlyOnceMatrixThroughRealWebView`) with
intermediate assertions at every step: insert success is proven before the row is
trusted; the first toggle's native result is captured and asserted before the replay;
the actual database is queried between steps; a different op id is asserted to toggle
the same record back; string-form ids must not silently succeed; nonexistent ids fail
honestly; failed-op replay consistency is checked; two independent runtimes are proven
to both persist their mutations. A second test covers restart+retry durability and
post-restart conflict detection.

## Finding 2 (P0) — backup manifest namespace collisions

**Root cause (confirmed):** user files were archived under `project_N/files/<path>`
while internal payloads lived at `project_N/records.json`, and the manifest keyed
checksums by the short relative path — a user file named `records.json` collided
with the internal payload of the same identity.

**Correction — backup format v3:** every entry item is a typed, unambiguous identity:
`category` (project_metadata / workspace_file / proposal_file / database_records /
database_inventory / legacy_table_records), canonical `archivePath`, logical
`workspacePath`, `sha256`, `length`, `required`. Workspace files live under
`project_N/workspace/` verbatim; internal payloads under `db/` and `meta/` — collision
is impossible by construction. The parser validates duplicate archive paths, missing
required entries, length and checksum consistency, and declared-vs-found project
counts. Regression test: `backupSurvivesAdversarialWorkspaceFilenames` round-trips
`records.json`, `project.json`, `manifest.json`, `record_inventory.json`,
`records/tasks.json`, `proposals/lib/main.dart`, `nested/records.json` simultaneously.
Versions 1 and 2 backups still parse through their original paths.

## Finding 3 (P0) — transactional restoration lifecycle

**Root cause (confirmed):** the project row was inserted as an ordinary active project
BEFORE the journal write — a crash in between left a partial project visible with no
recovery signal; a corrupted journal was read as empty.

**Correction:** `app_projects` gained a `restoreState` column (migration 2→3). Rows
are inserted in `restoring` state — excluded from every normal query — and activated
(`restoreState = active`) only after every file and record verifies. Startup recovery
rolls back journal-interrupted entries AND any row stuck in a non-active restore
state even without a journal entry (covering the begin-write crash window); rows that
completed activation are never rolled back. A corrupted journal sets an explicit
signal and recovery falls back conservatively to database-state inspection — the
corruption is surfaced in recovery results, never read as "empty".

## Finding 4 (P0) — global operation identity (independently reproduced data loss)

**Root cause (confirmed and reproduced):** `op-<millisecond timestamp>-<counter>`
collides across independent runtimes in the same millisecond. Runtime A submits Lunch,
runtime B submits Coffee, both generate the same id; the second insert is swallowed as
a "replay" of the first. Silent data loss.

**Correction:**
- Operation ids now carry 128 bits of randomness from the platform CSPRNG (with a
  multi-source offline fallback) plus a per-runtime instance id — collision is
  cryptographically improbable, not merely unlikely.
- `_forge_ops` gained a `payload_fp` column (schema-migrated in place): the SHA-256
  fingerprint of the exact mutation input. Reusing an id with the SAME payload returns
  the recorded result (legitimate retry); reusing it with a DIFFERENT payload raises
  an explicit CONFLICT error — never silent suppression. Conflict detection is scoped
  by table and kind and survives engine restart.
- Retention pruning is post-commit maintenance: a pruning failure can never be
  reported as a failed user mutation. Replay protection is honestly bounded to the
  newest 10,000 operations per project — documented, not claimed as indefinite.
- Internal `_forge_` tables are excluded from backup inventories and user-facing
  table listings: operational metadata is distinct from user data.

**Proof:** `collision repro` tests in `tools/js_tests/persistence.test.js` freeze the
clock for two runtimes — both mutations persist (before the fix the test design
collapses them). `operationIdReuseWithDifferentPayloadIsAnExplicitConflict` and
`operationConflictsAreScopedPerTableAndKind` instrumented tests cover the native path;
100-runtime uniqueness is asserted in JS.

## Finding 5 (P0) — legacy bridge compatibility

**Correction:** the runtime now exposes a `capabilities` object: `exactlyOnce` and
`operationIdentity` are true ONLY for the v3 operation-id backend; `uncertaintyPossible`
is true on every legacy bridge. Heuristic legacy dedup outcomes (content matching,
status comparison) are marked `heuristic: true, reconciliationRequired: true` — never
presented as confirmed exactly-once results. Content matching is documented in code
and docs as a heuristic, not proof. See DATA_INTEGRITY.md for the per-version guarantee
matrix.

## Finding 6 (P0) — editor draft durability / save revision safety

**Root causes (confirmed):** `flushPendingDraftNow` blocked the UI thread with
`runBlocking` and swallowed failures; undo/redo did not advance the revision counter;
a completing save unconditionally cleared the draft — including drafts of NEWER text.

**Correction:** navigation flushes suspend instead of blocking (draft first, detach
second); flush failure surfaces a visible copy-your-text warning. Undo and redo advance
the revision. Save completion: when the user typed during the save, the newer text is
written as the draft instead of the draft being cleared; the draft is cleared only
when the saved revision is current. Process-teardown flush uses a dedicated
non-suspending write path, never `runBlocking` on the UI thread.

## Finding 7 (P1) — AI storage contract semantic validation

**Root cause (confirmed and reproduced):** validation extracted identifiers from text
(including the embedded contract metadata) and substring-searched the candidate. A
rewrite preserving the stale `FORGE_STORAGE_CONTRACT` block while rebinding
`createRuntime` to `forgelocal_notes_entries_v2` passed validation.

**Correction:** `executableStorageBindings()` parses what `createRuntime` is actually
invoked with, resolved through constant indirection — comments, dead strings and stale
metadata never count. Validation compares the existing executable bindings against the
candidate's executable bindings; a candidate whose embedded contract disagrees with
its own runtime bindings is rejected as internally inconsistent. Regression tests:
`staleContractMetadataDoesNotMaskExecutableRebinding`,
`metadataRuntimeDisagreementWithinCandidateIsRejected`,
`legitimateRewritePreservingBindingsPasses` (control).

## Finding 8 (P1) — legacy workspace ownership

**Correction:** explicit durable per-file ownership registry (`ownership.json` in the
project state directory): USER_AUTHORED, GENERATED, GENERATED_MODIFIED,
PENDING_PROPOSAL, LEGACY_UNKNOWN, INTERNAL_RECOVERY. Ownership is never inferred from
a directory name. Restored proposal files are classified LEGACY_UNKNOWN — their true
origin is unknowable, so they are archived before deletion rather than disposable.
User edits of generated files transition GENERATED → GENERATED_MODIFIED. Deletion of
proposal candidates consults the registry: only known-generated unmodified content is
disposable.

## Finding 9 (P1) — migration retention + deletion

**Root causes (confirmed):** a missing live database with an existing plaintext backup
was always read as an interrupted migration — even after successful completion, so
post-migration deletion or data loss would resurrect the plaintext original (including
deleted projects) and re-expose it indefinitely. Project deletion did not account for
plaintext migration leftovers or SQLite sidecar files.

**Correction:** the `.migration-completed-at` marker now distinguishes the cases —
interrupted-migration recovery applies only while migration never completed. Deletion
accounts for `-wal`/`-shm`/`-journal` sidecars, `.pre-encryption-backup`,
`.migration-tmp`, `.migration-completed-at` and `.migrated-plaintext` artifacts, with
verified outcomes feeding the honest deletion-incomplete reporting.

## Finding 10 (P1) — large backup memory

**Correction:** the pipeline is streaming end to end: rows flow database cursor → ZIP
entry → chunked cipher → destination stream. The complete records document, plaintext
ZIP and ciphertext container are never resident at once. Restore decrypts
chunk-by-chunk through a temporary file. Measured benchmarks (not "verified by
design"): `backupMemoryScalingBenchmark` (1,001 / 10,000 records with a non-linear
scaling assertion) and `backupMemoryBenchmarkLargestSize` (100,001 records, peak heap
growth must stay below the backup size itself) run on the emulator in CI, sampling
peak heap every 5 ms during export.

## Finding 11 (P1) — backup error propagation

**Correction:** typed `BackupResultCode` outcomes (SUCCESS, CANCELLED, NO_PROJECTS,
READ_FAILED, WRITE_FAILED, INSUFFICIENT_STORAGE, UNSUPPORTED_SCHEMA,
VERIFICATION_FAILED, INVALID_BACKUP, WRONG_PASSPHRASE, RECOVERY_REQUIRED);
`exportEncryptedBackupTyped` classifies every failure path; the passphrase array is
zeroed in a `finally` on every exit. Record-read failure mid-stream aborts the export
loudly — a partial output file is a visible failure, never a valid-looking backup.

## CI validation evidence (final revision)

Run **52859538112** on revision `ffa855d` — both jobs green: build-test (compile, lint,
94+ unit tests, 70/70 JS contract tests, generated Flutter compile + 8 executable
persistence tests) and encrypted-storage (all 33 instrumented emulator tests, 0 failed),
including the WebView exactly-once matrix, the 11-point fault-injection restoration
matrix, adversarial backup round trips, memory benchmarks and migration scenarios.

Notably, the fault-injection matrix caught a real production defect during this round:
the `restoreState = "restoring"` marker had landed on the generated-project insert
rather than the restoration insert, making restored projects active from birth and
newly created projects invisible — exactly the class of defect the lifecycle was
designed to prevent. Corrected in `ffa855d` and re-verified green.

## Flutter analyzer issues

The CI-generated Flutter export compiles with `flutter analyze
--no-fatal-infos --no-fatal-warnings`; the remaining analyzer infos are style-level
lints in generated template code (e.g. prefer-const, library-private-types) that do
not affect compilation or behavior. Reviewed; cleanup is cosmetic and deferred to the
export-hardening phase rather than mixed into corrective data-integrity work.
