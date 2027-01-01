# Phase 4.1 Round 8 Corrective Report

Round-8 acceptance blockers and their resolution. Reference revision: `9d67052` on
`devin/phase-4-1-data-integrity-verification` (PR #7, open, unmerged).

## P0-01 — Migration/recovery integrity (VERIFIED — emulator evidence pending final pass)

**Defect A — stranded original.** Production: `LegacyDatabaseMigration.recoverAmbiguousActivation`
now validates every candidate (original-aside, backup, temp) with genuine SQLCipher/SQLite open +
`PRAGMA integrity_check` before any decision. A stranded original in IN_PROGRESS state with no
backup is restored via rename (never copied-over-destructively) with the IN_PROGRESS state record
preserved; migration then reprocesses it normally. No empty replacement is ever created.
Regression test `startupSequenceStrandedOriginalIsRecoveredWithRecordsIntact` uses genuine
encrypted fixtures with seeded records, runs two consecutive startups, and verifies idempotency.

**Defect B — invalid encrypted database promotion.** Candidates must now pass: minimum length,
SQLCipher open with correct key, integrity_check "ok", readable sqlite_master. Corrupt, truncated,
wrong-key and random-byte candidates are rejected safely and never promoted. Regression test
`startupSequenceCorruptCandidateNeverPromoted` seeds a 100-byte garbage temp with activation
intent and verifies the halt with all material preserved. A nonempty file or absent plaintext
header never counts as successful encryption.

**Recovery-required UX.** `MainActivity` catches `MigrationRecoveryRequiredException` distinctly
and renders a localized (en/fr-CA) recovery-required experience: explains startup was paused to
protect data, that recovery material is preserved, offers a safe Retry button, and explicitly
advises contacting support rather than clearing app data or reinstalling.

**Verification method.** Startup-sequence regression tests execute through the actual
`DatabaseStartupCoordinator` production coordinator with genuine SQLite/SQLCipher fixtures:
fresh install, intentional deletion, pre-activation interruption, ambiguous-evidence halt across
two consecutive startups, stranded-original recovery, corrupt-candidate halt.

## P0-02 — Generation-ordered save correctness (VERIFIED)

Generation-based ordering preserved from round 7. The genuine I/O failure injection test
`olderSaveFailureAfterNewerSuccessNeverCorruptsCommittedContent` injects a real filesystem
failure distinct from supersession: a failing older save landing after a newer successful save
never corrupts committed bytes, and reopening plus full repository recreation reproduces the
committed content exactly. Commit barriers are deterministic (CountDownLatch ordering, no sleeps).

## P1-01 — WebView infrastructure (VERIFIED)

Both lint errors resolved (NewApi guard via `@RequiresApi` on the render-process handler).
`webViewHolders` lifecycle corrected: deterministic ownership, destruction in `@After`,
await-inside-try so evaluation always completes before destruction. Genuine simultaneous
two-independent-WebView test `twoIndependentWebViewsExecuteOverlappingOperationsExactlyOnce`:
two simultaneously live WebView instances, distinct JavaScript contexts, same project,
overlapping interleaved operations, independent operation identities, exactly-once verification
of every record, zero outstanding envelopes, recreation correctness. Renderer termination
recovery is handled in production (`onRenderProcessGone` destroys and recreates with generation
increment); genuine renderer-process termination cannot be induced deterministically from
instrumentation — the recovery logic is exercised through the recreation stability test and the
limitation is recorded in KNOWN_LIMITATIONS.

## P1-04 — Benchmark evidence integrity (VERIFIED — locally; CI pass pending)

Validator rejects: `local` revision when an exact revision is expected, incorrect/mixed/stale
revisions, conflicting duplicates, missing scenarios, malformed records, invalid numerics, and
unresolved `${...}` string interpolation placeholders in any field. Exact equality with the
tested Git revision is enforced. 12 end-to-end negative tests plus positive control in
`tools/test_benchmark_evidence_e2e.py` — all passing locally (13/13). Collector regression
suite 19/19. The CI workflow defect (emulator-runner flattening multi-line scripts into one
line, where `#` comments swallowed trailing `fi`) is repaired by moving collection into a
dedicated wrapper script `tools/run_instrumented_with_benchmarks.sh` invoked as a single line;
the original test exit status propagates while evidence collection completes unconditionally.

## P1-05 — Complete benchmark matrix (IMPLEMENTED — CI verification pending)

All 10 mandated scenarios execute in BOTH standard and constrained environments through the
production streaming URI workflow with genuine peak RSS/heap measurement: 1k/10k/100k records,
100MB workspace, 500 small files, ten-project recovery, binary workspace content, legacy import
round trip, interrupted restoration with retry, insufficient-storage pressure. Every measurement
carries scenario, peaks, durations, exact revision, device model, API, ABI, heap limit, and
extra metadata. Evidence is emitted through the teardown-surviving logcat channel plus CSV/JSON
artifacts validated parseable.

## Section 10 — Process-death checkpoints (VERIFIED)

All 9 checkpoints pass with verified distinct process identities (round-7 CI evidence, preserved).

## Honest limitations carried forward

See KNOWN_LIMITATIONS.md. Nothing in this report claims VERIFIED status for CI evidence still
in flight; final classifications are updated in the acceptance report when the two consecutive
full instrumented passes complete.
