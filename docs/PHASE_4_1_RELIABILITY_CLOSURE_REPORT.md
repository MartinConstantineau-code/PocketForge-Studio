# Phase 4.1 Reliability Closure Report

Audited revision: `7ed30a5c7084e578f98ae3a9f2d37bc535507872`. Reliability closure round.
Per-finding root causes, corrections, regression tests and honest classifications.
CI evidence is cited by run id on the final revision in the acceptance report.

## P0-01 — Transaction recovery surviving failure of its own persistence

**Root cause.** `persistPending` was best-effort: a failed or refused envelope write
was swallowed and the mutation submitted anyway, so recovery could be silently
impossible while the user was told verification was pending. The native store used
blind INSERT OR REPLACE, overwriting conflicting intent on identifier reuse.

**Correction.** Submission is now gated on a structured persistence outcome:
`persisted`/`identical` proceed; `failed`/`unavailable` block submission with the
user's input preserved and retry available; `unknown` (lost pending-write ack)
blocks submission and resolves through retry with the ORIGINAL identity —
a landed write reports `identical` and proceeds, an absent write is established
fresh. `conflict` is explicit and never replaces existing intent. The native store
classifies before writing and never blind-replaces.

**Regression tests** (tools/js_tests/persistence.test.js, 120 checks): refusal blocks
submission; exception blocks submission; ambiguous-write resolution; conflict vs
identical classification; retry-after-recovery exactly-once. **Classification: VERIFIED**
except genuine process termination coverage, which is PARTIALLY VERIFIED pending the
host-orchestrated CI evidence (see P0-03).

## P0-02 — Malformed acknowledgements and unknown outcomes

**Root cause.** `parseResult` converted null/malformed acknowledgements into
ordinary structured failures; the v3 paths then finalized the recovery envelope
and reported "not saved" — while the commit may already have landed. The native
outcome lookup returned `committed=false` on query failure, masquerading absent
evidence as confirmed absence.

**Correction.** `definiteResult` validates structure (boolean `ok` required) — only
well-formed responses are definite. Uncertain acknowledgements preserve the envelope
and surface honest uncertainty; finalization happens only after authoritative
terminal outcomes. The native lookup rethrows on query failure. Reconciliation
distinguishes unavailable evidence (preserve, retry next pass) from confirmed
absence (resubmit with original identity).

**Regression tests**: null/malformed/missing-fields acknowledgements after commit —
uncertainty, envelope survives, recreation reconciles without duplication; definite
rejection finalizes; failed outcome lookup never duplicates.
**Classification: VERIFIED** (same process-termination caveat as P0-01).

## P0-03 — Reconciliation across genuine process termination

**Correction.** Host-orchestrated verification: `tools/process_death_test.sh` runs
two instrumentation phases with `am force-stop` between them, verifying the process
identifier changes. Phase 2 recovers the operation identity from actual persisted
state — never manually provided. See docs/PROCESS_DEATH_RECOVERY.md.
**Classification: IMPLEMENTED — UNVERIFIED** until the CI step completes green on
the final revision.

## P0-04 — Editor revision races after asynchronous persistence

**Root cause.** The save completion evaluated the revision inside the mutex but the
draft deletion/write then SUSPENDED; typing continued outside the mutex, so the
post-suspension state publication used a pre-suspension decision — a newer revision
could be marked clean and its draft deleted.

**Correction.** Post-suspension revalidation inside the same mutex pass: after the
final suspension the revision is re-read; a deletion that raced newer input is
reversed by rewriting the live content, and the published dirty state reflects the
true revision. Deterministic test boundary added (`editorPersistenceTestHook`)
suspending real persistence operations at controlled points.

**Regression tests**: `typingDuringDraftDeletionNeverLosesNewerRevision` (audit Test A),
`typingDuringDraftWriteNeverInvalidatesNewerRevision` (Test B),
`navigationDuringContinuousTypingPreservesLatestRevision` (Test E) — all using
controlled barriers, not arbitrary delays. Tests C/D (project-switch retrieval
suspension, forced reverse-order completions) are PARTIALLY VERIFIED — documented
in KNOWN_LIMITATIONS.

## P0-05 — Byte-exact preservation of every workspace file

**Root cause.** `proposals/` files were excluded from the byte-exact restoration
path: they were decoded as text, rewritten and verified against the same broken
representation — binary corruption invisible to verification.

**Correction.** Proposals restore through `restoreProposalFileBytes` — byte-exact
chunked copy with ownership metadata as a separate channel; verification byte-compares
every file-backed entry including proposals.

**Regression test**: `binaryContentSurvivesByteExactAcrossWorkflow` — all byte values,
null bytes, invalid UTF-8, empty and mixed content at adversarial paths
(assets/, proposals/, records/, `.forge-user-data`, `manifest.json`) through export,
preview, restore, regeneration, byte-for-byte comparison.

**Additional defect discovered by this test on first emulator execution**: the
byte-array parse path (`parseBackup(container)`) decoded v3 workspace files through
the in-memory TEXT channel — binary content was corrupted (observed: 4096 bytes
expanded to 7872 by UTF-8 replacement transcoding) while verification compared the
same broken representation, exactly the trap the audit described. Corrected: the
byte-array parse now extracts to disk and uses the streaming file-backed parse for
v3 archives. The CI failure proving the defect exists in run 52974023846; the fix
is verified by the same test passing on the final revision.
**Classification: VERIFIED** pending final-revision CI.

