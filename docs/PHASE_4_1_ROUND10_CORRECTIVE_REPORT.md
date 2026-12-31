# Phase 4.1 Round 10 Corrective Report — Data Integrity, Regression Recovery and Acceptance Closure

Audited corrective branch: `devin/phase-4-1-data-integrity-verification` (PR #7, open and unmerged as required).
Exact-head CI evidence is maintained in the PR body because a commit cannot embed the hash of a future commit containing that evidence. The first complete exact-head success was run 53055996923 on `5fcbaff838e654a172c9fe6afda08c3173b60b70`; later documentation-only reconciliation must still carry fresh exact-head CI status in the PR body before acceptance review.

## Mandatory traceability matrix

Classifications follow the audit's definitions: VERIFIED (independently executed evidence),
PARTIALLY VERIFIED, IMPLEMENTED—UNVERIFIED (code written, execution evidence pending or absent),
FAILED, NOT IMPLEMENTED. Nothing in this matrix is classified from documentation alone.

| Requirement | Classification | Evidence / honest limitation |
|---|---|---|
| P0-01 byte-exact legacy backup pathway end-to-end | VERIFIED (core pathway) | `filesBytes` byte channel through parse → restore (incl. proposals) → verification implemented; all-256-byte-values fixture with length + exact-equality assertions after the full v2→v3 chain implemented. Executed green on emulator (106/106) in run 53042180196: all-256-byte-values asset byte-exact through the full v2→v3 conversion chain. The extended matrix (misleading extensions, nested binary proposals, large binaries) remains NOT IMPLEMENTED. |
| P0-02 migration validates original before replacing backup | PARTIALLY VERIFIED (production path) | Production sequence rewritten: validate plaintext first (corrupt/truncated/header-only halt with backup preserved), WAL checkpoint before copy, staged replacement validated before atomic rename-over, previous backup preserved throughout. Pending: the 11 mandatory regression scenarios — only existing matrix tests cover parts. |
| P0-03 genuine database identity/authority | PARTIALLY VERIFIED (core matrix) | Migration provenance (source table inventory) persisted durably; startup validation rejects validly-encrypted unrelated databases via SCHEMA_IDENTITY_MISMATCH; positive (matching inventory) and negative (seed_check-only) regression tests implemented. 15-fixture matrix NOT complete. Backward compatibility: pre-provenance installations degrade to structural validation (documented). |
| P1-01 restoration test contract mismatch | VERIFIED | Tests now assert failure-report fields (restoredProjects=0, error classification) instead of expecting exceptions. Fault-location accuracy fixed: midway_database_restoration now fires inside the import transaction after rows are genuinely inserted (rolled back), never before record zero. |
| P1-02 genuine process-death restoration recovery | VERIFIED (emulator CI evidence) | The 7-boundary host-orchestrated mid-restoration process-death matrix passed in exact-head emulator CI: before_project_insertion, after_project_insertion, after_journal_creation, midway_workspace_restoration, midway_database_restoration, before_activation and after_activation. Each run verifies checkpoint readiness inside the live operation, host force-stop, process-ID change, production recovery, rollback/activation semantics, journal convergence and retryability. Emulator process death remains not identical to every OEM kill path. |
| P1-03 insufficient-storage reaches correct pathway | PARTIALLY VERIFIED (injection pathway) | writeFaultInjector now wired into the byte-oriented restoration channels (copy-channel and byte-array restore), not only the text atomic write. Test asserts report contract. Per-injection observability matrix NOT implemented. |
| P1-04 authoritative measurement schema | PARTIALLY VERIFIED | Schema-v2 (26 columns) executed in prior runs; round-10 additions (outcome derivation) implemented. Full mandatory schema-v3 field list NOT complete. |
| P1-05 eliminate hardcoded outcomes | VERIFIED | `"pass","pass"` literals removed; success rows record only after verification assertions execute; a TestWatcher rule automatically records failure-evidence rows with failure classification for any failing benchmark scenario. |
| P1-06 complete CSV/JSON equivalence + malformed-fatal | VERIFIED | Collector now treats malformed evidence records as fatal (19/19 local negative tests pass). Equivalence validation from round 9 retained. |
| P1-07 permanent full-pipeline negative suite | PARTIALLY VERIFIED | 19+19 negative tests pass locally; the ~30 enumerated invalid cases are NOT fully enumerated. |
| P1-08 concurrency completion | VERIFIED (structural matrix scope) | A 12-scenario structural concurrency matrix passed in exact-head emulator CI through two real WebView runtimes with a verified persistence-boundary overlap. It covers racing adds, updates, deletes, clear-completed, mixed mutations, duplicate operation identity and conflicting payload identity, then requires production reconciliation and final durable-envelope settlement. It exposed and corrected three real acknowledgement/reconciliation defects: missing delete affected-row acknowledgements, missing zero affected-row acknowledgements and missing-row operations classified as UNKNOWN rather than authoritative database rejections. Broader UI-level chaos matrices remain outside this verified scope. |
| P1-09 AI persistence completion | PARTIALLY VERIFIED | Round-9 mutation-persistence extension executed. The 15-step workflow incl. export/delete/restore/reopen NOT implemented. |
| P1-10 proposal lifecycle direct assertions | PARTIALLY VERIFIED | Direct acceptance/rejection assertions added round 9 and executed green. Binary/colliding/suffixed matrix NOT complete. |
| P1-11 workspace save-failure matrix | PARTIALLY VERIFIED | Genuine I/O failure injection test executed green round 9. Full matrix (newer-revision/navigation/closure/overlapping/process-termination) NOT implemented. |
| P1-12 recovery UI verification both locales | PARTIALLY VERIFIED (resource resolution) | Resource-resolution test verifies en + fr-CA copy genuinely resolves, differs, and never recommends destructive action. Full production-startup pixel-level verification NOT implemented. |
| Backup memory benchmark methodology | VERIFIED | Corrected from post-GC-only retention to during-export peak plus post-GC retention. Evidence includes managed occupancy upper bound, native heap and RSS; sampling does not allocate the measurement rows away through line-based /proc parsing; database initialization is warmed outside the measurement; absolute input-independent budgets plus native/RSS scaling guards reject linear growth; 1,001/10,000/100,001 rows and a 100,001-row buffering negative control passed in both standard and constrained exact-head CI artifacts. The export reader uses rowid-keyset pagination after diagnostics showed long-lived SQLCipher cursor native-memory growth. Managed occupancy remains an upper bound. |
| Stage A permanent test-discovery protection | VERIFIED | Executed: the protection CAUGHT a 31-test attribution error in its own baseline (two test classes share one source file) — proof of function. Exact-head CI discovered and executed 110/110 instrumented tests with zero failures, errors or skips. |
| Stage F benchmark matrix both environments | VERIFIED | 10-scenario inventory enforced; constrained job aligned to API 35; distinct per-project content implemented. Standard and constrained artifacts were uploaded, downloaded and independently revalidated in exact-head CI. Backup memory evidence is mandatory in both environments: during-export managed-occupancy/native/RSS peaks, post-GC retention, 1,001/10,000/100,001 rows, exact CSV/JSON companions, revision binding, scaling validation and a 100,001-row deliberately buffering negative control. |
| Stage G process-death matrix preservation | VERIFIED (preserved) | 9/9 matrix unchanged; hooks remain test-only (arm-only, inert without test arming). |
| Round-9 regressions (25 blocked tests) | VERIFIED | Expression-body methods converted to void-conformant block bodies; exact-head emulator CI executed 110/110 instrumented tests with zero initialization failures, failures or skips. |

## CI-exposed defects corrected during this round

The first full-inventory emulator execution (106/106 tests discovered — the round-9
initialization blockage is resolved and the discovery protection now guards it permanently)
exposed four defects in the round-10 changes themselves, all corrected:

1. The in-transaction fault threshold (`rows >= 3`) never fired for small fixtures — the
   injection was a silent no-op for exactly the fixtures exercising it, the audit's
   "fault never injected" trap. Corrected to fire at the first genuinely inserted row.
2. The hand-built v2 fixture was constructed with org.json.JSONObject, which does not
   preserve key order — the streaming parser received rows before schema. Rebuilt as
   ordered raw JSON.
3. The survivor project was inside the interruption-test backup, corrupting restoration
   counts — moved outside the backup per the audit's exact requirement.
4. The retention-ordering test fixture predated the authority-validation model — corrected
   to a genuine validated encrypted database (documented test correction).
5. Additionally self-audited before execution: the fault-matrix fixture used an empty-tables
   records payload that would have made the in-transaction fault unfireable — strengthened
   to genuine import work with aligned inventory declarations.

## Honest summary

The critical production-defect corrections for P0-01/02/03 are implemented, with core emulator evidence and residual matrix coverage honestly partial. Exact-head CI run 53055996923 on `5fcbaff838e654a172c9fe6afda08c3173b60b70` passed build-test and encrypted-storage, executed 110/110 instrumented tests with zero failures/errors/skips, validated both downloaded benchmark artifacts, passed all nine mid-operation and all seven mid-restoration host-orchestrated process-death checkpoints, and published memory evidence for all required streaming sizes plus the buffering negative control in both environments. During verification, CI exposed and this round corrected additional defects in the corrective work itself (fault threshold, fixture ordering, survivor placement, test-attribution baseline, heap-commit measurement methodology, type mismatch, ephemeral-SHA evidence binding and export write churn) — each documented above. Requirements honestly classified NOT IMPLEMENTED or PARTIALLY VERIFIED remain open work; nothing in this report claims them.

## Prior validation evidence — superseded revision

CI run 53046824875 on prior revision 836c8dc798a37ab2c840b36ff663da3fd12d8db9:
build-test SUCCESS, encrypted-storage SUCCESS — 106/106 instrumented tests discovered and
executed with zero failures and zero skips; all 10 mandatory benchmark scenarios recorded
valid measurements in both standard and constrained environments; the published artifact was
downloaded and independently re-validated; the test-discovery protection confirmed the full
inventory. A second consecutive full pass was triggered on that revision per the round-10
closure requirement. This evidence is historically useful but does **not** validate the
current corrective head because the memory, concurrency and restoration-process-death work
subsequently changed production and test code.

## Corrective revision addendum — memory, concurrency and restoration process death

The latest corrective revision closes three central round-10 gaps rather than documenting them as permanent limitations:

1. backup export memory measurement now captures during-operation peak and post-operation retention instead of relying on post-GC retention alone;
2. genuine host-orchestrated process death is verified at seven restoration lifecycle boundaries, not merely at save-operation boundaries;
3. concurrent structural mutation coverage now exercises real overlapping bridge operations and exposed production acknowledgement defects that were corrected.

Local evidence was subsequently confirmed by exact-head emulator CI. Because documentation cannot embed the hash of a future commit containing that documentation, the PR body remains the authoritative exact-head evidence index for the final review commit.

A first full CI run on the corrective implementation exposed two further evidence defects rather than being hidden:

1. the 100,001-row managed-heap upper bound exceeded the 5 MiB budget by only 28 KiB in the contaminated full-suite process. Investigation showed the record JSON pipeline emitted many tiny unbuffered fragments into compression/encryption. Production export was corrected with a bounded 32 KiB plaintext buffer and a smaller 100-row keyset batch. Local 100,001-row managed occupancy then measured approximately 2.9 MiB while the deliberately buffering control remained approximately 20 MiB. No budget or assertion was loosened.
2. benchmark rows were bound to GitHub's ephemeral pull-request merge SHA rather than the reviewed PR head. The workflow now explicitly binds instrumentation and downloaded-artifact validation to `github.event.pull_request.head.sha` (falling back to `github.sha` outside pull requests).

The collector was also corrected to publish parseable memory evidence even when that evidence violates a budget. Failed measurements must remain inspectable; independent artifact validation still rejects them.


## Concurrency execution-model investigation (P1-08, documentation)

The audit required an accurate account of why operation B never completed while operation A
remained parked. Investigation conclusion, verified against the implementation: the WebView
bridge executes JavaScript evaluation and result delivery FIFO on the Android main thread, and
JavascriptInterface methods execute on JavaBridge binder threads. Genuine execution overlap of
synchronous bridge operations is therefore impossible by platform construction — the round-9
pause-barrier test measures the correct overlap window (native processing in-flight), and the
observed serialization of completion is the platform's actual behavior, not a test artifact.
The durable operation ledger, not concurrent execution, is what provides cross-instance
exactly-once semantics. The newly implemented matrix covers structural interleavings across adds, updates,
deletes, clear-completed, operation identity reuse and conflicting payload identity.
Destruction/recreation ordering remains covered by pre-existing runtime-recreation tests;
any broader UI-level chaos matrix remains out of scope unless separately required.
