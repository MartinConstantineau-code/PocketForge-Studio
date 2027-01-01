# PocketForge Studio — Phase 4.2 Documentation Index

**Package revision:** 3.0 — final planning review (2026-12-31, America/Toronto).  
**Status:** recommended frozen planning baseline, awaiting founder acceptance and separate implementation authorization.

This package does not approve implementation, merge PR #7, declare Phase 4.1 accepted or authorize a transfer of Android persistence authority. PR/CI information is an inherited snapshot from the preceding revision, not a fresh independent repository audit.

## Documents and authority

1. [PHASE_4_2_ARCHITECTURE_PLAN.md](PHASE_4_2_ARCHITECTURE_PLAN.md) — normative roadmap and scope, capability matrices (§12.4), dependencies and implementation responsibility (§14), benchmark rules (§15), acceptance checklist (§19) and readiness assessment (§21).
2. [ADR-042-001-020.md](../adr/ADR-042-001-020.md) — 20 proposed decisions, cross-referenced with the plan; not implemented decisions.

The plan and ADRs are designed to be accepted as a set. The index is a reading guide, not a replacement for their gates. If a contradiction is found, do not choose a convenient interpretation; record a versioned correction and obtain founder approval for substantive decisions. Older planning drafts are superseded by revision 3.0 once accepted.

## Executive reading guide

Keep the existing working Android app and data protections while progressively introducing the Flutter UI, authoritative Rust contracts/core and narrow Kotlin, desktop and browser adapters. TypeScript/JavaScript supports browser integration, generated web applications and tooling; Go is optional and requires demonstrated need. An external service is not required for the supported offline workflow.

The offline smartphone milestone is deliberately split: B.1 proves feasibility in a contained research harness; B.2 is the integrated offline reference application, after real visual creation, local inference, and the Android agent/runtime security gate. Arbitrary smartphone native compilation is optional research, not a product promise.

Each Android, Linux, Windows and Web host must prove a defined minimum offline Studio workflow, locally running AI and neural RAG, model management, sandboxed runtime, appropriate local toolchain/packaging and encrypted portable export. Android/Linux/Windows must demonstrate genuine two-model execution. Web must prove at least one real local model under a declared supported browser configuration; multi-model Web execution is optional and evidence-gated. No hidden cloud fallback, simulation, or claim of universal parity is allowed.

Existing Kotlin/SQLCipher retains Android production authority until independently validated shadow/cutover/rollback evidence **and separate founder authorization**. Reversal must preserve all committed data, including writes after cutover; journals required for recovery cannot be discarded. Other hosts independently prove their storage and exchange contract. Browser durability and encryption limits are explicit.

### Milestone dependency and acceptance summary

| Gate | Deliverable and required predecessor(s) |
|---|---|
| Phase 4.1 | Exact-final-head consecutive complete CI and independently validated artifacts; founder acceptance and authorized merge. Accept ADR package and separately authorize A. |
| A | Architecture/CI, security research containment S0, accepted Android performance baseline, evidence and threshold registration. |
| B.1 / C | After A: isolated Android toolchain/distribution feasibility; independently, Rust contracts, schemas and fixture parity. |
| D / E / G | After C: Flutter visual workflow; true local AI, RAG and scheduler; independently, persistence shadow and reversible transfer rehearsal. G generates a recommendation, not an automatic cutover. |
| F | After E with B.1 feasibility inputs: full Android agent/runtime isolation, scoped approvals, privacy, rollback and first restricted runtime adapter. |
| B.2 | After B.1, D, E and F: physical-device offline reference workflow, local pinned dependency bundle, sandbox, debugging, persistence/recovery and encrypted export/reimport. |
| H.1–H.4 | After D, E, F, B.2 and G: Android-first release sequencing, independent Linux, Windows and Web functional and security gates; actual cross-host compatibility. |
| H.5 | After H.1–H.4: integrated regression, cross-workload scheduler, portability, privacy/security, localized accessibility, offline and performance evidence; human acceptance. |

Mandatory scope is specified by §12.4 and §14.1. Additional engines/languages, native phone compilation, desktop native execution without containment, Web multi-model, iOS/macOS and working production PQC/ZKP/fine-tuning are optional or deferred, never simulated or silently represented as shipped. No hard safety, privacy, security or data-integrity gate is waivable; a mandatory feature scope reduction requires explicit founder approval.

## Final corrective changes

- Minimum local AI/RAG/model-management gates per host, including actual neural embeddings and user-controlled offline model import.
- Concrete ToolchainPort/RuntimePort milestones, local dependency caching, package/debug workflows, safe containment and evidence of unsupported-path denial.
- Lossless rollback across post-cutover committed writes; storage-enforced single writer, protected recovery mode and exact-SHA human permission.
- S0 research containment versus F/host release isolation; typed approvals, untrusted retrieval, privacy-safe audit metadata, desktop process and browser-origin isolation.
- Normative milestone DAG and scope ownership, fixture-level versus actual cross-host portability, per-capability numerical thresholds and independently revision-bound acceptance.
- PQC, ZKP and fine-tuning remain interface/migration readiness only.

## Next decision

Do not continue open-ended planning rewrites. Present this package to the founder for acceptance as the planning baseline. Verify the current PR #7 exact head, consecutive CI runs and artifacts independently; accept Phase 4.1 and authorize merge only when its gate passes. After the merged SHA is recorded and the founder authorizes 4.2A, implement **only** the authorized milestone on a separate branch, submit its evidence, and review before proceeding. Substantive changes to the baseline require versioned ADR amendments.