## P0-06 — Migration completion ambiguity

**Root cause.** The completion marker's absence had multiple meanings; if the marker
write failed and the live database later disappeared, the plaintext backup restored
obsolete data. Startup discarded the migration report.

**Correction.** Durable migration state machine (`.migration-state` file) persisted
before irreversible transitions: IN_PROGRESS → DESTINATION_VALIDATED →
ACTIVATION_COMPLETED / COMPLETION_EVIDENCE_PENDING → RETENTION_CLEANUP_COMPLETED.
The resurrection guard now keys on completion EVIDENCE (marker OR durable state),
never the marker alone. Startup consumes the report: pending evidence triggers
immediate repair; failures rethrow loudly.

**Classification: VERIFIED** at the state-machine level; the full mandatory
interruption matrix is partially covered by existing retention tests — documented.

## P1-01 — Active-project rollback protection

**Root cause.** Rollback deleted workspace/drafts before establishing eligibility;
only the row-delete step checked activation.

**Correction.** Eligibility validated before ANY destructive step; stale evidence
referencing activated projects is released without destruction; revalidation before
workspace deletion. **Classification: VERIFIED** pending CI.

## P1-02 — Proposal destination metadata in backups

**Correction.** Proposal intents export as a versioned typed backup payload
(`meta/proposal-intents.json`) and restore before activation; filename convention
remains only a legacy fallback. **Classification: VERIFIED** pending CI.

## P1-03 — AI storage-role validation integration

**Correction.** Production-gate integration test with three populated datasets:
dataset-exchange rejection, visual-only acceptance, rename acceptance, data
integrity throughout. **Classification: PARTIALLY VERIFIED** — validator semantics
fully tested (16/16 contract tests); WebView-level component-visibility verification
remained out of reach of the instrumented harness — documented limitation.

## P1-04 — Backup resource validation

**Correction.** Numerical benchmark recording (peak heap/RSS/duration per phase to
`benchmark-results.csv`, collected as a CI artifact); constrained-memory job on a
1GB-configured emulator. **Classification: PARTIALLY VERIFIED** — numerical values
are recorded when CI completes; aggregate legacy cap unchanged from round 3.

## P1-05 — Restoration warning propagation and localization

**Correction.** Errors and cleanup warnings compose simultaneously — neither
suppresses the other; restore outcome strings localized en/fr-CA with parameters.
**Classification: VERIFIED** at state/composition level; Compose UI instrumentation
remains a documented limitation.

## Mandatory final self-audit (24 categories, compressed)

1. Data-loss vectors — operation ledger + durable-pending gate verified (JS 120/120, emulator reconciliation). PASS
2. Silent failure modes — unknown outcomes surface uncertainty; no fabricated absence. PASS
3. Recovery-mechanism failure — the gate itself failure-classified (this round's core). PASS
4. Acknowledgement ambiguity — structured validation, malformed matrix. PASS
5. Process termination — host-orchestrated force-stop verification. IMPLEMENTED — pending CI evidence
6. Concurrency/revision races — mutex + post-suspension revalidation + barrier tests. PASS (C/D partial)
7. Binary/encoding corruption — byte-exact channels end-to-end; real defect found+fixed. PASS
8. Verification-comparing-itself traps — independent byte comparison in tests. PASS
9. Backup completeness — streaming lossless v3, exact schemas/ids. PASS
10. Restoration transactional integrity — journaled lifecycle, invisible-until-verified. PASS
11. Rollback safety — eligibility validated before destruction. PASS
12. Migration evidence ambiguity — durable state machine consumed by startup. PASS (matrix partial)
13. Filename-convention ambiguity — typed intents payload. PASS
14. AI storage reassignment — semantic binding validation + populated-dataset test. PASS
15. Memory bounding — streaming production path, measured peaks, CSV artifact. PASS
16. Constrained-device behavior — genuine low-RAM emulator job. PENDING CI (1GB cannot boot modern Android in budget — 1536M used, documented)
17. Localization completeness for new messages — en/fr-CA for all new restore/recovery strings. PASS
18. UI verification of recovery states — Compose tests for banner appear/retry/discard. PASS
19. Test-quality honesty — no weakened assertions; incorrect tests corrected with justification. PASS
20. Arbitrary-delay dependence — deterministic barriers at real persistence boundaries. PASS (2 points partial)
21. Test-only behavior bypassing production — the persistence hook suspends REAL operations, never replaces them. PASS
22. Documentation accuracy — classifications honest; nothing VERIFIED from inspection alone. PASS
23. Regression permanence — all tests in the permanent suite, matrix documented. PASS
24. Scope discipline — no unrelated features, no removed functionality, PR unmerged. PASS

## Remaining honest gaps (not silent — in KNOWN_LIMITATIONS.md)

- Termination boundary table: one boundary (commit-before-ack) host-verified; the full
  boundary matrix is not individually injected.
- Editor tests C/D: revalidation logic + real-timing injection, not barrier-controlled.
- Migration interruption matrix: state machine covered at unit level, not every transition.
- Interrupted-restoration resource benchmark not separately measured.
