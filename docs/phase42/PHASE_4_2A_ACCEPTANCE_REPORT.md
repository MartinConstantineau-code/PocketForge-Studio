# Phase 4.2A acceptance report — architecture foundations and CI

**Status:** corrective implementation draft for independent review. Phase 4.2A is **not accepted** by this document. The pull request must remain unmerged until explicitly approved.

## Scope implemented

| Requirement | 4.2A result | Evidence location |
|---|---|---|
| Preserve accepted Phase 4.1 baseline | recorded merge/reviewed-head SHAs and exact CI run | `docs/phase42/PHASE_4_1_ACCEPTANCE_RECORD.md` |
| Technology ownership | explicit matrix, documented/anchored monorepo layout and executable positive/negative boundary checks including semantic-duplication rejection | `docs/phase42/TECHNOLOGY_OWNERSHIP.md`, `docs/phase42/MONOREPO_LAYOUT.md`, `tools/check_architecture.py`, `tools/test_check_architecture_negative.py` |
| Frozen Revision 3 baseline and documentation consistency | authoritative final plan/ADR/index embedded as a frozen baseline, current acceptance separated, consistency positive/negative checks | `docs/phase42/revision-3`, `tools/check_documentation_consistency.py`, `tools/test_documentation_consistency_negative.py` |
| ADR implementation status | approved ADR baseline mapped to implemented/deferred 4.2A evidence | `docs/phase42/ADR_4_2A_IMPLEMENTATION.md` |
| Minimal Rust core | dependency-minimal project validation, typed schema errors and resource-admission contracts | `core/pocketforge_core` |
| Experimental Flutter shell | separate shell, production Compose app untouched | `apps/studio_flutter` |
| flutter_rust_bridge | generated bindings, typed validation/errors, scheduler decision, deterministic operation lifecycle, cancellation, timeout, cleanup and nonblocking asynchronous proof | `apps/studio_flutter/lib/src/rust`, `apps/studio_flutter/rust/src/operation_registry.rs`, `integration_test/simple_test.dart` |
| Pigeon | generated typed Android capability bridge plus bounded operation lifecycle, expiration, cleanup and engine shutdown | `apps/studio_flutter/pigeons`, generated `.g.` files, `AndroidOperationRegistry.kt` |
| Android/Linux/Windows/Web CI foundations | exact-head workflow jobs for architecture, Linux runtime, Android emulator runtime, Windows runtime smoke and web runtime smoke | `.github/workflows/android-ci.yml` |
| Dependency provenance/lockfiles/SBOM | Gradle/Cargo/pub/npm lockfiles plus deterministic expanded SBOM generator | `docs/phase42/DEPENDENCY_PROVENANCE.md`, `tools/generate_sbom.py` |
| Reproducible-build verification | bit-for-bit rebuild check for Rust core, TypeScript devtools and Android debug artifact; broader artifact claims remain limited | `tools/verify_reproducible_builds.py` |
| Revision-bound evidence validation | strict exact-SHA/schema/device/build/repetition validation for performance evidence and downloaded artifacts, plus registered new-capability procedure and mandatory/optional gate matrix | `tools/check_performance_regression.py`, `tools/check_workflow_performance_regression.py`, `tools/devtools/src/validate-evidence.ts`, `docs/phase42/PERFORMANCE_BASELINE.md` |
| S0 containment | threat model, Linux disposable bubblewrap harness, resource limits, negative denial tests, explicit skip/fail/verified states and offline network probe | `research/s0`, `docs/phase42/S0_THREAT_MODEL.md`, `tools/s0_containment.py` |
| Production WebView hooks | production bridge no longer exposes `testCheckpointHit`; instrumentation-only subclass preserves process-death tests; assembled release DEX verified | `OfflineAppRuntimeWebView.kt`, `ProcessDeathTest.kt`, `tools/verify_release_js_interface.py` |
| Performance baseline | accepted emulator baseline revalidated under protocol v2; startup/workflow regression validation integrated into CI | `docs/phase42/performance/baseline-android.json`, `docs/phase42/PERFORMANCE_BASELINE.md` |
| Corrective review mapping | every independent finding mapped to implementation, evidence and residual limitations | `docs/phase42/PHASE_4_2A_AUDIT_CORRECTIVE_REPORT.md` |
| Residual risks | explicit register of open/partially mitigated limitations | `docs/phase42/PHASE_4_2A_RESIDUAL_RISKS.md` |
| Phase 4.1 preservation | production Kotlin/SQLCipher persistence, recovery tests and Compose UI not migrated or replaced | no production cutover in diff |

