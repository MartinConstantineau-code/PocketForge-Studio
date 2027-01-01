# Known limitations

Current status first. Historical round notes below are retained for traceability; where they conflict with the Round-10 status, the Round-10 status is authoritative.

1. **Row-count matrix coverage is benchmark-scoped, not exhaustive.** Emulator CI includes
   1,001/10,000/100,001-record scenarios and the round-10 memory benchmark covers export peaks at
   1,001, 10,000 and 100,001 records. This does not prove every row type, blob mix or
   schema shape; see the round-10 residual-risk report.
2. **Generated Flutter export persistence works but is unencrypted.** The exported sqflite
   layer is generated and CI-verified for CRUD/restart/multi-table behavior, but it uses
   plain SQLite rather than the Studio's encrypted SQLCipher store. Exported AI routing
   remains a stub; see EXPORT_PARITY.md.
3. **Incremental AI editing depends on model discipline.** Small on-device models may
   ignore the patch format; invalid output is rejected safely (source untouched), but
   large-document edits may simply fail more often with weaker models. Undo always works.
4. **Section splitting is heuristic HTML scanning**, not a full parser. Valid generated
   documents section correctly (tested to 100k chars); pathological hand-written HTML
   falls back to whole-document editing.
5. **PostgreSQL mode is a compatibility layer** over SQLite for learning/simple DDL,
   not a real PostgreSQL server. See POSTGRES_AND_SQL_DIALECTS.md.
6. **PQC/ZKP features are educational experiments** with non-standard parameters —
   not real post-quantum protection. Labeled "(Lab)".
7. **LoRA tuning is a word-weight experiment**, not neural fine-tuning.
8. **Records are excluded from structure-only backups** by design; complete-mode backups
   (current streaming format v3) are lossless. Legacy v1 backups restore rows without original ids/dates —
   honestly labeled at restore time.
9. **Rollback keeps 3 snapshots** per project; deeper history is per-file only.
10. **In the small embedded preview**, dense generated apps can overlap their bottom
    navigation; the full-screen layout is fine. Cosmetic.
11. **Accessibility and French localization are partial** — the infrastructure and key
    flows are covered, but not yet every string in the app.
12. **No release signing config in the repo** — release builds need the founder's
    local keystore. Debug builds are reproducible.

## Resolved in Phase 4

- ~~Editor cross-project contamination~~ — fixed (session isolation).
- ~~Backup restore losing blueprints~~ — fixed (direct restore + verification).
- ~~Read failures overwriting generated-app data~~ — fixed (explicit persistence states).
- ~~No pre-encryption database migration~~ — fixed (recoverable validated migration).

## Resolved in Phase 4.1

- ~~200-row backup truncation~~ — fixed (streaming exact export; v2 introduced completeness and v3 is the current encrypted streaming format).
- ~~Backup read failures producing empty-but-valid-looking backups~~ — fixed (loud abort).
- ~~Duplicate records on retry after lost acknowledgement~~ — fixed (exactly-once v3 operations).
- ~~Content-matching as duplicate proof~~ — removed for v3-capable runtimes.
- ~~Edits lost when navigating within the 800 ms debounce window~~ — fixed (synchronous flush).
- ~~Interrupted restores presenting partial projects~~ — fixed (durable journal + startup rollback).
- ~~AI validation missing constant-bound storage identifiers~~ — fixed (structured contract).
- ~~Plaintext migration backups retained forever~~ — fixed (7-day retention policy).

## Still open

- Full French translation of legacy screens (infrastructure complete, all new screens bilingual).
- Exported Flutter persistence is unencrypted SQLite by design; documented in EXPORT_PARITY.md.
- AI-edit undo stack is in-memory (file-history archive provides durable recovery).
- Package name/signing/privacy policy remain pre-release chores (see ROADMAP.md).

## Phase 4.1 final corrective round — updated limitations

- **Editor barrier scenario**: the exact mid-deletion suspension test described in the
  corrective audit is covered indirectly through production navigation/failure tests;
  direct deterministic suspension inside the deletion is not instrumented.
