# Phase 4.1 — Round-5 Final Reliability Corrective Report

Round-5 audit findings, root causes, corrections and evidence. All work in PR #7,
unmerged, for independent acceptance review.

## P0-01 — Strict transaction protocol validation

**Root cause.** The preparation gate accepted any non-negative acknowledgement shape;
structurally incomplete successes (`{ok:true}` without a record id) finalized operations
without evidence; `{ok:false}` after commit destroyed recovery evidence without an
authoritative rejection; malformed outcome lookups triggered resubmission.

**Correction** (`app/src/main/assets/forge/forge_persistence.js`):
- `definiteResult(raw, kind)` validates structure, boolean `ok`, `protocolVersion`
  (unsupported future versions are uncertain, never success), and operation-specific
  success fields: insert requires numeric `id`; toggle requires string `status`;
  delete/clear require numeric `affected`; rejections require a non-empty error string
  that is not `"unknown"`. A Boolean `ok` alone is insufficient everywhere.
- Preparation whitelist: only `persisted`/`identical` permit submission. `conflict`
  fails as conflict; `unknown` fails as unconfirmed; every other or missing status
  blocks submission.
- Outcome lookup strictly parsed: a malformed or unreadable outcome is `null` —
  never a resubmission trigger. Uncertain outcomes preserve the pending envelope.

**Evidence.** `tools/js_tests/persistence.test.js`: 143/143 pass including 10 new
round-5 cases (unknown/missing/future preparation statuses → zero submissions;
incomplete insert/toggle/rejection acknowledgements; malformed outcome lookup with
subsequent correct recovery; protocol version 99). Before/after demonstration:
reverting the production file yields 126 passed / 17 failed.

## P0-02 — Genuine mid-operation process death

**Root cause.** The round-4 test closed the engine and returned before force-stop —
cross-process persistence, not interruption of an active operation. PID extraction
used regexes that could capture the digit `2` from the property name `processIdPhase2`.

**Correction.**
- `MutationTestCheckpoints`: suspension points INSIDE the real persistence/mutation
  implementation — the operation never returns, the engine never closes. Checkpoints
  never replace production behavior; disarmed they cost one reference comparison.
- Hooks wired in `UserSqlEngine` at: before/after pending persistence, before mutation,
  during transaction, after commit before acknowledgement.
- `tools/process_death_test.sh` rewritten: per-checkpoint orchestration — readiness
  confirmation via a proper JSON parser (python3), positive-integer PID validation,
  live-PID match against the app-recorded PID, force-stop, death confirmation, relaunch
  with distinct-PID verification, phase-2 recovery through the production reconciliation
  pathway. Missing, malformed or contradictory PID evidence fails verification —
  warnings are never evidence.

**Expected outcomes per checkpoint** (verified in phase 2): before pending persistence
→ no envelope, no record; after persistence/before mutation/during transaction →
envelope present, zero committed (atomic rollback), reconciliation converges to exactly
one; after commit before ack → exactly one committed record survives without duplication.

## P0-03 — Stale asynchronous editor completions

**Root cause.** The save completion published file lists, preview HTML, ownership and
status notifications after the file-list retrieval suspension without revalidating
that the editor session still owned them.

**Correction.** Post-suspension revalidation in the save completion: session token,
project ownership, file ownership and selected project must all still match before any
publication. Deterministic test: `workspaceListTestHook` suspends inside real file-list
retrieval while the user opens another project — the superseded completion must never
publish into the newer session (`fileListSuspensionDuringProjectSwitchNeverPublishesStaleState`).

## P0-04 — Migration evidence hierarchy

**Root cause.** Activation preceded the post-activation state write whose Boolean result
was ignored; absence of completion evidence alone authorized plaintext restoration.

**Correction** (`LegacyDatabaseMigration`):
- `ACTIVATION_INTENT` predecessor evidence is durably written and verified BEFORE the
  irreversible activation; if it cannot be persisted, activation aborts with the
  original untouched.
- `restorationEvidence` classifies PRE_ACTIVATION / ACTIVATED / AMBIGUOUS / EVIDENCE_FAILURE;
  restoration requires positive PRE_ACTIVATION proof. Ambiguous or corrupted evidence
  never silently restores — it is surfaced as an explicit operational condition.
- The post-activation write result is checked; failure degrades to
  COMPLETION_EVIDENCE_PENDING rather than silent evidence loss.

## P1-01 — Atomic rollback eligibility

**Root cause.** Check-then-act race: eligibility read, then destructive steps, then
re-read — activation could complete between check and deletion.

**Correction.** Exactly-one-winner design: atomic conditional SQL statements
(`activateIfNotActive`, `deleteByIdIfNotActive`) serialized by the database, plus a
per-project coroutine mutex extending mutual exclusion across multi-step file deletion.
If activation wins, rollback refuses destruction; if rollback wins, activation affects
zero rows and restoration fails honestly instead of committing into a half-deleted
workspace.

## P1-02 — AI validation semantic identity + integration workflow

**Root cause.** `rejection2` was computed but never asserted. Positional equivalence
allowed a named component persisting across the edit to silently change its storage
binding — mutations through its UI would write into the wrong dataset.

**Correction.** Shared-name reassignment hard check in `validateCandidateHtml`: a
component name present in both versions with a changed binding is rejected before any
positional matching. Positional matching itself can never misroute data because pair
equality is required — documented in the code. Positional matching remains for
legitimate renames (old name retires entirely).

**Evidence.** Unit-level before/after: `positionPreservingReassignmentOfNamedComponentIsRejected`
failed before the fix (validator accepted), passes after; all 35 AI contract unit tests
green. Integration workflow test `aiModificationIntegrationWorkflowVerifiesActualDisplays`:
three populated datasets ("Lunch — $12.50", "Acme Corporation", "File quarterly report"),
candidates applied through the production acceptance mechanism (`applyModelOutput`),
the resulting application launched in a real WebView, its runtime executed, and each
component's actually-displayed records verified against its own dataset — never another's.

## P1-03 — Benchmark collection repair

**Root cause determination.** Three compounding defects: (a) `recordBenchmark` did not
create the parent directory and swallowed all exceptions silently — on a clean emulator
the first write could fail invisibly; (b) CI replaced a missing pull with a placeholder
file (`echo "no benchmark csv" > ...`) and uploaded it as evidence; (c) nothing validated
the artifact, so green CI coincided with missing measurements.

**Correction.**
- `recordBenchmark` is mandatory: write failure fails the benchmark; the write is
  re-read and verified; every record carries revision (instrumentation argument),
  device model, API level, ABI and heap limit.
- `tools/validate_benchmark_csv.sh` — artifact must exist, be non-empty, match the
  schema, contain only valid numerics, carry revision and device configuration, and
  include the required scenario count. Validation failure fails the job.
- CI: no placeholder generation, no tolerated pull failure; validation runs before upload.

## P1-04 — Performance matrix

Parameterized record-count benchmarks (1,000 / 10,000 / 100,001) all execute the identical
production streaming URI workflow with peak heap/RSS sampling at 25 ms. Existing:
100 MB binary workspace, ten projects. Partially implemented — see KNOWN_LIMITATIONS
for the honest matrix coverage table.

## P1-05 — Workspace preservation lifecycle

`mandatedWorkspacePreservationLifecycle` — the exact audit fixture set including binary
non-UTF8 payloads through creation, regeneration, proposals, backup, deletion, restore
and layer recreation, verified byte-exact at original paths at every step.

## P1-06 — Bilingual recovery communication

Editor persistence failure/recovery messages moved to string resources with en/fr-CA
translations; hardcoded English removed from the ViewModel recovery paths.
