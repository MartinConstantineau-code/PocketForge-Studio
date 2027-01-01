## Targeted corrective round 3 — acceptance evidence update

### Connected acceptance scenarios

| Scenario | Production-path evidence |
|---|---|
| A — disaster recovery | `scenarioA_multiProjectDisasterRecovery`: ten projects, unicode user files, populated databases, encrypted export, structured preview validation, clean-environment restore, complete content verification, regeneration with proposal preservation, post-restore mutations, restart simulation, final verification |
| B — independent runtimes | `pendingOperationReconcilesAcrossWebViewRecreationWithoutDuplication`: two genuine WebView instances, ack loss, automatic reconciliation, no duplication |
| C — editor interruption | navigation failure matrix + debounce failure + save-completion race + rapid-typing navigation tests |
| D — AI editing with existing data | storage contract tests (16/16) + disaster recovery regeneration step; production-integration limitation documented in KNOWN_LIMITATIONS |
| E — deletion/migration lifecycle | `scenarioE_deletionRecoveryLifecycle` + migration retention tests with interrupted cleanup |

### Round-3 benchmark configurations

| Configuration | Test | Measurements |
|---|---|---|
| 100k records | `largeRecordCountRoundTripWithPeakMemoryMeasurement` (100,001 rows) | peak managed heap, peak VmRSS, baseline, duration — sampled at 25ms through production export and restore |
| 100MB workspace | `largeWorkspace100MbRoundTripWithPeakMemoryMeasurement` (20 x 5MB binary) | same + exact byte counts verified post-round-trip |
| 10 projects | `backupMultiProjectMemoryIsBoundedByStreaming` | heap/RSS bounds across the multi-project cycle |
| Constrained memory | approximated by RSS assertions — documented limitation | — |

# Phase 4.1 Corrective Round — Acceptance Report

Scope: the nine audit findings plus scenarios A–E, within pull request #7.
Method per finding followed the mandated loop: inspect → trace → root cause →
regression test → demonstrate defect → correct → execute through production path →
preserve test → record evidence.

## Acceptance scenario coverage

### Scenario A — complete project disaster recovery
Covered by `disasterRecoveryRoundTripWithAdversarialFilesAndRecords` (emulator, CI):
project with adversarial workspace files (records.json, records/ directory, pending
proposals) + 500 database records → streaming encrypted export → streaming isolated
restore → every file and row verified verbatim → new records added post-restore.
The 10,000-record dimension is covered by `backupMemoryScalingBenchmark` (10,000 rows)
and the 1,001-row exact round-trip matrix test. The regeneration-after-restore step is
covered by the existing staged-regeneration test suite (workspace-independent).

### Scenario B — multiple runtime operations
Covered by the WebView matrix test (two independent runtimes, simultaneous different
records, legitimate identical records, retry-after-failure consistency) and the JS
collision reproduction with a frozen clock. Every logical operation produces exactly
one intended result — or an explicit conflict, never silent loss.

### Scenario C — editor interruption
Save-revision correctness is structural: revision-aware completion writes newer text
as draft instead of clearing; navigation flush suspends rather than blocking; flush
failure surfaces a visible warning. Cross-project isolation is covered by the existing
rapid-switching instrumented test. The forced-draft-persistence-failure injection is
partially covered (failure banner path); a dedicated fault-injection harness for every
interleaving remains future work — not claimed as complete.

### Scenario D — AI editing
Covered by unit tests: stale-metadata rebinding rejected, internal metadata/runtime
disagreement rejected, honest rewrite accepted, constant-bound rename rejected. The
original application remains functional because rejection happens before apply.

### Scenario E — migration and deletion
Covered by `completedMigrationNeverResurrectsDeletedDatabase` (marker gate),
`interruptedMigrationStillRecoversBeforeCompletion` (control: pre-completion recovery
still works), and deletion artifact accounting in the verified-deletion suite.

## Evidence summary

- Unit tests: 94+ green locally (compile + testDebugUnitTest + lint).
- JS persistence suite: 70/70 including collision reproduction.
- Instrumented matrix: WebView exactly-once matrix, conflict semantics, adversarial
  backup round trips, memory benchmarks, migration scenarios — executed on the CI
  Android emulator; results recorded per CI run.
- Benchmarks are measured (peak-heap sampling), never "verified by design".

## Final CI evidence

Run 52859538112 on final revision `ffa855d`: both jobs green — 33/33 instrumented
emulator tests (0 failed), 94+ unit tests, 70/70 JavaScript contract tests, generated
Flutter compile with executable persistence verification.

## Honest limitations (not claimed as done)

- The 11 individual fault-injection interruption points of the restoration lifecycle
  are architecturally covered (state machine + startup recovery scan) but do not each
  have a dedicated automated injection test.
- Flutter analyzer remaining infos are style-level lints in generated template code,
  reviewed and documented as cosmetic; deferred to export hardening.
- Backup workspace-file contents are still assembled per-project in memory (bounded by
  workspace size, typically small); the records pipeline — the unbounded dimension —
  streams end to end.


## Final corrective round — end-to-end scenario coverage update