- **100 MB workspace benchmark**: scaled to 12 MB in CI (emulator constraints).
- **Legacy backup parsing**: v1/v2 restore parses entries file-by-file in memory;
  v3 pipelines are fully streamed.
- **Per-file workspace memory**: a single workspace file is read whole during restore;
  memory is bounded by the largest single file, not the whole workspace.
- **Ownership metadata across backup/restore**: restored workspace files are re-classified
  as user-authored because backup archives do not yet carry the ownership registry. No
  content is lost and preservation defaults become MORE conservative; a future format
  revision can carry ownership metadata to restore exact regeneration behavior.

## Targeted corrective round — remaining limitations (honest classification)

1. **Genuine process-kill recovery testing**: this older limitation is superseded for
   the covered save-operation and restoration boundaries. Host orchestration now
   force-stops the real application process and verifies recovery in a new process.
   Remaining limitation: emulator process death is not identical to every OEM kill path.
2. **Deterministic reordering of save completions**: the editor race tests use real
   timing with fault injection rather than controlled coroutine dispatchers — the
   ViewModel's use of viewModelScope/Main dispatcher makes full deterministic
   reordering impractical in instrumentation. Scenario coverage is real but
   scheduling is not barrier-controlled.
3. **Constrained-memory benchmark**: this older limitation is superseded in CI by a
   genuine 1,536MB-RAM emulator configuration. Remaining limitation: an emulator is
   still not a physical low-end device.
4. **Snackbar status messages** (postStatus) are English-only; the dedicated recovery
   banner and backup outcome strings are fully localized en/fr-CA. Full string
   extraction of transient status messages is roadmap work.
5. **Generated-app runtime strings**: the JS runtime messages inside generated apps
   are English-only (the studio UI is bilingual). Localizing generated output is
   roadmap work, documented rather than silently partial.
6. **Compose UI verification of the cleanup-pending banner**: the state wiring is
   unit-verified; pixel-level Compose instrumentation is not implemented.
7. **Proposal intent metadata does not survive backup/restore** as metadata —
   the `.generated-N` naming convention carries the same information across backups,
   so behavior is preserved; the metadata file itself is internal state.

## Round 4 (reliability closure) status updates

- Item 1 is now partially obsolete: 100,001-record and 100MB-workspace round trips
  execute in emulator CI with numerical measurements recorded to benchmark-results.csv
  (artifact). Constrained-memory execution runs on a genuine 1,536MB-RAM emulator
  configuration in the dedicated CI job.
- Genuine process termination recovery is verified by host orchestration
  (tools/process_death_test.sh): the application process is force-stopped between
  phases and the process identifier change is verified. See PROCESS_DEATH_RECOVERY.md.

## Remaining honest limitations after round 4

1. **Editor concurrency tests C/D of the audit matrix** (project-switch retrieval
   suspension, forced reverse-order completions) are covered by revalidation logic and
   real-timing fault injection but not by deterministic barrier placement at every
   suspension point — tests A, B, E use controlled barriers. PARTIALLY VERIFIED.
2. **WebView-level per-component dataset visibility** in the AI editing pipeline is
   verified at the validator+integration level (dataset-exchange rejection with three
   populated datasets) but not by pixel-level inspection of each rendered component.
3. **Compose UI recovery-state tests** cover the persistence-failure banner
   (appear/retry/discard) through the production save pipeline; the restore-result
   snackbar states are verified at state-composition level, not pixel level.
4. **Migration interruption matrix**: the durable state machine and resurrection guard
   are implemented and unit-covered; not every one of the 12+ state transitions has a
   dedicated interruption-injection test.
5. **Benchmarks**: interrupted-restoration resource usage is not separately measured;
   temp-disk watermark is logged but not asserted.
6. **Legacy v1/v2 backup parsing** remains in-memory with a 16MiB cap (format v3 streams).
7. **Generated-app runtime strings** (the offline apps users create) are English-only;
   the studio app itself is en/fr-CA for all recovery paths.


