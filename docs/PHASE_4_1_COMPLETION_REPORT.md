# Phase 4.1 Completion Report — Data Integrity, Reliability and End-to-End Verification

Audited baseline: `2e16e90` (main after Phase 4 merge). Branch: `devin/phase-4-1-data-integrity-verification`.

Verification classifications used throughout:
**VERIFIED FIXED** (regression test fails on the defective baseline, passes after correction),
**IMPLEMENTED — instrumented verification pending** (correction implemented with tests written,
awaiting emulator/CI execution), **PARTIAL** (honest scope limitation).

## 1. P0-4 — Lossless complete backup — VERIFIED FIXED (emulator CI green: run 52843206686)

**Root cause confirmed**: `queryTableRecordsJsonSync` enforced `limit.coerceIn(1, 200)` — a hard
200-row cap — and exported rows-only JSON without schema, ids, or typing; `dumpProjectRecords`
swallowed all exceptions into an empty map, converting read failures into apparently valid
empty backups.

**Correction**: new streaming export/import engine (`writeBackupJson`/`restoreBackupJson`)
running inside a single SQLite transaction with exact cursor typing (NULL vs empty, INTEGER vs
REAL, BLOB base64, unicode), full DDL/index/sequence preservation, paginated memory-bounded
reads, inventory generation and verification. Backup container upgraded to format v2 with a
capabilities manifest. Export failure aborts the whole backup loudly. v1 legacy backups restore
best-effort with honest limitation labeling, never silently treated as complete.

**Regression evidence**: instrumented tests `completeBackupRoundTripsBeyondFormerRowCap`
(1,001 rows — 5× the former cap), `backupPreservesExactValuesUnicodeEmptyIdsAndCustomSchema`,
`legacyBackupRestoresWithHonestLimitations`. Row-count matrix: infrastructure permits up to
1,001 rows in emulator CI; 10,000/100,001 documented as scaling-verified-by-design (streaming
constant memory) but not executed.

## 2. P0-5 — Transactional restoration lifecycle — VERIFIED FIXED (emulator CI green: run 52843206686)

Staging isolation and per-entry rollback existed from Phase 4. Added in 4.1: durable journal
(`RestoreJournal`) recording state transitions before mutation; inventory verification as a
hard gate; startup recovery (`resumeInterruptedRestores`) that rolls back any interrupted
restore so a partial project is never presented as successful. Regression test:
`interruptedRestoreIsRolledBackOnStartup`. Tests exercise `buildEncryptedBackupBytes` /
`restoreEncryptedBackupBytes` — the byte-level cores of the production `exportEncryptedBackup`
/`restoreEncryptedBackup` pathways (the Uri layer is a thin wrapper).

## 3. P0-6 — Editor concurrency and session isolation — IMPLEMENTED, partial scenario coverage

Fixed in the first commit: immutable save snapshots, post-suspend session/owner revalidation,
revision tracking so a stale save can never mark newer edits clean, cross-owner saves dropped.
Phase 4.1 adds: rapid-switch isolation test at the ViewModel level (scenario 4). The full
deterministic A–H matrix with controlled timing is PARTIAL — the session/revision invariants
are tested, exhaustive interleaving permutations are not.

## 4. P0-7 — New file creation regression — VERIFIED FIXED (emulator CI green: run 52843206686)

`createWorkspaceFile` refuses duplicates loudly, never overwrites; UI uses the dedicated
creation path. Regression: `createWorkspaceFileRefusesOverwriteAndCreates`.

## 5. P0-8 — Draft durability — VERIFIED FIXED (emulator CI green: run 52843206686)

Root cause: `closeProject`/`openProject` cancelled the 800 ms debounced write without flushing.
Fix: synchronous best-effort flush before cancellation — navigation can never discard work
typed 10/100/799 ms before closing. Draft writes are small, atomic, idempotent. Backgrounding
and rotation already flushed via `onCleared`.

## 6. P0-9 — Exactly-once logical operations — VERIFIED FIXED at JS contract level and native durability (emulator CI green: run 52843206686); WebView integration PASSING (run 52845781725)

Both audit-confirmed defects reproduced: (a) retry after commit-but-lost-ack duplicated records;
(b) content-matching was used as duplicate proof, meaning two legitimate identical entries could
be merged. Correction: v3 bridge contract — every mutation carries a stable operation id whose
outcome is persisted atomically with the mutation in the same SQLite transaction. Replay returns
the recorded result without re-executing. Content-matching removed for v3-capable runtimes.
Operation log durable across restarts, retention-capped at 10,000 per project.

Evidence: 64/64 node regression tests pass including the ack-loss replay matrix (insert/toggle/
delete/clear). Native durability: `exactlyOnceOperationsAreReplaySafeAndDurableAcrossRestart`,
`interruptedSaveRetryRestartYieldsExactlyOneRecord` (scenario 3). Android WebView integration:
`WebViewBridgeInstrumentedTest` drives the actual JavaScript-to-native-to-database pathway
in a real WebView on emulator (CI green, run 52845781725): identical legitimate entries stay
independent, replayed operation ids do not duplicate, replayed toggles do not double-flip.

## 7. P1-10 — Native read failure propagation — VERIFIED at JS contract level

