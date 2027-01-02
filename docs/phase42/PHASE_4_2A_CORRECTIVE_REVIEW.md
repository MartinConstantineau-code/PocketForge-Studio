# Phase 4.2A corrective review report

Superseded for the 2027-01-01 independent audit by `PHASE_4_2A_AUDIT_CORRECTIVE_REPORT.md`. This older report is retained as historical implementation context only; where methodology or evidence differs, the audit corrective report and exact-head CI evidence control.

This document maps the independent review findings to concrete implementation and verification. It does not declare Phase 4.2A accepted. The exact final reviewed commit SHA and CI run links must be recorded in the pull-request evidence after the final commit because a commit cannot contain its own hash.

## Finding 1 — S0 containment

**Implemented**

- `tools/s0_containment.py` now executes disposable workloads under Linux bubblewrap with all namespaces unshared, no network namespace access, parent-death termination, a fresh process namespace, a disposable writable workspace and read-only runtime mounts.
- `prlimit` enforces CPU seconds, virtual-memory size and output-file size.
- Positive and negative checks cover workspace writes, host-file invisibility, read-only system writes, outbound network denial, memory denial, file-size denial, CPU termination, timeout termination and cleanup.
- Results distinguish `verified`, `failed` and `skipped`; unsupported hosts exit 77 and produce no containment claim.
- The threat model explicitly names model/dependency supply-chain compromise, untrusted generated code, cross-project leakage, browser-origin compromise, local key custody and destructive recovery paths.

**Evidence**

- Local result: all eight checks verified.
- CI: `architecture-foundations` installs bubblewrap, runs the harness and uploads `build/s0-containment.json` plus logs.

**Residual limitation**

- Process-count/fork-bomb containment is not claimed because low per-user `RLIMIT_NPROC` values break namespace creation on shared CI hosts.
- Android application sandboxing remains deferred.

## Finding 2 — Rust cancellation lifecycle

**Implemented**

- `apps/studio_flutter/rust/src/operation_registry.rs` introduces a process-local bounded registry with monotonic sequence numbers, at most 32 active operations and at most 64 retained terminal records.
- `begin_operation`, `cancel_operation`, `operation_lifecycle_status` and `cleanup_finished_operations` are explicit synchronous lifecycle operations.
- `cooperative_probe` uses nonblocking `futures_timer::Delay` instead of thread-blocking sleeps, enforces a 30-second argument bound and records cancellation, completion and timeout transitions under one registry lock.
- Pre-start cancellation is represented as a tombstone; duplicate active/retained IDs are conflicts; cancellation of an operation whose execution never started becomes terminal instead of leaking active capacity.
- Registry mutex poisoning is recovered and unit-tested.

**Evidence**

- Rust unit test passed after combining registry tests into one deterministic process-global test body.
- Linux integration: 7/7 tests passed.
- Android API 35 emulator integration: 7/7 tests passed.
- Integration coverage includes malformed IDs, duplicate IDs, pre-cancellation, repeated cancellation, completion-then-cancellation, timeout, concurrent operations, active-capacity exhaustion, cleanup, UI responsiveness and sync/async overhead diagnostics.

## Finding 3 — Performance and evidence validation

**Implemented**

- `tools/measure_android_baseline.py` emits schema version 2 evidence with exact revision, device class, hardware, build configuration and repetition count.
- `tools/check_performance_regression.py` validates exact expected SHA, schema, device class, build configuration, required repetitions, metadata, finite numeric values, repetition-list length, APK digest and median/worst consistency before applying pre-registered thresholds.
- `tools/check_workflow_performance_regression.py` validates downloaded standard-environment workflow artifacts against pre-registered backup/export/restore thresholds.
- Negative-control tests prove stale revisions, malformed rows, missing rows, threshold regressions, nonfinite values and environment mismatches are rejected.
- Backup memory evidence now uses one unmeasured initialization export followed by exactly five complete measured exports. Duration is measured without sampler overhead; managed heap is interpreted only after completed garbage collection; median and worst repetition values are validated. The deliberately buffering negative control detected median increases of 18,706,480 managed-live bytes and 17,559,552 RSS bytes for 100,001 rows locally.
- CI exposed a real fixed-cost memory regression in the platform PBKDF2 provider: repeated 120,000-iteration derivations caused multi-megabyte transient RSS even for tiny exports. Exact-head pre-correction run `53091719072` at `447db1d019a6bf5d8d23c06faadca8acf395407a` rejected 1,001-row median/worst RSS of 2,555,904/2,674,688 bytes against limits 1,148,928/1,253,376 and 100,001-row median/worst RSS of 4,739,072/4,833,280 bytes against limits 4,068,556/4,438,426. The root cause is corrected by a narrow allocation-stable standard PBKDF2-HMAC-SHA256 block construction over the platform HMAC primitive. Permanent independently generated fixed-container tests and historical-platform cross-decryption tests preserve ASCII, Unicode, empty-passphrase and long-passphrase compatibility. Local corrected-protocol memory evidence passes small and large streaming rows while existing thresholds were not loosened. A temporary Bouncy Castle implementation used earlier in the corrective sequence was removed because exact-head startup/package evidence exposed the cost of that broad dependency.
- CI now measures startup performance in `flutter-android-smoke` and validates workflow artifacts in `encrypted-storage`.
- The emulator CI configuration is aligned to the registered 480x800, 240 dpi, 4-core measurement environment and records the effective 2,560 MiB API 35 x86_64 emulator memory floor.
- `docs/phase42/PERFORMANCE_BASELINE.md` now records the new-capability registration procedure, mandatory-versus-optional gate matrix and versioned evidence schema required by the final Revision 3 baseline.