## Round-5 additions (2026-12-31)

### Performance matrix coverage (P1-04) — partial, honestly classified

Executed through the production streaming URI workflow with 25 ms peak heap/RSS sampling:

| Scenario | Standard emulator | Constrained emulator (1,536 MB) |
|---|---|---|
| 1,001 records | implemented (CI) | not executed |
| 10,000 records | implemented (CI) | not executed |
| 100,001 records | implemented (CI) | implemented (CI) |
| 100 MB workspace | implemented (CI) | not executed |
| Ten projects | implemented (CI) | not executed |
| Large binary content | covered inside 100 MB workspace fixture | not executed |
| Many small files | covered inside workspace fixtures | not executed |
| Legacy import | legacy-path tests exist, not benchmarked | not executed |
| Insufficient temporary storage | failure-injection coverage, not benchmarked | not executed |
| Interrupted restoration | fault-matrix coverage, not benchmarked | not executed |

Not implemented as standalone numerical benchmarks: separate large-binary and
many-small-files scenarios, legacy import benchmark, insufficient-storage and
interrupted-restoration duration measurements, per-phase preview/verification duration
columns in the CSV, temporary storage consumption and remaining-artifact numeric columns,
native memory as a separate column in the general workspace benchmark CSV (VmRSS includes
native allocations). The dedicated backup-memory CSV/JSON artifacts do report managed heap,
native heap and VmRSS separately. Device RAM of the emulator configuration is documented
in CI (2 GB standard / 1,536 MB constrained); the CSV carries heap limit, API level, ABI,
device model and revision. Nothing is fabricated.

### Process-death matrix coverage (P0-02)

Five checkpoints implemented of the nine-point matrix: before/after pending persistence,
before mutation, during transaction, after commit before acknowledgement. Not implemented
as suspension points: during acknowledgement handling, before finalization, during
reconciliation — these execute inside the JavaScript runtime rather than the engine, and
the harness suspends in native code; recovery at those boundaries is covered by the
reconciliation replay tests instead. Ledger pruning interruption is not checkpoint-instrumented.

### Editor concurrency (P0-03)

Implemented: file-list suspension (deterministic), superseded-completion revalidation.
Partially deterministic: reversed save completion ordering is structurally prevented by
the draft mutex (serialization verified, not barrier-driven); continuous-input-during-navigation
and process-death-during-draft-persistence are covered by real-timing fault injection,
not deterministic barriers.

### Migration failure matrix (P0-04)

The evidence hierarchy (intent → activation → completion, positive-evidence restoration)
is implemented; the 11-case interruption matrix is architecturally covered by the state
machine but not each case individually automated.


## Round 7 honest additions

- **Startup matrix coverage**: the four most critical startup sequences (interrupted
  activation completion, ambiguous halt, pre-activation unwind, fresh/intentional) are
  verified end-to-end through the real coordinator. The full 15-case permutation matrix
  is covered at helper level, not each through full startup — PARTIALLY VERIFIED.
- **during_acknowledgement_handling** drives the real JavaScript runtime in a WebView;
  the other eight checkpoints drive the production native sequence directly. All nine
  verify genuine process termination with independent pid evidence.
- **Benchmark scenarios**: seven scenarios measured (1k/10k/100k records, 100MB
  workspace, many-small-files, ten-project-recovery, binary-workspace-content). Legacy
  backup import, interrupted restoration and insufficient-storage measurements exist as
  correctness tests but are not yet benchmark-instrumented — PARTIALLY VERIFIED.
- **Recovery-required UX**: the halt prevents empty replacement and preserves material;
  the dedicated user-facing recovery screen (guided repair actions) remains future work.
  The current surface is the explicit startup exception, en/fr-CA messages for editor
  recovery paths.

## Round-9 honest additions

- **Candidate collision matrix partial**: corrupted, wrong-key, empty-schema and truncated
  live-database candidates are covered by automated regression tests. Obsolete-data,
  conflicting-migration-evidence and missing-expected-records candidate fixtures are not
  yet automated.