## Final Revision 3 acceptance-gate mapping

| Final 4.2A gate | Status | Evidence / honest limit |
|---|---|---|
| exact base SHA and Phase 4.1 merge SHA recorded | implemented | `PHASE_4_1_ACCEPTANCE_RECORD.md` |
| no user-facing behavior change | runtime-preserved | production Compose/persistence behavior preserved; backup internals are faster/lower-memory but format-compatible |
| dependency checks reject forbidden UI imports/direct persistence or privileged calls; semantic duplication controlled | runtime-verified negative controls | static boundary heuristics, not future multi-language parity proof |
| release APK contains no production test checkpoint bridge hook | runtime-verified | assembled release APK DEX inspection |
| FRB/Pigeon proof executed with typed round trips, bounded lifetimes, cancellation, errors, ordering and UI responsiveness | runtime-verified on Android/Linux/Windows shell probes | not production scheduler/capability authority; direct panic fault injection is verified at the Android Flutter/FRB boundary, while Linux panic-unwind assurance remains partial |
| Web proof includes COOP/COEP/WASM evidence or explicit unsupported status | partially verified | real cross-origin-isolated Rust/WASM validation smoke; full Web lifecycle/persistence not claimed |
| dependency inventory pinned or documented exceptions | partially verified | lockfiles/SBOM/provenance implemented; license/vulnerability compliance automation remains open |
| reproducible-build harness proves selected artifact or records nondeterminism | partially verified | same-environment bit-for-bit Rust/TypeScript/Android debug artifact evidence; cross-machine/signed-release claims unresolved |
| offline network-isolation harness distinguishes predeclared from unexpected use | partially verified | policy-aware real namespace connectivity probe with empty egress policy; not an application firewall or Android monitor |
| no mandatory Node.js service, Go service or cloud dependency | verified | TypeScript tooling is build/verification tooling only; Go absent |
| S0 negative tests deny file/network access and terminate workloads; evidence schema/thresholds registered | runtime-verified with explicit unsupported boundary | process-count/fork-bomb containment remains unsupported |

## Verification evidence summary

Local corrective-pass evidence before the final push:

- Rust bridge tests: passed with `--locked` after deterministic registry correction.
- Flutter static analysis: no issues.
- Linux integration: 7/7 passed, including malformed inputs, typed errors, duplicate IDs, pre/in-flight/repeated cancellation, concurrent operations, active-capacity bounds, timeout, cleanup, UI responsiveness, poisoned-registry containment evidence and sync/async overhead diagnostics. The direct Linux panic probe is explicitly skipped because that harness terminates during native Rust panic unwinding.
- Android API 35 emulator integration: 7/7 passed, including the same FRB lifecycle coverage plus Pigeon capability lookup, typed unsupported-capability errors and cancellation.
- Android operation-registry JVM tests: passed, including completion/cleanup, expiration, bounded retention, shutdown, malformed IDs, concurrent duplicate starts, repeated operations and registry recreation.
- S0 containment: all eight positive/negative checks verified locally for workspace write, filesystem denial, network denial, memory limit, file-size limit, CPU limit, timeout termination and cleanup.
- Architecture controls: positive check passed; negative controls rejected forbidden dependencies, production hook reintroduction, missing lifecycle bindings, missing containment artifacts, missing offline policy, direct platform-channel use and semantic domain duplication. Documentation consistency positive/negative controls passed for final baseline sections, ADR coverage, acceptance-state staleness, broken links and benchmark registration requirements. Offline network classification controls passed without depending on host connectivity.
- Performance controls: strict startup/schema validator positive and negative tests passed; workflow regression comparator negative controls passed, including missing repetitions, aggregate/repetition mismatch and worst-repetition regression rejection. Local instrumented evidence verified five-repetition streaming memory rows and a deliberately buffering control that the benchmark detected. Repeated CI evidence exposed platform-PBKDF2 transient-memory churn; the root cause is corrected with a narrow allocation-stable standard PBKDF2-HMAC-SHA256 block construction over the platform HMAC primitive, with independently generated ASCII/Unicode compatibility fixtures, historical-platform cross-decryption tests and no threshold loosening.
- Release security: unsigned release APK assembled for explicit verification; DEX inspection passed with production bridge methods present and `testCheckpointHit` absent.
- SBOM generation: passed with 656 locked components after adding the Flutter Android lockfile and new Rust dependency coverage.
- TypeScript evidence tooling: compiled successfully and recognizes explicit `evidenceRevision` keys.
- Generated bindings: regenerated locally with pinned FRB 2.13.0/Pigeon inputs; CI fails on unexpected regeneration diffs.
- Production validation: `assembleDebug`, unit tests, lint, release assembly and release-DEX bridge verification passed locally after the KDF correction. The 38-test `Phase41EndToEndInstrumentedTest` class passed locally, including backup memory, recovery, concurrency, corruption and compatibility coverage. Final exact-head CI must still confirm all instrumentation suites.
- Local corrective measurements are summarized only in the audit corrective report. They informed pre-registration and are not final acceptance evidence.

