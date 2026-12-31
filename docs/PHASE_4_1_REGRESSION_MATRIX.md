# Phase 4.1 Corrective Round — Regression Matrix

Every row is a permanent regression test. "Emulator" = instrumented Android test in CI;
"JVM" = unit test; "JS" = tools/js_tests (node).

## Operation identity (Finding 4)
| # | Case | Test | Layer |
|---|------|------|-------|
| 1 | Two runtimes, frozen clock, both mutations persist | collision repro block | JS |
| 2 | 100 runtime initializations → 100 distinct op ids | uniqueness block | JS |
| 3 | Same id + same payload → recorded result (replay) | operationIdReuse…Conflict | Emulator |
| 4 | Same id + different payload → explicit CONFLICT | operationIdReuse…Conflict | Emulator |
| 5 | Conflict scoped per table | operationConflictsAreScopedPerTableAndKind | Emulator |
| 6 | Conflict detection survives engine restart | exactlyOnceSurvivesEngineRestart… | Emulator |
| 7 | Replay durability across restart | exactlyOnceOperationsAreReplaySafeAndDurableAcrossRestart | Emulator |
| 8 | Legitimate identical entries stay independent | matrix test | Emulator + JS |
| 9 | Toggle replay does not double-flip | matrix + WebView tests | Emulator |

## WebView integration matrix (Finding 1) — fullExactlyOnceMatrixThroughRealWebView
| # | Case | Assertion |
|---|------|-----------|
| 1 | Single toggle | native result ok=true captured BEFORE state assertions; row becomes Done |
| 2 | Duplicate replay | stays Done |
| 3 | Three identical replays | stays Done |
| 4 | Different op id, same record | returns to Open |
| 5 | Numeric id | accepted |
| 6 | String-form id | must not silently succeed |
| 7 | Nonexistent id | honest failure, replay-consistent |
| 8 | Failed mutation | consistent outcome on replay |
| 9 | Lost ack / retry | covered by exactly-once replay (same id returns recorded result) |
| 10 | Restart + retry | exactlyOnceSurvivesEngineRestartThroughWebViewOps |
| 11 | Two independent runtimes | Lunch AND Coffee both persist |

## Backup format v3 (Finding 2)
| # | Case | Test |
|---|------|------|
| 1 | records.json user file survives | backupSurvivesAdversarialWorkspaceFilenames |
| 2 | project.json / manifest.json / record_inventory.json user files survive | same |
| 3 | records/tasks.json directory collision | same |
| 4 | proposals/lib/main.dart round trip | same |
| 5 | nested/records.json | same |
| 6 | Tampered container rejected loudly | backupDetectsMissingAndTamperedEntries |
| 7 | 1,001-record exact round trip | existing row-matrix test |
| 8 | v1 legacy backups still parse | legacy round-trip test |

## Restoration lifecycle (Finding 3)
| # | Case | Coverage |
|---|------|----------|
| 1 | Row invisible while restoring | restoreState column + active-only queries |
| 2 | Activation only after verification | restore flow ordering |
| 3 | Crash-window rows rolled back at startup | resumeInterruptedRestores scan |
| 4 | Corrupted journal surfaced | isCorrupt + conservative fallback |

## Editor revision safety (Finding 6)
| # | Case | Coverage |
|---|------|----------|
| 1 | Save during typing never clears newer draft | revision-aware save completion |
| 2 | Undo/redo advance revision | editorRevision++ in both paths |
| 3 | No UI-thread blocking on navigation | suspend flush ordering |
| 4 | Draft flush failure visible | status banner |

## Semantic contract validation (Finding 7)
| # | Case | Test |
|---|------|------|
| 1 | Stale metadata + executable rebinding rejected | staleContractMetadataDoesNotMaskExecutableRebinding |
| 2 | Internal metadata/runtime disagreement rejected | metadataRuntimeDisagreementWithinCandidateIsRejected |
| 3 | Honest rewrite accepted (control) | legitimateRewritePreservingBindingsPasses |
| 4 | Constant-bound rename rejected | rewriteThatRenamesConstantBoundTableIsRejected |

## Memory benchmarks (Finding 10) — measured, not asserted-by-design
| Records | Metric | Assertion |
|---------|--------|-----------|
| 1,001 | peak heap delta, 5 ms sampling | baseline |
| 10,000 | peak heap delta | < 5× baseline OR < half backup size |
| 100,001 | peak heap delta | strictly below backup size |

## Migration/deletion (Finding 9)
| # | Case | Coverage |
|---|------|----------|
| 1 | Completed migration + missing db → no resurrection | marker gate in migrateIfNeeded |
| 2 | Deletion accounts for sidecars/plaintext leftovers | deleteProject artifact list |

## Final corrective round additions (permanent)

| Finding | Test | Location | Type |
|---|---|---|---|
| P0-01 | draftWriteFailureDuringProjectClosurePreservesEditorContent | Phase41FinalCorrectiveInstrumentedTest | instrumented, fault injection |
| P0-01 | draftWriteFailureDuringProjectSwitchPreservesBothEditors | same | instrumented |
| P0-01 | explicitDiscardAllowsNavigation | same | instrumented |
| P0-02 | restorationOutcomeMatrixCountsExactlyOnce | same | instrumented, fault injection |
| P0-03 | rollbackCleanupConvergesAcrossRestartsDespiteFailures | same | instrumented, fault injection |
| P1-05 | adversarialUserFilesSurviveRegenerationBackupRestore | same | instrumented |
| P1-06 | delimiterCollisionPayloadsProduceDistinctOperations | same | instrumented |
| P1-07 | 11 typed-binding validation tests | IncrementalAiEditorStorageContractTest | unit |
| P1-08 | largeWorkspaceBackupRestoreStaysMemoryBounded | Phase41FinalCorrectiveInstrumentedTest | instrumented benchmark |
| P1-09 | migrationRetentionNeverDeletesMarkerBeforePlaintextArtifacts | same | instrumented |