- **Concurrency matrix status superseded in Round 10**: simultaneous additions,
  update/toggle races, delete races, clear-completed races, mixed operations and
  identity/payload collisions are now covered by a 12-scenario two-WebView structural
  matrix verified in exact-head CI. Broader AI/proposal/save-failure chaos matrices
  remain partial.
- **AI-modified app export/restore leg**: mutations and close/reopen verification through
  genuinely modified application components are automated; the export/delete/restore/reopen
  leg specifically for AI-modified applications is not yet automated (covered for generic
  projects by scenario A tests).
- **Localized recovery UX**: automated two-locale UI verification through the production
  startup pathway is not yet implemented; the interface and resources exist and are
  exercised at unit level.
- **Renderer termination**: genuine renderer-process termination cannot be induced
  deterministically from instrumentation; the recovery logic is exercised through
  recreation stability tests.
- **Interruption-boundary status superseded in Round 10**: genuine host-orchestrated
  process death is now implemented and exact-head-CI-verified at seven restoration
  lifecycle boundaries. These are correctness/recovery boundaries, not measured
  performance benchmark scenarios.

## Round-10 honest additions

- **Mid-restoration process-death matrix implemented and CI-verified**: genuine
  host-orchestrated termination during backup restoration passed at seven interruption
  boundaries in exact-head emulator CI. Emulator process death remains representative
  rather than identical to every OEM power/thermal kill path.
- **Full regression matrix for legacy binary backups incomplete**: byte-exact round-trip is
  verified for an all-byte-values binary asset through the v2→v3 chain; misleading extensions,
  nested binary proposals, large binaries and multi-entry mixed matrices are not yet executed.
- **Migration backup-protection regression scenarios partially covered**: the production
  sequence (validate-checkpoint-stage-validate-replace) is implemented; the 11 enumerated
  regression scenarios are not all automated.
- **15-fixture database-identity matrix incomplete**: positive (matching provenance) and
  negative (unrelated single-table) fixtures are implemented; the remaining fixtures
  (truncated/wrong-key/multi-userdb variants) are partially covered by the round-9 matrix.
- **Concurrency matrix expanded and CI-verified**: structural racing mutations now have
  a 12-scenario two-WebView matrix with production reconciliation and final envelope
  settlement. AI/proposal/save-failure matrices remain partially implemented as classified
  in docs/PHASE_4_1_ROUND10_CORRECTIVE_REPORT.md.
- **Artifact download-and-validate implemented and CI-verified**: standard and constrained
  benchmark artifacts are independently revalidated after download, including memory CSV/JSON
  companions, exact revision binding, negative-control sensitivity and scaling checks.
- **Managed-memory measurement is an upper bound**: during-operation managed heap includes
  GC-timing artifacts; native heap and RSS are the primary bounded-streaming evidence.
  Both peak and post-GC values are reported rather than hidden.

## Round-11 residual limitations (honest, verified at writing)

- **Mid-replacement fault-injection matrix partial**: the survivor-generation crash-recovery
  contract is regression-tested for termination mid-replacement; failed-rename and
  metadata-persistence failure injection at each of the five enumerated interruption points
  is not implemented as dedicated fixtures.
- **Busy-checkpoint reproduction**: the active-reader test accepts either safe outcome
  (halt with backup intact, or verifiably complete migration) because SQLite's checkpoint
  semantics under in-process readers can legitimately complete — the audit requirement is
  consistency of the snapshot, which is what the test verifies in both branches.
- **en/fr-CA recovery UI**: verified at Compose-state level in both locales; end-to-end
  through full production startup with retry tap is not separately automated.
- **Multi-WebView concurrency**: two-instance overlapping operations verified with exactly-once
  evidence; three-or-more-instance completion is not implemented.
- **Identity matrix**: the full 8-case destruction-authorization matrix is partially fixtured
  (missing/corrupted provenance, unrelated-schema, positive validation); unexplained
  disappearance and conflicting-evidence combinations rely on the migration-state machine
  tests from earlier rounds.

