# Phase 4.1 Round 9 Corrective Report

Round-9 acceptance deficiencies and their resolution. Reference: PR #7 branch
`devin/phase-4-1-data-integrity-verification`. Round-9 audit reference revision:
`fe36cde74546ba32a8faa2d21795f9bc3a5275a5`; corrections land in later commits —
exact tested SHAs are recorded in the final acceptance delivery.

## P0-01 — Recovery material destruction prevented (IMPLEMENTED — CI VERIFICATION IN FLIGHT)

**Root cause.** `recoverAmbiguousActivation` returned success when any file existed at the
live path; `migrateIfNeeded` skipped non-plaintext files; retention then treated a nonempty
non-plaintext file as proof of a healthy encrypted database — so a corrupted or wrong-key
live database could authorize deletion of the only usable plaintext recovery material.

**Correction.** One authoritative validation pathway — `validateLiveDatabaseAuthority` —
establishes authority only through: successful open with the expected encryption key,
`PRAGMA integrity_check` success, readable schema inventory, and (when completion evidence
implies migrated data) a non-empty application schema. A path existing, a nonempty file, or
a missing plaintext header never establishes authority. `enforceRetentionPolicy` is gated on
this exact validation; the evidence-repair path may reconstruct completion evidence only for
a positively validated database; the startup coordinator halts recovery-required when the live
database is invalid and recovery material survives — and also when it does not, because an
unreadable database is never a legitimate fresh install. No validation logic is duplicated
across pathways: retention receives the same central validation.

**Regression matrix** (in `Phase41RegressionInstrumentedTest`, real startup coordinator,
genuine SQLCipher/SQLite fixtures, controlled clock via marker timestamps):
- `retentionCleanupProceedsOnlyAfterPositiveValidation` — healthy encrypted + expired
  retention → cleanup proceeds, live records intact.
- `corruptLiveDatabaseNeverAuthorizesRecoveryMaterialDestruction` — garbage at live path +
  valid backup + expired marker → recovery-required halt, backup survives with seeded record,
  idempotent across repeated startups.
- `wrongKeyLiveDatabaseNeverAuthorizesCleanup` — valid encryption under a different key is
  indistinguishable from corruption for authority; halt + preservation.
- `emptySchemaLiveDatabaseRejectedDespiteValidEncryption` — zero application tables despite
  valid sqlite_master readability → halt + preservation.

Expired-retention scenarios execute through marker timestamps — never 7 real days.

## P0-02 — Database authority beyond structural integrity (IMPLEMENTED — CI VERIFICATION IN FLIGHT)

sqlite_master readability no longer establishes application authority (see P0-01). The
empty-schema conflict case is explicitly detected when completion evidence implies copied
data. Backward compatibility: databases legitimately carrying zero user tables (never
migrated — no completion evidence) are not rejected, because authority validation only
tightens when durable evidence implies data should exist. The full 10-fixture candidate
collision matrix is partially covered by the regression tests above (corrupted, wrong-key,
empty-schema, truncated-via-corruption) — remaining fixtures (obsolete-data, conflicting-
migration candidates, missing-records) are documented as not yet automated in KNOWN_LIMITATIONS.

## P0-03 — Stranded original regression (VERIFIED — corrected test in round 8, strengthened)

The round-8 assertion failure root cause was confirmed as the test defect the audit
hypothesized: after the restore, `migrateIfNeeded` legitimately re-processes the plaintext
database and re-creates the plaintext retention copy at the same path. The corrected test
verifies the stronger lifecycle guarantee: any post-startup aside must be the migration's
own verified backup of the same genuine content — never stale foreign material. The assertion
was not deleted; it was replaced with stronger lifecycle assertions (documented in the test).

## P1-01 — Genuine concurrent WebView operations (IMPLEMENTED — CI VERIFICATION IN FLIGHT)

The round-8 test was sequential. Round-9 rewrite: operations are dispatched through both
independent live WebView instances before either completion is awaited, with deterministic
controlled synchronization at the persistence boundary (`MutationTestCheckpoints.armPause`):
operation A is verifiably parked inside `before_pending_persistence` (checkpoint arrival is
hard evidence) while operation B is dispatched. Strong overlap (B completes while A is
mid-flight) is recorded when the platform executes bridge threads independently; where the
platform serializes them, B queues — a genuine concurrent execution window at the application
layer serialized at the intentional persistence boundary, exactly as the audit prescribes.
Scenarios covered: simultaneous additions of different records; simultaneous additions with
identical visible content but independent operation identities (both persist — never
deduplicated); exactly-once verification per record; zero orphan envelopes; recreation
correctness. The remaining scenarios of the 11-scenario matrix (concurrent updates same/different
records, delete-update race, clear-completed race, duplicate delivery, ack loss, destruction,
recreation with pendings, process termination with both runtimes) are partially covered by
pre-existing tests (duplicate delivery, ack loss, process-death matrix) and documented in
KNOWN_LIMITATIONS where not yet automated in the two-WebView form.

## P1-02 — Genuine benchmark workloads (IMPLEMENTED — CI VERIFICATION IN FLIGHT)

