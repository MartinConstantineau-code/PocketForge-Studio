# Phase 4.1 — Round 11 Corrective Report (Final Release-Blocker Closure)

Audited revision: `5fcbaff838e654a172c9fe6afda08c3173b60b70` (CI Run #149).
Corrective revision: see traceability matrix — final revision is the last commit on
`devin/phase-4-1-data-integrity-verification` referenced by the closing CI evidence.

## Finding 1 (P0): SQLite snapshot and WAL consistency — VERIFIED-pending-CI

Root cause: `PRAGMA wal_checkpoint(TRUNCATE)` result was ignored and checkpoint
exceptions suppressed before copying the main database file. In WAL mode, committed
records live in the `-wal` sidecar until checkpointed; copying only the main file
produced a snapshot silently missing committed records while passing integrity_check.

Correction (LegacyDatabaseMigration.kt):
- Checkpoint result strictly verified: `(busy, log_frames, checkpointed_frames)` —
  busy != 0 or frames mismatch halts migration with an explicit error.
- Post-close structural verification: non-empty WAL sidecar after checkpoint halts migration.
- Concurrent-modification detection: SHA-256 digest of the source before and after the
  copy; divergence deletes the staged copy and halts migration.
- Every halt path preserves existing recovery material.

Regression tests (permanent, instrumented):
- `walCommittedRecordsSurviveMigrationSnapshot` — WAL-mode plaintext database migrates
  with every committed record; the staged backup contains the complete authoritative content.
- `activeReaderBusyCheckpointHaltsMigrationSafely` — genuine active reader holding the WAL;
  migration halts, pre-existing backup byte-untouched.
- `concurrentWriteDuringCopyHaltsMigrationSafely` — mid-copy source mutation detected by
  digest comparison; staged copy deleted; backup intact.

Honest limitation: constructing genuinely uncheckpointed committed WAL content through the
public SQLite API is not deterministic (close-time auto-checkpoint behavior); the WAL test
verifies end-to-end record completeness through the production migration path, and the
busy-checkpoint test exercises the genuine busy path with an active reader.

## Finding 2 (P0): Recoverable migration backup replacement — VERIFIED-pending-CI

Root cause: the previous backup was deleted before replacement completed.

Correction: recoverable atomic transition protocol —
1. crash recovery first: survivor-without-active-backup is restored before anything else;
2. previous generation renamed to `.previous` survivor (never deleted up front);
3. staged generation validated before activation, then rename-activated;
4. activated generation re-validated after activation;
5. only then is the survivor released.
Any failure restores the survivor — at least one complete, readable recovery generation
exists at every instant. No destructive copy-over fallback remains.

Regression test: `interruptedReplacementSurvivorGenerationRecovered` — termination
mid-replacement (backup absent, survivor present) recovers a complete readable generation
on restart.

Partially verified: failed-rename and metadata-persistence-failure injection are covered
by structural halt-path analysis and the survivor-restoration contract test; full
fault-injection matrix across all five enumerated interruption points is not implemented.

## Finding 3 (P0): Database identity and retention authorization — VERIFIED-pending-CI

Root cause: structural validation alone (backward-compatible startup authority) also
authorized destruction of recovery material.

Correction: strict separation. `authorityPermitsCleanup` governs startup only.
`destructionAuthorized` additionally requires positive identity evidence:
- consistent, parseable, non-empty migration provenance inventory (schema consistency
  already verified by authority validation), OR
- full application-schema identity for legitimate historical installations
  (Room identity table + required application tables/columns).
Missing, corrupted, or unpersisted provenance = uncertain authority = recovery copies
preserved indefinitely.

Regression tests: `missingProvenanceNeverAuthorizesDestruction`,
`corruptedProvenanceNeverAuthorizesDestruction` — valid encrypted database with expired
retention and absent/corrupted provenance: backup survives. Positive path covered by
`retentionCleanupProceedsOnlyAfterPositiveValidation` (fixture updated with consistent
provenance). Round-10 schema-identity tests (`seed_check` unrelated-database rejection)
preserved.

Partially verified: the full 8-case matrix (unexplained disappearance, conflicting
evidence variations, proven intentional deletion) is covered in part by existing
migration-state tests; not every enumerated case has a dedicated fixture.

## Finding 4 (P1): Evidence-validation gaps — VERIFIED (local negative tests)

All four independently-reproduced escapes closed:
1. Expected-success/actual-failure divergence → fatal `OUTCOME_DIVERGENCE` in both
   collector and CSV validator.
2. Standard measurement submitted as constrained → `ENVIRONMENT_MISMATCH` exact
   environment binding in both pipelines.
3. Malformed measurement alongside valid records → fatal `MALFORMED_RECORD` (was already
   fatal in collector since round 10; validator hardened).
4. Identical duplicate JSON measurement → duplicate detection before dictionary indexing.

`tools/test_benchmark_evidence_e2e.py`: 33/33 negative tests pass locally including the
four reproduced-failure tests through the complete production evidence pipeline.

## Finding 5 (P1): Integration coverage completion

Already present on audited revision (preserved): 16/16 host-orchestrated process-death
checkpoints incl. RestoreProcessDeathTest restoration matrix; concurrent overlapping
WebView operations test; AI-modification integration workflow test.

Added this round:
- `proposalLifecycleDirectAssertionsBinaryCollisionAndOutcomes` — binary byte-exactness
  through production byte channels, acceptance promotion, rejection preserving user
  content, independent multi-file collision resolution.
- `restorationRetryProducesExactCountsAndIdentities` — repeated restoration never
  duplicates identities; exact per-project content verification.

NEW PRODUCTION DEFECT found and fixed during round 11: `acceptProposal` transcoded
proposal content through text — binary proposals (invalid UTF-8) were corrupted on
acceptance. Fixed: byte-exact promotion via `atomicWriteBytes`.

Not implemented: en/fr-CA recovery UI through full production startup with retry tap
exists at Compose-state level only (round-10); multi-WebView three-instance concurrency
beyond the two-instance overlap test; workspace persistence fault-injection extension
beyond existing channels. Documented in KNOWN_LIMITATIONS.md.

## Finding 6: Two consecutive complete CI verification runs

Execution evidence: see PR checks on the final revision — required before acceptance
verdict. This report is updated when both runs complete.

## Traceability matrix

| Finding | Classification |
|---|---|
| P0-1 WAL snapshot consistency | IMPLEMENTED — CI verification pending at writing |
| P0-2 recoverable replacement | IMPLEMENTED — CI verification pending at writing |
| P0-3 identity/destruction separation | IMPLEMENTED — CI verification pending at writing |
| P1-4 evidence validation gaps | VERIFIED (33/33 negative tests, local execution) |
| P1-5 integration coverage | PARTIALLY VERIFIED (additions implemented; enumerated gaps documented) |
| Two consecutive CI runs | NOT COMPLETE at writing |