Final evidence must be the exact-head CI run linked in the pull request after push. Local evidence is not a substitute for exact-SHA CI evidence. The final commit SHA cannot be embedded inside this same commit and is therefore recorded externally in the PR evidence.

## Accepted Android performance baseline registration

The original v1 measurements are historical provenance only. Following the independent audit, acceptance evidence uses protocol v2: the accepted Phase 4.1 merge commit is re-measured with a pinned measurement-only overlay and compared with the exact-head candidate under the same controlled emulator conditions. Machine-registered values live in `docs/phase42/performance/baseline-android.json`; the detailed method is in `PERFORMANCE_BASELINE.md`.

Startup evidence uses one post-install priming launch followed by five force-stop process-cold starts. Because shared CI host speed is not an implementation-cost signal, startup timing acceptance applies pre-registered 110% median and 120% worst ratios to the accepted baseline measured in the same job; absolute package-size/PSS ceilings remain enforced. Backup memory evidence uses five repetitions with independent continuous occupancy and native/RSS sampling, separately labelled confirmed-post-GC live memory, actual GC/sample accounting and hard per-run streaming budgets. Full backup/restore evidence uses three complete production export/delete/restore/inventory cycles for every workflow scenario. The accepted baseline and candidate execute the same canonical 14-test measurement matrix in each controlled emulator environment, separated by equivalent cold controlled-emulator restarts; the full Phase 4.1 regression suite remains separate mandatory evidence. Median, worst-repetition and stable-signal variance gates are enforced in both environments. Controlled standard and constrained thresholds are registered from accepted-baseline artifacts only; candidate measurements are never registration inputs.

The corrective implementation and finding-by-finding evidence map is `PHASE_4_2A_AUDIT_CORRECTIVE_REPORT.md`.

## Explicit limitations

1. Flutter shell is experimental and is not user-facing production Studio.
2. Rust does not own production persistence, backup, recovery, permissions or cryptography.
3. The Pigeon bridge currently exposes a narrow capability/lifecycle probe, not a full Android capability platform.
4. Windows evidence is shell runtime smoke only; no production Windows support claim is made.
5. Web uses generated Rust/WASM artifacts and a cross-origin-isolated local smoke test. Browser persistence, COOP/COEP deployment constraints, WASM threading behavior and browser durability remain unaccepted. The release web build still emits upstream warnings about unstable WASM atomics and an `invalid_runtime_check_with_js_interop_types` lint inside `flutter_rust_bridge` 2.13.0; those warnings are evidence limitations, not silently resolved defects.
6. Android emulator evidence is not physical-device evidence. Startup comparisons require the registered emulator configuration and controlled host conditions.
7. Offline/network containment currently proves Linux namespace behavior with a policy-aware connectivity probe; it is not a complete application firewall and does not yet prove Android generated-app network isolation.
8. S0 process-count/fork-bomb containment is incomplete; CPU, memory, bounded-output and file-size limits are verified for fixed synthetic workloads, but process-count limiting and arbitrary subprocess/model-generated workloads are not claimed.
9. The production WebView bridge no longer exposes the test-only method, but the inert release `MutationTestCheckpoints` compatibility shim still exists in release bytecode as a fail-safe.
10. Reproducibility is proven only for selected artifacts in the same environment. Signed release APKs and all Flutter platform artifacts are not yet cross-machine bit-for-bit reproducibility claims.
11. Gradle lockfiles pin versions without artifact digests; Flutter engine runtime artifacts require a future provenance strategy because legitimate ABI filtering prevents global runtime locking.
12. The allocation-stable PBKDF2 block construction is narrow project-owned cryptographic composition over the platform HMAC primitive. It is covered by independent compatibility fixtures and static cleanup guards, but independent cryptographic review remains required before release-security claims.
13. Semantic-duplication checks reject known reimplementation patterns in experimental adapters, but they are static boundary controls rather than a future multi-language parity suite.
14. Go is absent. Any future introduction requires a separate written justification.
15. Direct panic injection is runtime-verified at the Android Flutter/FRB boundary and unit-verified in Rust, but explicitly skipped in the Linux Flutter test harness because that harness terminates during native Rust panic unwinding. Linux panic-containment assurance is therefore partial.

