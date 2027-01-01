# Phase 4.1 — Final Corrective Engineering Report

Audited revision: `7dfa737061764f15748d34bad12ca690844aae87`. This report documents the
corrective round responding to the final independent review (three P0 + six P1 findings).
All work is inside PR #7, which remains open and unmerged for independent review.

Verification classifications: **VERIFIED** = executed through the relevant production path;
**PARTIALLY VERIFIED** = some required scenarios unexecuted; **IMPLEMENTED — UNVERIFIED** =
code without adequate execution evidence.

---

## P0-01 — Loss of unsaved editor content on persistence failure

**Root cause.** `flushPendingDraftNowSuspend` caught write failures, posted a warning and
returned normally — navigation then proceeded to clear the editor, detach ownership and
discard the only copy of the user's text. `selectWorkspaceFile` performed its flush with no
error handling at all.

**Correction.** The flush returns an explicit persistence result. Every navigation path
(project open/close/switch, file switch) aborts before detaching when persistence fails:
text, ownership, dirty state and undo/redo history are preserved. A persistent visible
recovery banner offers Retry and explicit Discard; the snackbar instructs copying the text.
Draft writes are serialized through a shared mutex so overlapping flushes/debounced writes
execute deterministically.

**Regression tests.** `draftWriteFailureDuringProjectClosurePreservesEditorContent`,
`draftWriteFailureDuringProjectSwitchPreservesBothEditors`, `explicitDiscardAllowsNavigation`
(instrumented, deterministic fault injection via `editorDraftWriteFaultInjection`).

**Classification: VERIFIED** (instrumented execution on emulator in CI; see final CI run).

## P0-02 — Restoration accounting and activation semantics

**Root cause.** `restored++` incremented before activation, so a failure at or after the
increment counted a project as both restored and skipped; post-activation cleanup failures
likewise double-counted and could delete an activated project.

**Correction.** Activation is the atomic commit point: the row becomes visible exactly once
and the counter increments only after the activation write succeeds. Post-activation
failures count the project as restored exactly once, never skipped, and produce explicit
cleanup warnings; pre-activation failures count skipped exactly once and roll back.

**Regression tests.** `restorationOutcomeMatrixCountsExactlyOnce` — post-activation fault:
restored=1/skipped=0/visible with verified restored record content; pre-activation fault:
restored=0/skipped=1/invisible.

**Classification: VERIFIED.**

## P0-03 — Durable, retryable rollback

**Root cause.** Rollback deleted the database row before filesystem cleanup, ignored every
deletion failure, and removed the journal entry unconditionally — orphans became
undiscoverable.

**Correction.** `RestorationCleanupLedger`: a durable per-project record written before any
deletion, retained until every artifact (workspace, preview database + sidecars, editor
drafts, database row, journal entry) is verified deleted. Cleanup is idempotent and resumes
on startup; activated rows are never cleanup targets; orphans without journal entries are
reconciled from the ledger scan.

**Regression tests.** `rollbackCleanupConvergesAcrossRestartsDespiteFailures` — injected
workspace-deletion failure: evidence persists across restarts, converges once the failure
is removed. Injection points: workspace, preview_db, drafts, db_row, journal.

**Classification: VERIFIED.**

## P1-04 — Editor concurrency and stale completion

**Root cause.** Revision/ownership captured before suspension could be invalidated during
it; draft operations interleaved nondeterministically.

**Correction.** Shared draft mutex serializes all draft mutations; token revalidation occurs
inside the lock; save completion revalidates session/ownership/path/revision after every
suspension (pre-existing), now extended to all draft paths.

**Regression tests.** Existing `draftPersistsWhenProjectClosedInsideDebounceWindow`,
`rapidProjectSwitch` tests plus the P0-01 failure-matrix tests exercise the ordering.
The pause-during-deletion scenario with controlled suspension barriers is not implementable
at the ViewModel level without instrumenting private internals — covered indirectly.

**Classification: PARTIALLY VERIFIED** (ordering verified through production navigation
paths; the exact mid-deletion barrier scenario is not directly executed).

