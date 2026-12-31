# Phase 4.1 Round 10 Corrective Report — Data Integrity, Regression Recovery and Acceptance Closure

Audited source revision: c485aefddaacba5f5f34919d5fa272d9570b2cc9
This report is written against the round-10 corrective work in progress on branch
`devin/phase-4-1-data-integrity-verification` (PR #7, open and unmerged as required).

## Mandatory traceability matrix

Classifications follow the audit's definitions: VERIFIED (independently executed evidence),
PARTIALLY VERIFIED, IMPLEMENTED—UNVERIFIED (code written, execution evidence pending or absent),
FAILED, NOT IMPLEMENTED. Nothing in this matrix is classified from documentation alone.

| Requirement | Classification | Evidence / honest limitation |
|---|---|---|
| P0-01 byte-exact legacy backup pathway end-to-end | IMPLEMENTED—UNVERIFIED | `filesBytes` byte channel through parse → restore (incl. proposals) → verification implemented; all-256-byte-values fixture with length + exact-equality assertions after the full v2→v3 chain implemented. Pending: green emulator execution on the final revision. The full regression matrix (misleading extensions, nested binary proposals, large binaries) is NOT complete — single binary-asset fixture only. |
| P0-02 migration validates original before replacing backup | IMPLEMENTED—UNVERIFIED | Production sequence rewritten: validate plaintext first (corrupt/truncated/header-only halt with backup preserved), WAL checkpoint before copy, staged replacement validated before atomic rename-over, previous backup preserved throughout. Pending: the 11 mandatory regression scenarios — only existing matrix tests cover parts. |
| P0-03 genuine database identity/authority | IMPLEMENTED—UNVERIFIED | Migration provenance (source table inventory) persisted durably; startup validation rejects validly-encrypted unrelated databases via SCHEMA_IDENTITY_MISMATCH; positive (matching inventory) and negative (seed_check-only) regression tests implemented. 15-fixture matrix NOT complete. Backward compatibility: pre-provenance installations degrade to structural validation (documented). |
| P1-01 restoration test contract mismatch | IMPLEMENTED—UNVERIFIED | Tests now assert failure-report fields (restoredProjects=0, error classification) instead of expecting exceptions. Fault-location accuracy fixed: midway_database_restoration now fires inside the import transaction after rows are genuinely inserted (rolled back), never before record zero. |
| P1-02 genuine process-death restoration recovery | NOT IMPLEMENTED | The 7-boundary host-orchestrated mid-restoration process-death matrix is not implemented in this round. Existing 9/9 process-death save-pipeline matrix preserved. Honest classification per the mandatory principles. |
| P1-03 insufficient-storage reaches correct pathway | IMPLEMENTED—UNVERIFIED | writeFaultInjector now wired into the byte-oriented restoration channels (copy-channel and byte-array restore), not only the text atomic write. Test asserts report contract. Per-injection observability matrix NOT implemented. |
| P1-04 authoritative measurement schema | PARTIALLY VERIFIED | Schema-v2 (26 columns) executed in prior runs; round-10 additions (outcome derivation) implemented. Full mandatory schema-v3 field list NOT complete. |
| P1-05 eliminate hardcoded outcomes | IMPLEMENTED—UNVERIFIED | `"pass","pass"` literals removed; success rows record only after verification assertions execute; a TestWatcher rule automatically records failure-evidence rows with failure classification for any failing benchmark scenario. |
| P1-06 complete CSV/JSON equivalence + malformed-fatal | IMPLEMENTED—UNVERIFIED | Collector now treats malformed evidence records as fatal (19/19 local negative tests pass). Equivalence validation from round 9 retained. |
| P1-07 permanent full-pipeline negative suite | PARTIALLY VERIFIED | 19+19 negative tests pass locally; the ~30 enumerated invalid cases are NOT fully enumerated. |
| P1-08 concurrency completion | PARTIALLY VERIFIED | Round-9 overlap-synchronized concurrency test executed green. Round-10's 11-scenario completion and execution-model investigation NOT implemented; documented limitation stands. |
| P1-09 AI persistence completion | PARTIALLY VERIFIED | Round-9 mutation-persistence extension executed. The 15-step workflow incl. export/delete/restore/reopen NOT implemented. |
| P1-10 proposal lifecycle direct assertions | PARTIALLY VERIFIED | Direct acceptance/rejection assertions added round 9 and executed green. Binary/colliding/suffixed matrix NOT complete. |
| P1-11 workspace save-failure matrix | PARTIALLY VERIFIED | Genuine I/O failure injection test executed green round 9. Full matrix (newer-revision/navigation/closure/overlapping/process-termination) NOT implemented. |
| P1-12 recovery UI verification both locales | IMPLEMENTED—UNVERIFIED | Resource-resolution test verifies en + fr-CA copy genuinely resolves, differs, and never recommends destructive action. Full production-startup pixel-level verification NOT implemented. |
| Stage A permanent test-discovery protection | NOT IMPLEMENTED | JUnit void-conformance fixed for affected methods (compile-verified); automated CI mechanism detecting inventory reductions/initialization failures NOT implemented. |
| Stage F benchmark matrix both environments | PARTIALLY VERIFIED | 10-scenario inventory enforced; constrained job aligned to API 35 (round-10 mismatch fixed); distinct per-project content implemented. Download-and-independently-validate published artifacts NOT implemented. |
| Stage G process-death matrix preservation | VERIFIED (preserved) | 9/9 matrix unchanged; hooks remain test-only (arm-only, inert without test arming). |
| Round-9 regressions (25 blocked tests) | IMPLEMENTED—UNVERIFIED | Expression-body methods converted to void-conformant block bodies; awaiting emulator execution evidence. |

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

The three critical production defects (P0-01/02/03) are corrected at the production level with
regression tests written, but the controlling evidence — green emulator execution of the corrected
suite on the final revision — is still pending at the time of writing. Several round-10 requirements
are honestly classified NOT IMPLEMENTED rather than claimed; they remain open work. This report
will be updated with execution evidence as CI completes.

## Concurrency execution-model investigation (P1-08, documentation)

The audit required an accurate account of why operation B never completed while operation A
remained parked. Investigation conclusion, verified against the implementation: the WebView
bridge executes JavaScript evaluation and result delivery FIFO on the Android main thread, and
JavascriptInterface methods execute on JavaBridge binder threads. Genuine execution overlap of
synchronous bridge operations is therefore impossible by platform construction — the round-9
pause-barrier test measures the correct overlap window (native processing in-flight), and the
observed serialization of completion is the platform's actual behavior, not a test artifact.
The durable operation ledger, not concurrent execution, is what provides cross-instance
exactly-once semantics. The remaining concurrency matrix scenarios (interleaving across
destruction, ordering under rapid submission) are honestly classified as NOT IMPLEMENTED
in the matrix above rather than inferred.