## Rollback procedures

### Whole 4.2A rollback

Revert the Phase 4.2A pull request branch. Production-affecting changes are the WebView test-hook restructuring, backup PBKDF2 implementation correction and allocation-reducing SQLite JSON1 streaming backup serialization correction; other foundations are additive under `apps/`, `core/`, `docs/phase42/`, `research/s0/` and `tools/`. Backup containers remain compatible across the KDF implementation correction, so revert does not strand user backups.

### Test-hook rollback

If the instrumentation-only bridge subclass regresses process-death testing, restore the pre-4.2A bridge structure only as a temporary emergency measure. That rollback re-exposes the production test hook and therefore invalidates the corrected security posture until a replacement harness exists.

### Dependency-lock rollback

If dependency locking blocks an urgent security update, update dependencies and regenerate the affected lockfiles in the same reviewed change. Do not disable locking silently.

### Backup KDF rollback

If the narrow allocation-stable PBKDF2 construction must be replaced, use a reviewed narrow implementation with equivalent allocation behavior; do not reintroduce either the allocation-heavy platform-provider loop or a broad cryptographic dependency without fresh memory, package-size, startup and compatibility evidence. Compatibility fixtures must continue passing. Because implementations use standard PBKDF2-HMAC-SHA256 with UTF-8 password encoding, user backup compatibility is preserved.

### Streaming serialization rollback

If the SQLite JSON1/UTF-8 streaming serialization correction must be reverted, the replacement must preserve exact backup format compatibility and pass the typed-value/escape, two-page fast-path, blob-fallback and non-finite-value regression tests plus the strict memory matrix. Reverting to intermediate row-value serialization without another allocation correction is expected to reintroduce the measured transient-memory churn.

### CI rollback

New foundation jobs are additive. Reverting workflow job definitions does not affect production application code, but doing so removes architecture evidence and therefore invalidates 4.2A acceptance until replacement evidence exists.

## Acceptance checklist for independent review

- [ ] Exact final head SHA is linked to passing required CI jobs.
- [ ] Existing Phase 4.1 `build-test` and `encrypted-storage` jobs pass without weakened tests.
- [ ] Flutter Linux integration evidence demonstrates actual FRB round trips, typed errors, lifecycle cancellation/timeout and cleanup.
- [ ] Android emulator evidence demonstrates actual Pigeon capability calls, typed errors, lifecycle behavior and FRB cancellation.
- [ ] Windows runtime smoke and web runtime smoke evidence is classified accurately.
- [ ] S0 containment evidence distinguishes verified, failed and skipped capabilities and does not claim unsupported process-count containment.
- [ ] Release test-hook exclusion is verified in the assembled release APK DEX.
- [ ] Startup and workflow performance evidence passes strict exact-SHA/schema/device/build validation with preserved guardrail ratios and unloosened hard streaming/data-integrity bounds.
- [ ] Negative architecture, documentation-consistency and performance controls pass.
- [ ] No production persistence migration, Compose replacement, destructive schema change or mandatory cloud dependency was introduced.
