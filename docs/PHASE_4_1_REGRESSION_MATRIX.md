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