- **A. Legacy import**: `genuineLegacyV2BackupImportBenchmark` — a v2-format fixture
  generated deterministically BY HAND from the documented format (zip layout, manifest,
  exact records document, historical 2020 timestamp), independent of the current exporter.
  Verifies recognition, parsing, workspace text+binary fidelity, original record ids,
  re-export in current format, and restoration of the re-export. Records format version 2.
  (The outer encryption container is the unversioned production format shared by design.)
- **B. Interrupted restoration**: `interruptedRestorationRetryBenchmark` — genuine
  in-progress interruption of a valid restoration via production-path fault injection at
  `midway_database_restoration`; verifies the interruption actually occurs, no partially
  restored project becomes usable, unrelated projects survive, restart recovery converges,
  retry succeeds with complete inventory and no duplication. Interruption and retry durations
  measured separately. The truncated-input case is retained separately as
  `malformedTruncatedBackupRejectedRegression`.
- **C. Insufficient storage**: `insufficientStoragePressureBenchmark` — controlled
  filesystem failure injection (`ENOSPC` IOException) at the production workspace-write
  boundary during restoration. Verifies the failure actually fires, is surfaced, existing
  projects intact, backup artifact intact, no partial visibility, retry succeeds completely
  after storage recovers, zero data loss. Streaming memory bounds assertions retained.

## P1-03 — Workload fidelity (IMPLEMENTED — CI VERIFICATION IN FLIGHT)

- 500 small files: every file individually verified — exact path, exact content, exact length.
- Ten projects: each individually verified — unique identity, exact record inventory (100 each),
  isolation.
- 100k benchmark seeds 100,001 records intentionally (the +1 is the intentional seed count
  parameter — documented here); measurements now carry explicit `record_count` fields.
- `backupBytes=0MB` rounded representations eliminated — byte-exact counts in a dedicated
  `backup_bytes` column.

## P1-04 — Evidence pipeline gaps (VERIFIED — locally, 19/19 e2e tests)

- Conflicting duplicates are now FATAL in the collector (were silently discarded).
- Exact 10-scenario mandatory inventory enforced — substitutions and missing scenarios fail.
- CI revision binding mandatory: missing/empty/local/incorrect/mixed expected revision all fail.
- CSV/JSON equivalence validated before publication: scenario inventory, revisions, numerics.
- 19 end-to-end negative tests execute the real validator; all invalid cases exit nonzero.

## P1-05 — Measurement semantics (IMPLEMENTED — CI VERIFICATION IN FLIGHT)

Schema v2: baseline/absolute/increase bytes for heap and RSS in both stages, durations,
backup_bytes, record_count, device, api, abi, heap limit, environment (passed through
instrumentation args), expected/actual outcome, revision. Unavailable measurements are the
explicit literal `unavailable` — never zero-filled. Same API level (34) on both emulators;
RAM is the primary changed variable (documented in the workflow configuration).

## P1-06 — Workspace and integration verification (IMPLEMENTED — CI VERIFICATION IN FLIGHT)

- **A. Genuine I/O failure injection**: `genuineIoFailureDuringSaveNeverCorruptsCommittedContent` —
  real IOException injected at the atomic-write boundary; failure verified to occur; committed
  content never corrupted; retry succeeds; repository recreation reproduces committed bytes.
  The supersession regression is retained separately. Round-8 documentation corrected: the
  previous test did not inject an actual I/O exception.
- **B. AI-modified persistence**: the integration workflow now executes mutations (add per
  dataset) through the genuinely modified application's own runtime components, closes and
  reopens the runtime, and verifies every dataset independently. Export/delete/restore/reopen
  legs of the workflow are covered for generic projects by scenario A tests but not yet
  specifically for AI-modified apps — documented limitation.
- **C. Proposal lifecycle**: acceptance and rejection return values asserted directly;
  destination content, proposal removal, unchanged rejected destination verified.
- **D. WebView lifecycle**: bare `webViewHolders.clear()` calls replaced with deterministic
  destruction-before-dereference (`destroyAllTrackedWebViews`); no replaced runtime retains
  active bridge ownership.

## P1-07 — Localized recovery experience (PARTIALLY IMPLEMENTED)

en/fr-CA resources + dedicated recovery-required interface with safe retry exist and are
exercised at the unit level. Genuine two-locale UI verification through the production
startup pathway is not yet automated — documented limitation.

## Section 13 — Process-death matrix

All 9 checkpoints preserved and required. Checkpoint hooks are armable only through volatile
static test state — ordinary production content can never activate them (the JS checkpoint
bridge method is a no-op unless the native side is armed by instrumentation).

## Honest reconciliation of prior inaccurate claims

- Round-8 report claimed the save-failure test injected "a real filesystem failure" — it did
  not; corrected in round 9 with genuine injection and the documentation corrected here.
- Round-8 report claimed the dual-WebView test was simultaneous — operations were sequential;
  corrected with deterministic overlap evidence.
- The three misnamed benchmark scenarios (legacy-import, interrupted-restoration,
  insufficient-storage) did not exercise their named conditions; all three replaced with
  genuine implementations and the original bounded-memory measurement retained inside the
  insufficient-storage scenario.