**Evidence**

- Positive and negative strict-validation tests passed locally.
- Workflow comparator negative controls passed locally.
- Existing pre-registered median thresholds were not changed; additional worst-repetition gates were added rather than loosened.

**Residual limitation**

- Startup timing remains host/emulator-state sensitive; environment variance is documented and physical-device evidence remains deferred. RSS remains a corroborating noisy high-water signal because allocator-page behavior and unrelated runtime noise can affect small measurements even when managed/native live memory is bounded.

## Finding 4 — release WebView security

**Implemented**

- `testCheckpointHit` was removed entirely from the production `OfflineAppJsBridge` class.
- Phase 4.1 process-death coverage is preserved by an instrumentation-only anonymous subclass inside `ProcessDeathTest.kt`.
- `tools/verify_release_js_interface.py` inspects DEX bytecode inside the assembled release APK, requires production bridge methods and fails if `testCheckpointHit` is present.
- The release `MutationTestCheckpoints` shim remains behaviorally inert as a second layer.

**Evidence**

- Local unsigned release APK verification passed: production bridge methods present, `testCheckpointHit` absent.
- `compileDebugAndroidTestKotlin` passed after the instrumentation subclass change.
- CI runs the release APK assembly and both release-hook verifiers in `architecture-foundations`.

## Finding 5 — Android operation lifecycle

**Implemented**

- `AndroidOperationRegistry.kt` supports begin, completion, cancellation, monotonic expiration, bounded active operations, bounded terminal retention, cleanup and shutdown.
- Activity/engine teardown shuts down the registry and unregisters the Pigeon API.
- Unknown cancellation creates a bounded `CANCELLED_BEFORE_START` tombstone; duplicate IDs conflict; terminal operations cannot complete or cancel again as active work.

**Evidence**

- JVM unit tests passed for completion/cleanup, duplicate IDs, pre/repeated cancellation, monotonic expiration, bounded retention, shutdown, malformed IDs, concurrent duplicate starts, repeated operations and registry recreation.
- Android emulator integration passed 7/7 including typed Pigeon capability errors and cancellation.

## Finding 6 — Binding and architecture verification

**Implemented**

- FRB/Pigeon integration coverage now includes callback/state ordering, malformed inputs, typed errors, concurrent operations, cancellation propagation, timeout/expiration, UI responsiveness, panic/poison containment and sync/async overhead diagnostics.
- CI regenerates FRB and Pigeon bindings using pinned Flutter/FRB versions and fails on any unexpected generated diff.
- `tools/check_architecture.py` now requires the S0 harness, Android lifecycle registry, generated lifecycle bindings, Flutter Android lockfile and absence of production `testCheckpointHit`.
- `tools/test_check_architecture_negative.py` proves mutated forbidden dependencies, production hook reintroduction, missing lifecycle bindings, missing containment artifacts, missing offline-network policy, direct platform-channel use and semantic domain-duplication patterns are rejected.
- `tools/check_documentation_consistency.py` plus negative controls now detect missing final Revision 3 sections, broken frozen-baseline links, incomplete ADR status coverage, missing benchmark registration documentation and stale current acceptance statements.

**Evidence**

- Positive architecture check passed locally.
- Negative architecture controls passed locally.
- Flutter analyze passed locally.
- Android and Linux integration tests passed locally.

## Finding 7 — comprehensive validation and preservation

**Implemented/preserved**

- No production persistence migration, Rust authority cutover, Compose replacement, destructive schema change or mandatory cloud dependency was introduced.
- Existing Kotlin/SQLCipher production authority, recovery behavior, encrypted-storage tests, localization and backward compatibility are preserved. Backup cryptography remains Kotlin-hosted AES-256-GCM with standard PBKDF2-HMAC-SHA256; only the KDF implementation changed to a narrow allocation-stable construction over the platform HMAC primitive, with independent compatibility fixtures.
- SBOM generation includes the Flutter Android lockfile and the Rust `futures-timer` dependency; Bouncy Castle is no longer a direct production dependency.
- TypeScript evidence validation now recognizes explicit `evidenceRevision` keys in addition to existing revision fields.

**Final-baseline reconciliation**

After the first green corrective run, the founder supplied the final Revision 3 planning package. That package was materially newer than the copy initially embedded in this branch, especially §12.4, §14.1, the strengthened 4.2A gates and implementation-review protocol. The branch now embeds that authoritative package as a frozen baseline. The only adaptations are repository-local filenames/links; historical pre-acceptance wording is preserved intentionally and superseded only by `PHASE_4_1_ACCEPTANCE_RECORD.md`. Additional controls were added for documentation consistency, semantic-duplication rejection, offline egress policy classification, monorepo-layout ownership and benchmark registration/gate documentation.

**Residual gaps**

- Cross-machine reproducibility, physical-device validation, license/vulnerability compliance and Android generated-app containment remain deferred/open.
- Offline network evidence is a policy-aware connectivity probe inside a real Linux namespace, not a complete application-level firewall or Android monitor.
- Semantic-duplication controls reject known reimplementation patterns in experimental adapters; because production domain authority has not migrated, there is not yet a multi-language parity matrix to execute.
- Full exact-head CI remains the authoritative final evidence.

## Readiness statement

Implementation is ready for independent review only after the final commit is pushed and all required exact-head CI jobs are linked. This document intentionally distinguishes implemented and locally runtime-verified work from partially verified, unsupported and deferred requirements.