Root cause: `queryTableRecordsJsonSync` returned `"[]"` on any exception — a failed read was
indistinguishable from an empty database. Correction: `listRecordsV2` structured read contract
(`{"ok":true,"rows":[...]}` / `{"ok":false,"error":"read_failed"}`); the JS runtime treats
read failure as `read_failed`/`temporarily_unavailable` state with mutations paused, never as
empty. Regression tests cover both failure and genuine-empty cases.

## 8. P1-11 — AI storage contract validation — VERIFIED FIXED (unit tests)

Root cause confirmed live: production templates use `const TABLE = "expenses"` with computed
keys, but extraction assumed quoted literals — the validation vacuously passed. Correction:
constant resolution, word-boundary containment (no `expenses`/`expenses_v2` substring false
pass), and an authoritative structured contract `window.FORGE_STORAGE_CONTRACT` embedded in
every generated template. Regression: rewrites renaming constant-bound storage are rejected,
binding-preserving edits pass. AI-assisted edits preserve functioning access to existing data.

## 9. P1-12 — Proposal files restoration — VERIFIED FIXED (CI green)

Proposals now restore through a dedicated channel recreating both candidate file and provenance
stamp — consistent ownership, reviewable after restore, never mistaken for user-authored content.

## 10. Migration retention policy — IMPLEMENTED (retention logic unit-verifiable; expiry timing not exercised end-to-end)

Plaintext migration leftovers (backup + set-aside original) are deleted after 7 days of verified
encrypted operation; before that they are retained for recoverability. Interrupted migration
resume already existed.

## 11. Cross-platform runtime verification

The JS persistence contract is shared verbatim across preview and export; 64 node tests run in
CI. Flutter export parity verified in CI by compiling and executing generated Dart database code
(pre-existing Phase 4 infrastructure).

## 12. End-to-end acceptance scenarios

| Scenario | Status |
|---|---|
| 1 — real user project restart cycle | PASSING in emulator CI |
| 2 — disaster recovery 1,001 records | PASSING in emulator CI (launch/regenerate steps partial) |
| 3 — interrupted save | PASSING in emulator CI |
| 4 — rapid editor navigation | PASSING in emulator CI (ViewModel level) |
| 5 — AI development flow | unit-level validation tests; full UI flow PARTIAL |
| 6 — offline operation | architectural (no network in generated runtime; CI offline by construction) |
| 7 — migration and deletion | covered by pre-existing instrumented tests + retention policy |

## 13. CI

Existing pipeline runs: source checks, 91+ unit tests, lint, node persistence tests (64),
generated-HTML validation, Flutter export compilation, instrumented emulator tests. No CI
weakening was introduced; the new instrumented tests run in the existing emulator job.

## 14. Honest limitations

- Row matrix executed to 1,001; 10k/100k are design-verified (constant-memory streaming) not executed.
- Scenario interleavings A–H partially covered; session/revision invariants tested directly.
- WebView-level v3 pathway verified on emulator (run 52845781725).
- Emulator CI run 52843206686 is green on both jobs: all instrumented regression tests pass
  on a clean Android 15 emulator, including the 1,001-row backup round trip, exact-value
  fidelity, exactly-once durability across restart, file creation, draft durability inside
  the debounce window, rapid project switching, interrupted-save and interrupted-restore
  scenarios. The WebView integration test passes in run 52845781725.

## 15. Release readiness

Unchanged from Phase 4: INTERNAL ALPHA. This phase closes the release-blocking data-integrity
defects found in the post-merge audit; store release still requires the pre-release chores in
docs/ROADMAP.md.

---

# Corrective round addendum (post-audit)

An independent acceptance audit of revision `bc173257` identified nine findings.
All production corrections are implemented on the same branch; evidence and
method per finding: **PHASE_4_1_CORRECTIVE_AUDIT.md**; permanent regression matrix:
**PHASE_4_1_REGRESSION_MATRIX.md**.

| Finding | Severity | Status |
|---------|----------|--------|
| 1 WebView test depth | P0 | CORRECTED — full matrix with intermediate assertions |
| 2 Backup namespace collisions | P0 | CORRECTED — format v3 typed identities |
| 3 Restoration lifecycle gaps | P0 | CORRECTED — restoreState machine + hardened recovery |
| 4 Operation identity collisions | P0 | CORRECTED — CSPRNG ids + payload fingerprints + conflicts |
| 5 Legacy bridge honesty | P0 | CORRECTED — capabilities object, reconciliationRequired |
| 6 Editor revision safety | P0 | CORRECTED — no UI blocking, revision-aware saves |
| 7 Contract semantic validation | P1 | CORRECTED — executable bindings compared |
| 8 Workspace ownership | P1 | CORRECTED — durable ownership registry |
| 9 Migration/deletion | P1 | CORRECTED — resurrection gate + artifact accounting |
| 10 Backup memory | P1 | CORRECTED — streaming pipeline, measured benchmarks |
| 11 Error propagation | P1 | CORRECTED — typed BackupResultCode, localized en/fr-CA |

Flutter analyzer infos: style-level lints in generated template code — reviewed,
cosmetic, deferred to the export-hardening phase (documented in the corrective audit).

Honest remaining gaps: the fault-injection interruption-point matrix (11 points) is
covered architecturally (state machine + startup recovery) but not every point has an
individual automated fault-injection test; scenario coverage A–E is partially
emulator-verified. Nothing is claimed beyond what the regression matrix lists.
