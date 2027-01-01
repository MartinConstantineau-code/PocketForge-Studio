# Phase 4.1 Regression Matrix

Permanent automated regression inventory after the targeted corrective round.

## JavaScript contract tests — tools/js_tests/persistence.test.js (86 tests)

Exactly-once insert/toggle/delete/clear replay; conflicting-id rejection; legitimate
identical duplicates; frozen-clock collision independence; string/number id forms;
failed mutations never recorded; lost-ack reconciliation sequence (audit reproduction);
pre-commit failure retry; never-committed resubmission; intentional duplicates;
storage-state machine (read failure, corruption, recovery, reset); 100-runtime id
uniqueness. CI: `Validate generated JavaScript contracts` step.

## Kotlin unit tests

- IncrementalAiEditorTest (17) — patch application, truncation, structure.
- IncrementalAiEditorStorageContractTest (16) — runtime bindings incl. role exchange
  rejection, renames, reorders, duplicate collapse, constants, comments, dead strings,
  unresolved dynamic bindings.
- PersistenceContractTest, ForgeEnginesUnitTest, PortableBackupTest, EditorDraftStoreTest,
  StagedRegenerationTest, VerifiedDeletionTest, AppSpecificationTest.

## Instrumented tests (Android emulator, real SQLCipher)

- Phase41RegressionInstrumentedTest — disaster recovery round trip, exact rows/ids/unicode/
  nulls, interrupted restore fault matrix, ownership preservation.
- Phase41FinalCorrectiveInstrumentedTest — draft-failure navigation matrix, restoration
  outcome accounting, rollback convergence, delimiter-collision conflicts, migration
  retention, adversarial files, 100k round trip, 100MB workspace round trip, multi-project
  benchmark with peak-memory measurement.
- Phase41TargetedCorrectiveInstrumentedTest — pending-op reconciliation across recreation,
  retention preservation, artifact verification, proposal destinations, debounce failure,
  save-completion race, rapid-typing navigation, scenarios A and E.
- WebViewBridgeInstrumentedTest — full exactly-once matrix through a real WebView;
  two-independent-WebView lost-ack reconciliation.

## CI verification categories

| Category | Workflow step |
|---|---|
| Compilation/lint | build-test |
| Unit tests | build-test |
| JavaScript contracts | build-test (70+16 … now 86) |
| Flutter generated compile+persistence | build-test |
| Android instrumentation incl. WebView/benchmarks/fault injection | encrypted-storage |

## Round 4 additions (reliability closure)

| test | finding | layer |
|---|---|---|
| persistence refusal blocks submission | P0-01 | JS (120 checks) |
| persistence exception blocks submission | P0-01 | JS |
| ambiguous-write resolution via original identity | P0-01 | JS |
| conflict vs identical classification | P0-01 | JS |
| null/malformed/missing-fields ack matrix | P0-02 | JS |
| definite rejection finalizes envelope | P0-02 | JS |
| lookup-failure never duplicates | P0-02 | JS |
| ProcessDeathTest two-phase + force-stop orchestration | P0-03 | host+instrumented |
| typingDuringDraftDeletionNeverLosesNewerRevision (barrier) | P0-04 | instrumented |
| typingDuringDraftWriteNeverInvalidatesNewerRevision (barrier) | P0-04 | instrumented |
| navigationDuringContinuousTypingPreservesLatestRevision | P0-04 | instrumented |
| binaryContentSurvivesByteExactAcrossWorkflow (all byte values, adversarial paths) | P0-05 | instrumented |
| migration state machine + resurrection guard | P0-06 | unit+instrumented |
| rollback eligibility before destruction | P1-01 | instrumented |
| proposal intents in backup payload round trip | P1-02 | instrumented |
| aiEditsWithPopulatedDatasetsNeverReassignStorage | P1-03 | instrumented |
| numerical benchmark recording (CSV artifact) + constrained-memory job | P1-04 | instrumented+CI |
| restore warnings compose + localized strings | P1-05 | unit |
| RecoveryStateComposeTest banner appear/retry/discard | P1-05 | Compose UI |


## Round-5 additions (permanent)

| Defect | Regression test | Type |
|---|---|---|
| Incomplete insert acknowledgement `{ok:true}` accepted without record id | persistence.test.js R5-2 | JS contract |
| Incomplete rejection `{ok:false}` destroying recovery evidence | persistence.test.js R5-3/R5-3b | JS contract |
| Malformed outcome lookup triggering resubmission | persistence.test.js R5-4 | JS contract |
| Unknown/missing/future preparation statuses falling through to submission | persistence.test.js R5-1/R5-1b/R5-1c/R5-V | JS contract |
| Incomplete toggle acknowledgement | persistence.test.js R5-X | JS contract |
| Positional reassignment of a named component accepted | positionPreservingReassignmentOfNamedComponentIsRejected (unit) + aiModificationIntegrationWorkflowVerifiesActualDisplays (instrumented) | unit + WebView integration |
| Save completion publishing stale file list/preview after project switch | fileListSuspensionDuringProjectSwitchNeverPublishesStaleState | instrumented, deterministic barrier |
| Migration restoration authorized by absence of evidence | migrationRecoveryWithoutAnyEvidenceDoesNotRestore | instrumented |
| Rollback/activation check-then-act race | atomic conditional SQL + per-project mutex (structural) | structural |
| Benchmark evidence silently missing | recordBenchmark hard failure + validate_benchmark_csv.sh CI gate | CI structural |
| Workspace fixtures displaced through lifecycle | mandatedWorkspacePreservationLifecycle | instrumented |
| Mid-operation process death at 5 checkpoints | tools/process_death_test.sh matrix | host-orchestrated |
