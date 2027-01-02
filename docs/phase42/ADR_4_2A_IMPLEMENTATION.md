# ADR implementation status — Phase 4.2A

This file maps the approved Revision 3.0 ADR baseline to the limited foundations implemented in 4.2A. It does not advance any decision beyond the evidence cited.

| ADR | 4.2A implementation status |
|---|---|
| ADR-042-001 Flutter canonical UI | Experimental shell only; production Compose remains authoritative. |
| ADR-042-002 Rust authoritative core | Minimal dependency-free validation/resource-admission contracts; no production authority. |
| ADR-042-003 Interface bindings | flutter_rust_bridge 2.13.0 and Pigeon generated bindings implemented with deterministic lifecycle, typed-error, cancellation, timeout, cleanup and regeneration-diff verification; UniFFI absent. |
| ADR-042-004 SQLite persistence authority | Preserved; no migration or destructive schema change. |
| ADR-042-005 Preservation-first migration | No shadow cutover started; human-authorization gate documented. |
| ADR-042-006 Generated-app runtime isolation | Existing WebView encapsulated; production bridge no longer exposes the test checkpoint method, instrumentation-only subclass preserves process-death coverage, and assembled release DEX is verified. No expanded runtime capability. |
| ADR-042-007 Provider-independent AI engines | Contracts not implemented in this milestone; no capability reduction or claim. |
| ADR-042-008 Agent permissions/privacy | S0 threat model plus Linux disposable containment harness; no expanded agent capability exposed. Process-count containment and Android sandboxing remain explicit residual risks. |
| ADR-042-009 Mobile toolchain/distribution | Platform matrix records current limits; no compilation/signing/install claim. |
| ADR-042-010 Offline reference app | Not started; B-series remains outside scope. |
| ADR-042-011 Cryptographic agility | No new cryptographic algorithm or capability claimed. The existing standard PBKDF2-HMAC-SHA256 backup KDF now uses a narrow allocation-stable block construction over the platform HMAC-SHA256 primitive to correct measured memory churn without a broad cryptographic dependency; independently generated ASCII/Unicode and historical-provider compatibility fixtures are mandatory. Broader algorithm agility/PQC readiness remains deferred. |
| ADR-042-012 Benchmark and performance acceptance | Accepted Android baseline and numerical median thresholds preserved; startup and workflow measurements integrated into exact-head CI with strict evidence validation, five-repetition memory evidence, worst-repetition gates and negative-control tests. New-capability registration procedure, mandatory/optional gate matrix and versioned evidence schema recorded. Emulator variance documented; physical-device validation remains deferred. |
| ADR-042-013 Platform rollout | Initial honest host/target capability matrix implemented; H-series validation deferred. |
| ADR-042-014 Optional Go and additional runtimes | Go absent; architecture checker requires written justification before introduction. |
| ADR-042-015 Localization, accessibility and simplicity | Existing production en/fr localization/accessibility preserved; shell carries bilingual experimental labeling and semantic text. |
| ADR-042-016 Browser persistence and durability | Browser persistence explicitly unaccepted; web smoke is runtime evidence only. |
| ADR-042-017 Portability bundles and credential separation | Existing portable backup/credential separation preserved; no format migration. |
| ADR-042-018 Central resource scheduling | Rust admission contract and runtime proof implemented; no production scheduler authority. |
| ADR-042-019 Canonical project/generated-interface schemas | Minimal project schema-version validation implemented; full canonical portability/generated schemas deferred. |
| ADR-042-020 Verification infrastructure/security ordering | Lockfiles, pinned binding regeneration, expanded SBOM, reproducibility checks, revision-bound performance evidence, negative architecture/documentation controls, semantic-duplication rejection, S0 containment and policy-aware offline network probe implemented; no expanded capability exposed. |

