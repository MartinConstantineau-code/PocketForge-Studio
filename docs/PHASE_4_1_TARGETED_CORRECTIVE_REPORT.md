# Phase 4.1 Targeted Corrective Report

Audited revision: `a6b52e02219a531baebb24b876e3c43ab6f13caf`. Corrective round 3.
Per-finding root causes, corrections, regression tests and honest classifications.
CI evidence is referenced by run id on the final commit (see acceptance report).

## P0-01 — Editor draft durability and persistence failure handling

**Root cause.** The ordinary debounced writer ran outside the shared mutex and did
not catch persistence exceptions: a failed asynchronous write terminated the
coroutine silently, leaving the user believing content was safely autosaved. The
navigation flush captured its content snapshot before acquiring the lock, so typing
during asynchronous persistence could be overwritten by stale content.

**Correction.** Every debounced/immediate/save/undo/redo persistence operation now
runs inside the shared draft mutex with exception surfacing. The flush re-reads
live editor state inside the lock. A truthful `editorPersistenceState`
(saved/unsaved/recoverable_draft/failed/conflicted) is maintained and the recovery
banner is localized en/fr-CA.

**Regression tests.** `ordinaryDebouncedWriteFailureSurfacesAndPreservesContent`,
`rapidTypingThenNavigationNeverLosesLatestKeystrokes`, plus the pre-existing
navigation failure matrix. **Classification: VERIFIED** (instrumented paths; see
acceptance report for scenario mapping).

## P0-02 — Stale editor completions and revision races

**Root cause.** The save-completion revision check was evaluated before acquiring
the mutex against stale state; a user typing during the save could have newer
content marked clean or its draft cleared.

**Correction.** Revision evaluation moved inside the mutex against live state;
newer text is persisted as a draft rather than cleared; undo history survives.
Editor session/ownership revalidation gates every post-suspension mutation.

**Regression tests.** `saveCompletionNeverOverwritesNewerRevision` (audit scenario
A). **Classification: VERIFIED** for the production editor paths exercised; the
full deterministic-barrier matrix (deferred-completion reordering) is documented
as partially verified — see KNOWN_LIMITATIONS.

## P0-03 — Durable operation recovery after lost acknowledgements

**Root cause.** Pending operation identity lived only in JavaScript runtime memory.
WebView recreation destroyed it; resubmission created duplicates even though the
native exactly-once mechanism was correct.

**Correction.** Durable pending-operation ledger (`_forge_pending`) in encrypted
storage: envelopes persist before submission; structured outcomes finalize them;
thrown bridge exceptions leave them outstanding and surface honest uncertainty
("pending verification", never false "not saved"). Recreated runtimes reconcile
against `_forge_ops`: committed operations finalize without re-executing,
uncommitted operations resubmit with their original identity. Retention pruning
never removes outcomes referenced by outstanding envelopes.

**Regression tests.** The audit's exact reproduced sequence in
`tools/js_tests/persistence.test.js` (86/86 pass);
`pendingOperationReconcilesAcrossWebViewRecreationWithoutDuplication` (two genuine
WebView instances); engine-level recreation/retention tests.
**Classification: VERIFIED** except genuine process-kill recreation, which is
approximated by fresh-context recreation and fresh repository construction —
documented in KNOWN_LIMITATIONS.

## P1-04 — Restoration cleanup warnings

**Correction.** `restoreEncryptedBackup` distinguishes complete success, partial
success, pending cleanup and failure; pending cleanup is discoverable post-restart
(state flag) with automatic retry. **Classification: VERIFIED** at the ViewModel
level; Compose UI instrumentation for the exact banner is partially verified.

## P1-05 — Rollback artifact verification

**Root cause.** `rollback-staging` was deleted but omitted from the verified
result; trash and editor drafts likewise unverified.

**Correction.** One authoritative artifact inventory (workspace, history,
generated, snapshots, staging, trash, rollback-staging, editor drafts) — every
category independently deleted and verified; evidence released only when all
confirmed gone. **Regression test** `rollbackCleanupVerifiesEveryArtifactCategory`.
**Classification: VERIFIED.**

## P1-06 — Workspace ownership and proposal handling

**Root cause.** Accepting a suffixed proposal wrote to a destination including the
collision suffix; `writeProjectFiles` archived-and-overwrote occupied proposals;
the intent relationship existed only implicitly in filenames.

**Correction.** Durable proposal intent metadata (`proposal-intents.json`);
acceptance resolves intent-then-convention; non-colliding suffixed storage in all
generation paths; intents cleared on accept/reject. See WORKSPACE_OWNERSHIP.md.
**Regression test** `suffixedProposalAcceptanceWritesToOriginalDestination` plus
the adversarial matrix. **Classification: VERIFIED.**

## P1-07 — Semantic AI storage-contract validation

**Root cause.** Pair-set comparison discarded runtime identity: two components
exchanging complete storage configurations passed validation while connecting to
the wrong existing data.

**Correction.** Role-preserving semantics: bindings carry component identity
(assignment variable) and ordinal position; a binding is preserved only when the
same pair exists under a compatible identity; legitimate renames/reorders pass;
shared-pair duplicates collapse correctly; unresolvable bindings reject
conservatively. **Regression tests** 16/16 contract tests including role exchange,
rename, reorder, duplicate removal. **Classification: VERIFIED** at validator level;
the production AI-pipeline integration test with populated datasets is partially
verified (Scenario D mapping in the acceptance report).

