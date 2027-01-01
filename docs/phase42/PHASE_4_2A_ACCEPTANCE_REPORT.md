# Phase 4.2A acceptance report — architecture foundations and CI

**Status:** implementation draft for independent review. Phase 4.2A is **not accepted** by this document. The pull request must remain unmerged until explicitly approved.

## Scope implemented

| Requirement | 4.2A result | Evidence location |
|---|---|---|
| Preserve accepted Phase 4.1 baseline | recorded merge/reviewed-head SHAs and exact CI run | `docs/phase42/PHASE_4_1_ACCEPTANCE_RECORD.md` |
| Technology ownership | explicit matrix and executable boundary checks | `docs/phase42/TECHNOLOGY_OWNERSHIP.md`, `tools/check_architecture.py` |
| ADR implementation status | approved ADR baseline mapped to implemented/deferred 4.2A evidence | `docs/phase42/ADR_4_2A_IMPLEMENTATION.md` |
| Minimal Rust core | dependency-minimal project validation, typed schema errors and resource-admission contracts | `core/pocketforge_core` |
| Experimental Flutter shell | separate shell, production Compose app untouched | `apps/studio_flutter` |
| flutter_rust_bridge | generated bindings, typed validation/errors, scheduler decision and cooperative cancellation | `apps/studio_flutter/lib/src/rust`, `integration_test/simple_test.dart` |
| Pigeon | generated typed Android capability bridge, cancellation state and typed unsupported-capability errors | `apps/studio_flutter/pigeons`, generated `.g.` files |
| Android/Linux/Windows/Web CI foundations | exact-head workflow jobs for architecture, Linux runtime, Android emulator runtime, Windows compile and web runtime smoke | `.github/workflows/android-ci.yml` |
| Dependency provenance/lockfiles/SBOM | Gradle/Cargo/pub/npm lockfiles plus deterministic SBOM generator | `app/gradle.lockfile`, `Cargo.lock`, `pubspec.lock`, `package-lock.json`, `docs/phase42/DEPENDENCY_PROVENANCE.md`, `tools/generate_sbom.py` |
| Reproducible-build verification | bit-for-bit rebuild check for Rust core and TypeScript devtools; broader artifact claims remain limited | `tools/verify_reproducible_builds.py` |
| Revision-bound evidence validation | TypeScript validator checks exact reviewed SHA in downloaded CSV/JSON artifacts | `tools/devtools/src/validate-evidence.ts` |
| S0 containment | threat model, invariants and real Linux network-namespace offline probe | `research/s0`, `docs/phase42/S0_THREAT_MODEL.md`, `tools/offline_network_isolation_test.sh` |
| Production WebView hooks | active process-death hooks moved to debug source set; release receives inert no-op shim | `app/src/debug`, `app/src/release`, `tools/check_architecture.py`, `tools/verify_release_hook_inert.py` |
| Performance baseline | accepted emulator baseline and numerical thresholds pre-registered | `docs/phase42/performance/baseline-android.json` |
| Phase 4.1 preservation | production Kotlin/SQLCipher persistence, recovery tests and Compose UI not migrated or replaced | no production cutover in diff |

## Verification evidence summary

Local pre-push evidence on this branch:

- Rust core: 6/6 unit tests passed with `--locked`.
- Flutter static analysis: no issues.
- Flutter widget test: passed.
- Linux integration test: 4/4 passed, including real FRB typed validation, typed future-schema error, resource scheduling and cooperative cancellation. The Pigeon case is explicitly skipped off Android.
- Android API 35 emulator integration test: 4/4 passed, including real FRB validation/cancellation plus Pigeon capability lookup, cancellation state and typed unsupported-capability errors.
- Android `app` release Kotlin compilation: passed after debug/release test-hook split. `javap` bytecode inspection confirmed compiled release `armPause`, `disarmPause` and `hit` contain no latch, sleep or filesystem behavior.
- Production validation: `:app:assembleDebug`, `:app:testDebugUnitTest`, `:app:lintDebug` and `:app:compileReleaseKotlin` passed; production instrumentation tests remain mandatory in exact-head CI for the final artifact.
- Architecture boundary checks: passed.
- SBOM generation: passed with 605 locked components in local generation; CI regenerates the exact final-revision inventory.
- Reproducibility check: Rust core release library, TypeScript devtools and the Android debug APK were bit-for-bit reproducible across consecutive clean local rebuilds in the same environment. The final local Android debug APK hash was `245f2c2fbdb797efcf6b84271ac5e1209a94171aa65c5ec3ed00a42c92303c8a`; this is a same-environment reproducibility result, not cross-machine or baseline-identity evidence.
- Offline network probe: baseline connectivity passed and the offline probe passed inside a real Linux network namespace.
- Web runtime smoke: passed locally against a cross-origin-isolated static server and system Chrome, with visible rendered proof of real Rust validation produced by artifacts rebuilt under pinned nightly Rust `nightly-2026-12-31`.
- Reproducible measurement tooling: `tools/measure_android_baseline.py` and `tools/check_performance_regression.py` enforce exact 40-character revision binding and pre-registered numerical startup/memory/package thresholds. Workflow measurements require benchmark artifacts and are not fabricated from startup-only data.
- Toolchain pinning: CI pins Flutter 3.50.3, Java 21, Node 24.22.3, stable Rust 1.100.0, web/WASM nightly Rust nightly-2026-12-31 and flutter_rust_bridge_codegen 2.13.0. This reduces drift but is not a cross-machine reproducibility proof.

