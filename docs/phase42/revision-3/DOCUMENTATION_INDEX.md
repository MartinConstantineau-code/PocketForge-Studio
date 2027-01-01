# PocketForge Studio — Phase 4.2 Documentation Index

This package is the approved Revision 3.0 architecture baseline. Phase 4.1 has been accepted and merged. It authorizes the limited Phase 4.2A foundations now being implemented, but does not by itself approve or accept later milestones.

## Files

1. `PHASE_4_2_ARCHITECTURE_PLAN.md` — the consolidated architecture document. It contains the technology ownership model, corrected milestone dependency graph, offline smartphone feasibility assessment, Android distribution strategy, offline reference-application sequencing, measurable AI/RAG/vector/scheduling gates, agent privacy model, persistence-cutover invariants, canonical schema requirements, expanded platform matrices, validation infrastructure, benchmark framework, risk register, acceptance checklist and readiness assessment.
2. `../adr/ADR-042-001-020.md` — twenty Architecture Decision Records retained as the approved decision baseline. Unimplemented capabilities remain proposed or readiness-only despite the approved direction.

## Plain-language reading guide

The central choice is conservative: do not rewrite everything at once. Flutter gradually becomes the user interface, Rust becomes the single place where important product decisions are made, and Android/browser/desktop code becomes smaller platform adapters. Existing validated data protection is not replaced until the replacement proves itself against the same and harsher failure tests — and even then, transferring authority requires explicit human approval.

The largest practical uncertainty is smartphone compilation. Editing and running constrained offline applications on a phone is credible. Arbitrarily compiling every kind of native application on every phone is not currently credible because of Android execution restrictions, store policy, memory, storage, signing, installation consent and toolchain support. The plan therefore separates early feasibility research from the final offline reference-application gate. That reference application cannot honestly be finished before the visual editor, real local AI execution and agent/security isolation exist.

The largest safety concern is autonomy. AI agents receive expiring, narrow permissions; they cannot expand their own power; auditing is metadata-only by default; detailed diagnostics are optional, encrypted, redacted, export-explicit and retention-limited. Generated applications remain sandboxed. Experimental labels may hide incomplete work, but they never excuse missing isolation.

## Most important corrections in this revision

1. The offline reference application remains mandatory in `4.2B`, but final acceptance is correctly downstream of the Flutter, AI and agent-security milestones.
2. RAG, vector isolation, central resource scheduling, model switching and genuine two-model execution now have measurable acceptance gates rather than aspirational language.
3. Auditability and privacy are reconciled: accountability metadata is kept, sensitive content is not logged by default, and optional diagnostics are encrypted and redacted.
4. Rust is not allowed to become persistence authority automatically; single-writer enforcement, transactional/crash-consistent cutover, rollback, backward compatibility and explicit human authorization are required first.
5. Project, portable-bundle and generated-interface formats must be canonical, versioned and machine-validated.
6. Platform matrices now separate running Studio, developing applications, compiling, executing, exporting and deploying/installing.
7. Physical-device validation, dependency provenance, reproducible builds, offline network-isolation tests and numerical performance thresholds are required evidence infrastructure; unless a stricter threshold is registered, the default regression guardrail is 10% median / 20% worst repetition.
8. PQC, ZKP and on-device fine-tuning are readiness interfaces only; no premature protection, proof or training capability is claimed.

## Current gate

Phase 4.1 is accepted and merged at `4b2c1125e3acce79b852e1a332aebf6195fe8dd4`. Phase 4.2A may establish foundations without production cutover. Later milestones still require independent evidence and explicit approval; no part of this package authorizes persistence authority transfer, production UI replacement or expanded agent/generated-code capability.