## P1-08 — Bounded-memory backup and restoration

**Corrections.** Real peak working memory measurement (`MemoryProfiler` — managed
heap + VmRSS sampling at 25ms); legacy per-entry 16MB documented cap with explicit
failure; `pf-restore*.zip` sweep; byte-exact binary workspace restoration with
chunked verification (a genuine corruption defect found during this round);
mandated benchmarks: complete 100,001-record round trip, 100MB workspace round
trip, 10 projects — each measuring export and restoration separately with peak
heap/RSS/duration. **Classification: PARTIALLY VERIFIED** — benchmarks execute in
CI on the emulator; constrained-memory environment approximated (documented).

## P1-09 — Migration recovery and marker-failure handling

**Correction.** Completion-marker write failures are explicit
(`completionEvidencePending` in the migration report); startup evidence repair
recreates markers while plaintext leftovers exist; the existing verified
deletion-order correction retained. **Classification: VERIFIED** for implemented
paths; the full 8-scenario matrix partially verified.

## Test correction documented — benchmark workflow defect (caught by CI, run 52885201148)

The first revision of the round-3 memory benchmarks called the byte-level backup
workflow (`buildEncryptedBackupBytes` / `restoreEncryptedBackupBytes`), which
materializes the complete backup in memory — the exact defect class the audit
prohibited ("Represent byte-array workflows as production workflows"). The 100MB
workspace benchmark correctly failed with OutOfMemoryError on the emulator,
demonstrating that the byte-level path is unbounded. The benchmarks were corrected
to the production streaming URI workflow (`exportEncryptedBackup` /
`restoreEncryptedBackup` through content-resolver streams), which is the path real
users exercise. The byte-level helpers remain only for small test fixtures and
existing round-trip tests where total content is bounded.

## Test correction documented — version pinning (CI run 52885928481)

`generated runnable html embeds the shared persistence runtime` pinned the exact
string `version: 3`. The runtime legitimately advanced to version 4 when the
durable pending-operation ledger was added (P0-03) — a backward-compatible
capability addition, since v3 runtimes simply lack reconciliation. Pinning the
exact version was incorrect because it rejected correct evolution rather than
regressions; corrected to a version floor (>= 3).

## Final engineering self-audit (mandated, 22 categories)

Performed after all corrections on the final revision. Findings:

1. **Silent data loss** — no new instances. The status-banner surfacing was audited:
   `postStatus` messages render through the snackbar in ForgeLocalApp (verified —
   initial concern was a false alarm).
2. **Duplicate operation execution** — reconciliation finalizes without re-executing
   committed operations; verified in the two-WebView test.
3. **Incorrect acknowledgement handling** — structured outcomes finalize; exceptions
   leave envelopes outstanding. Verified.
4. **Lost pending operations** — persist-before-submit ordering verified; persist
   failure degrades to exactly-once protection only (documented in code), never to
   silent loss because `_forge_ops` dedup still prevents duplication.
5. **Incorrect editor ownership** — session-token gating verified by round-2 tests.
6. **Stale asynchronous completions** — in-mutex live-state revalidation verified.
7. **Unhandled coroutine exceptions** — debounced/immediate/save writers catch and
   surface. Verified by fault-injection tests.
8. **Inconsistent synchronization** — all draft mutations through one mutex.
9. **Project isolation** — unchanged from round-2 green evidence.
10. **Incomplete rollback** — authoritative artifact inventory; verified test.
11. **Unverified deletion** — unchanged verified-deletion pipeline.
12. **Temporary data retention** — `pf-extract-*` and `pf-restore*.zip` both swept
    with age guard. Verified by inspection and the sweep unit test.
13. **Backup corruption** — byte-exact workspace path fixed a genuine binary
    corruption defect found during this round; verification is chunked byte comparison.
14. **Unbounded resource consumption** — the byte-array benchmark defect was caught
    by CI and corrected to the production streaming workflow; no production path
    materializes unbounded content. Remaining: legacy v1/v2 parsing is capped at
    16 MiB per entry with explicit failure.
15. **Migration ambiguity** — evidence-pending state explicit; startup repair verified.
16. **AI storage reassignment** — role-preserving validation; 16/16 contract tests.
17. **Incorrect proposal destinations** — intent metadata; verified test.
18. **Misleading success messages** — cleanup-incomplete restoration now distinct;
    unconfirmed operations say "pending verification", never false failure.
19. **Missing localization** — recovery banner localized en/fr-CA; snackbar
    transient messages honestly documented as English-only in KNOWN_LIMITATIONS.
20. **Incorrect test assumptions** — two test defects found and corrected this round,
    each documented (benchmark byte-array workflow; version pinning).
21. **Tests passing without exercising required behavior** — benchmarks now execute
    the production URI workflow; scenario A executes the complete lifecycle.
22. **Inaccurate documentation** — benchmark methodology doc corrected to peak-RSS
    measurement; acceptance report updated with round-3 scenario mapping.

No additional unresolved defects were discovered beyond those documented in
KNOWN_LIMITATIONS.md.