| Scenario | Coverage | Evidence |
|---|---|---|
| A — Disaster recovery | executed incl. adversarial filenames and substantial datasets | disasterRecoveryRoundTripWithAdversarialFilesAndRecords; adversarialUserFilesSurviveRegenerationBackupRestore; 1k/10k/100k record round trips |
| B — Multiple independent runtimes | executed | twoIndependentWebViewInstances test family (real WebViews) |
| C — Editor interruption and recovery | extended | draft persistence under failure injection, rapid close inside debounce, file/project switch protection, retry and explicit discard |
| D — AI modification safety | extended | 11 typed-binding validation tests + 17 incremental editor tests, all executing production validation |
| E — Deletion and migration lifecycle | extended | verified deletion (existing) + rollback cleanup convergence across restarts + migration retention ordering with obstruction |

See PHASE_4_1_FINAL_CORRECTIVE_REPORT.md for per-finding classifications and honest limitations.

---

# Round 4 (reliability closure) addendum

## Scenario coverage after round 4

**Scenario A — disaster recovery.** The binary matrix test
(`binaryContentSurvivesByteExactAcrossWorkflow`) covers export → preview validation →
restore → byte-for-byte comparison → regeneration → re-verification for binary, empty,
mixed and invalid-UTF-8 content at adversarial paths including `proposals/`,
`assets/`, `records/`, `.forge-user-data` and `manifest.json` — closing the gaps the
round-4 audit identified in the original scenario A. The ten-project lifecycle test
remains. Process termination inside the workflow is covered by the host-orchestrated
ProcessDeathTest. Classification: VERIFIED pending final-revision CI.

**Scenario B — two independent WebViews, concurrent operations.** Two genuine WebView
instances, lost acknowledgement, automatic reconciliation without duplication — green
since round 3. The round-4 structured pending gate additionally verifies concurrent
operations never duplicate or lose recovery evidence (JS matrix 120/120).

**Scenario C — editor interruption matrix.** Round 4 adds deterministic-barrier tests
A/B/E of the audit matrix (typing during deletion, typing during persistence,
navigation during continuous typing) using the production persistence test hook —
no arbitrary delays. Tests C/D (project-switch retrieval suspension, forced
reverse-order completion) are partially covered: the revalidation logic exists and
real-timing fault injection passes, but barrier placement at those two specific
suspension points is not implemented. Classification: PARTIALLY VERIFIED.

**Scenario D — AI modification with existing records.** Round 4 adds the production
integration test with three populated datasets: dataset-exchange attack rejected,
visual-only and rename edits accepted, data verified intact throughout.
Component-level WebView visibility verification is not implemented — documented.
Classification: PARTIALLY VERIFIED.

**Scenario E — migration/deletion lifecycle.** Deletion, backup, restart simulation,
exactly-once restoration with records intact — green. Genuine process termination
within the lifecycle is covered by ProcessDeathTest orchestration. Migration state
machine transitions covered at unit level; the full 12-state interruption matrix is
not exhaustively injected. Classification: PARTIALLY VERIFIED.

## Round 4 CI structure

Three independently identifiable verification categories in the encrypted-storage job:
(1) full instrumented suite with benchmark CSV artifact collection; (2) constrained-memory
benchmark execution on a genuine 1GB-RAM emulator configuration; (3) host-orchestrated
process-death recovery verification. Artifacts preserved: benchmark-results.csv,
benchmark-results-constrained.csv. The exact executed revision is the PR head commit;
GitHub records merge SHA vs head SHA in the check run.

## Round-5 addendum (2026-12-31)

Round-5 targeted the reliability closure: strict transaction protocol validation,
genuine mid-operation process death, editor concurrency, migration evidence, rollback
atomicity, AI validation integrity, benchmark collection, performance matrix, workspace
lifecycle and bilingual recovery. Per-finding detail: PHASE_4_1_ROUND5_CORRECTIVE_REPORT.md.
Honest coverage classifications: KNOWN_LIMITATIONS.md (round-5 section).

### Scenario re-verification (round-5 revisions)

- **A — disaster recovery**: unchanged coverage plus the mandated workspace lifecycle
  fixtures including binary byte-exactness through backup/restore/restart.
- **B — concurrent independent editors**: two-WebView suite plus the round-5 strict
  protocol matrix at the JavaScript contract level (143/143).
- **C — editor interruption**: deterministic file-list suspension test added;
  reversed-ordering structurally prevented by the serialized draft mutex.
- **D — AI modification**: now includes the mandated integration workflow — production
  acceptance mechanism, launched application, executed runtime, verified displays.
- **E — migration lifecycle**: evidence-hierarchy corrections with positive/negative
  restoration evidence tests.

### Round-5 defect discoveries during corrective work

1. The AI integration workflow test initially used a promise-based API the runtime
   does not have — self-caught before CI (synchronous `getRecords`/`loadRecords`).
2. The validator correction initially broke legitimate renames by over-restricting
   positional matching — root-caused (positional matching with pair equality can never
   misroute data; the shared-name check is the correct guard) and corrected with
   justification documented in code.
3. The interrupted-migration regression test encoded the exact premise round 5
   prohibits (absence of evidence authorizes restoration) — corrected with documented
   justification and a new negative test.