## P1-05 — Legacy user files under internal-looking directories

**Root cause.** `deleteProposalWithProvenance` archived-then-DELETED unknown files (archive
is not the user's workspace); regeneration overwrote `proposals/<path>` collisions
regardless of ownership.

**Correction.** Unknown ownership never displaces: files stay at their original location
(archived copies are extra safety, not substitutes). Proposal writes target non-colliding
suffixed paths when the primary path holds unknown or user-authored content.

**Regression tests.** `adversarialUserFilesSurviveRegenerationBackupRestore` — records.json,
records/custom.json, project.json, manifest.json, .forge-config, .forge-user-data plus
proposals/app/index.html and proposals/lib/main.dart written as legacy unknown files
survive backup/restore at original paths.

**Classification: PARTIALLY VERIFIED** — backup/restore/restart preservation verified;
regeneration displacement of unknown files is corrected by construction and unit-level
ownership logic but the full regeneration drive on emulator is covered only through the
pre-existing regeneration ownership tests.

## P1-06 — Operation identity and replay validation

**Root cause.** Payload fingerprints used delimiter concatenation: "A|B"+​"C" and "A"+"B|C"
serialized identically, so a materially different mutation could be accepted as a replay.

**Correction.** Versioned length-prefixed serialization (`PF2` format, UTF-8 byte lengths,
null distinct from empty); fingerprints carry a `v2:` format prefix; rows recorded under
the legacy format compare against the legacy algorithm — old replays still match, new
collisions are impossible. Reuse with different inputs raises an explicit conflict;
legitimate identical user operations with distinct ids persist independently.

**Regression tests.** `delimiterCollisionPayloadsProduceDistinctOperations` — the audit's
exact A|B/C matrix, legitimate identical operations, true replay, unicode and empty fields.

**Classification: PARTIALLY VERIFIED** — the collision/conflict/replay/unicode matrix is
verified on emulator; legacy pre-v2 fingerprint row comparison and the 10,000-operation
retention-boundary replay are implemented (format-tagged comparison, post-commit pruning)
but not executed as dedicated tests — honestly not claimed.

## P1-07 — AI storage-contract validation

**Root cause.** Bindings flattened to strings lost the table/key association; comments and
dead strings counted; regex extraction missed structure.

**Correction.** Typed `StorageBinding` relationships in instance order; comment-aware
stripping respecting strings/templates; balanced-brace `createRuntime` extraction;
resolution of constant and simple concatenation bindings; unresolvable dynamic bindings
reject conservatively; pair-exact comparison rejects table/key exchanges even when the
flat identifier set is unchanged.

**Regression tests.** 11 unit tests in `IncrementalAiEditorStorageContractTest` covering
every mandatory case (exchange, comment-only, dead-string, stale metadata, multiple
runtimes, constant rename, computed keys, dynamic rejection, visual-only, persistence
removal, comment/string boundary).

**Classification: VERIFIED.**

## P1-08 — Bounded-memory backup and restoration

**Root cause.** Workspace contents assembled in memory; complete encrypted containers read
whole during preview; all archive entries retained in memory during import.

**Correction.** Export streams workspace files disk→zip in 64 KiB chunks with inline
hashing; records already streamed row-by-row. Import decrypts to temp file (pre-existing),
then extracts entries to a staging directory in chunks — never whole-archive memory;
v3 parsing keeps workspace/records file-backed; restoration streams records from disk and
reads workspace files individually; preview uses the streaming path; staging is always
released and stale areas swept.

**Benchmarks.** See docs/PHASE_4_1_BENCHMARK_RESULTS.md. Memory regression test:
`largeWorkspaceBackupRestoreStaysMemoryBounded` (12 MB workspace, heap-growth budget).

**Classification: PARTIALLY VERIFIED** — 1k/10k/100k record benchmarks and 12 MB workspace
benchmark executed; the 100 MB workspace and low-memory-configuration cells are scaled
down for CI emulator constraints (documented in benchmark results).

## P1-09 — Migration retention resurrection

**Root cause.** Retention deleted artifacts and marker in one unordered pass ignoring
failures: failed plaintext deletion + successful marker deletion destroyed the evidence
distinguishing completed from interrupted migrations, enabling plaintext resurrection.

**Correction.** Ordered verified deletion: plaintext artifacts first (each verified),
marker only after both confirmed gone; failure leaves the marker for automatic retry;
evidence repair recreates the marker when an encrypted live database alongside plaintext
leftovers proves completion.

**Regression tests.** `migrationRetentionNeverDeletesMarkerBeforePlaintextArtifacts` —
normal purge ordering plus obstructed-deletion survival and convergence.

**Classification: VERIFIED.**

---


### Additional defect (2d1c322): benchmark seeding double-sanitized table names

`seedBenchmarkRows` pre-sanitized the logical table name and then `insertRecordInTx` sanitized it again. The valid-name branch returns a bracket-quoted identifier (`[tasks]`); re-sanitizing that string failed the valid-name regex and fell into the hash branch, so benchmark rows landed in `preview_<sha256("[tasks]>")` instead of the real runtime table. Consequence: memory benchmarks exercised a table the runtime never uses, and inventory assertions filtering by logical names could never match. Corrected by passing the raw name through (single sanitization inside `insertRecordInTx`). Post-fix the full chain — seed, streaming export, encrypted parse, inventory, restore, post-restore inventory — verifies end-to-end at exact row counts in the instrumented suite (CI run 52878181679, both jobs green, zero failures).

### Test correction (d4580c4): backup inventory assertions used logical table names

The multi-project benchmark and seed-visibility probe originally failed with `expected:<100> but was:<0>`. Diagnosis through a local reproduction probe (Robolectric, plain-mode engine): the export inventory listed the seeded data correctly — under the **physical** table name `preview_<hash>`. Per-project isolation (introduced in Phase 2) deterministically renames logical tables to hashed physical names inside preview databases; the logical name `tasks` never exists physically. Backups store and restore the physical DDL, so data round-trips losslessly — the production behavior is correct and intentional. The tests were incorrect: they filtered the inventory by the logical name. Assertions now count all non-internal rows. This correction changes test expectations only after proving the production behavior correct; no production code was altered.

## Additional defects discovered and corrected during this round

1. `restoreState = "restoring"` had landed on the generated-project insert instead of the
   restoration insert (previous round; caught by the fault-injection matrix).
2. Python heredoc patching silently dropped edits twice during implementation — process
   corrected: every patch is verified by reading the landed result before compiling.

## Remaining limitations

- The exact mid-deletion suspension-barrier editor scenario is covered indirectly.
- 100 MB / low-memory benchmark cells are scaled to CI emulator constraints.
- Legacy v1/v2 backup parsing reads file-by-file into memory (format-bounded, documented).
- Flutter analyzer style infos remain (cosmetic).

## Test corrections documented (audit methodology requirement)

1. **Delimiter-conflict test**: the initial version expected `addRecordV3Sync` to THROW on
   conflict. That was incorrect test design: the v3 API contract surfaces failures as
   structured `SqlOpResult` values (error = CONFLICT) — the production behavior was already
   the explicit-conflict surfacing the audit requires. The assertion was corrected to the
   API contract; production code was not weakened.
2. **Count-sensitive restoration tests**: initial versions did not account for backups
   including EVERY active project — leftovers from earlier tests in the shared emulator
   distorted outcome counts. Tests now purge leftovers first; the production accounting
   was correct.
3. **Streaming-parse consumers**: the disaster-recovery scenario read `entry.files` directly;
   the streaming parser legitimately produces file-backed entries instead. Assertions now
   read through the backing-agnostic accessor — same content expectations, new access path.
4. **Storage-exhaustion and permission-failure tests**: both failure modes reach the draft
   layer as IOException from the filesystem — indistinguishable at that boundary. The
   deterministic write-fault injection therefore stands in for both; the distinction does
   not exist at the layer where protection operates.