Final evidence must be the exact-head CI run linked in the pull request after push. Local evidence is not a substitute for exact-SHA CI evidence.

## Accepted Android performance baseline registration

Cold-start emulator baseline measured before any production-affecting 4.2A changes:

| Metric | Baseline | Registered maximum |
|---|---:|---:|
| cold start median | 3,136 ms | 3,449 ms |
| cold start worst of 5 | 3,457 ms | 4,148 ms |
| post-launch total PSS | 135,780 KiB | 149,358 KiB |
| debug APK size | 80,798,806 B | 88,878,686 B |

Backup/restore workflow baselines are machine-registered in `docs/phase42/performance/baseline-android.json` from exact-head CI run `53070922167` at reviewed SHA `bf8aa6d1cd6ddc17466de78648e2178bdca62813`.

## Explicit limitations

1. Flutter shell is experimental and is not user-facing production Studio.
2. Rust does not own production persistence, backup, recovery, permissions or cryptography.
3. The Pigeon bridge currently exposes a narrow capability probe, not a full Android capability platform.
4. Windows is compile-validated only in this milestone; no Windows interactive runtime claim is made.
5. Web uses generated Rust/WASM artifacts and a cross-origin-isolated local smoke test. Browser persistence, COOP/COEP deployment constraints, WASM threading behavior and browser durability remain unaccepted. The release web build succeeds in JavaScript compatibility mode but still emits upstream warnings about unstable WASM atomics and an `invalid_runtime_check_with_js_interop_types` lint inside `flutter_rust_bridge` 2.13.0; those warnings are evidence limitations, not silently resolved defects.
6. Android emulator evidence is not physical-device evidence. Repeated startup-only local measurements on one exact accepted-baseline debug APK varied by more than the 10% median guardrail under changing emulator/host state; startup comparisons therefore require matched controlled emulator conditions and must not be treated as cross-machine absolute numbers.
7. Offline isolation currently proves Linux network-namespace behavior; it does not yet prove Android generated-app network isolation.
8. The release WebView hook is behaviorally inert and bytecode-verified, but the compatibility method name and inert state fields remain in release bytecode pending deeper bridge restructuring.
9. Reproducibility is proven for the Rust core, TypeScript tooling and Android debug APK. Signed release APKs and all Flutter platform artifacts are not yet bit-for-bit reproducibility claims.
10. Go is absent. Any future introduction requires a separate written justification.

## Rollback procedures

### Whole 4.2A rollback

Revert the Phase 4.2A pull request branch. Production application behavior is isolated to the debug/release test-hook source-set split; all other foundations are additive under `apps/`, `core/`, `docs/phase42/`, `research/s0/` and `tools/`.

### Test-hook rollback

If the debug instrumentation regresses, restore `MutationTestCheckpoints.kt` to `app/src/main` from the pre-4.2A merge commit. This rollback preserves the old release exposure and therefore must be treated as a temporary emergency measure, not accepted architecture.

### Dependency-lock rollback

If Gradle dependency locking blocks an urgent security update, update dependencies and regenerate `app/gradle.lockfile` in the same reviewed change. Do not disable locking silently.

### CI rollback

New foundation jobs are additive. Reverting the workflow job definitions does not affect production application code, but doing so removes architecture evidence and therefore invalidates 4.2A acceptance until replacement evidence exists.

## Acceptance checklist for independent review

- [ ] Exact final head SHA is linked to passing required CI jobs.
- [ ] Existing Phase 4.1 `build-test` and `encrypted-storage` jobs pass without weakened tests.
- [ ] Flutter Linux integration evidence demonstrates actual FRB round trips, typed errors and cancellation.
- [ ] Android emulator evidence demonstrates actual Pigeon capability calls, typed errors and cancellation.
- [ ] Web evidence is classified accurately and does not overclaim browser persistence or production support.
- [ ] Windows evidence is classified as compile-only.
- [ ] Release test-hook exclusion is reviewed and its residual method-name limitation accepted or rejected.
- [ ] Numerical performance thresholds are judged appropriate before implementation comparisons.
- [ ] No production persistence migration, Compose replacement, destructive schema change or mandatory cloud dependency was introduced.
