# S0 threat model — Phase 4.2A foundation

## Assets

- User projects, source files, SQLite records and backups.
- AndroidKeyStore-wrapped database and vault keys.
- Credentials and optional user-provided cloud keys.
- Model files, vector indexes and project embeddings.
- Host filesystem, network identity, CPU/GPU/memory/battery.
- Integrity of audit and recovery evidence.

## Adversaries and untrusted inputs

- Generated application code and generated dependencies.
- AI instructions, retrieved content and model output.
- Malicious or compromised packages, models and toolchains.
- WebView content attempting bridge abuse, origin confusion or renderer compromise.
- Future coding agents attempting privilege expansion or cross-project leakage.
- Unsafe FFI/memory corruption and malformed serialized messages.

## Required containment properties before expanded capability

| Property | 4.2A status | Required before capability expansion |
|---|---|---|
| External-network isolation test | implemented for Linux namespaces where supported | Android/Linux/Windows/Web platform-specific evidence |
| Production test-hook exclusion | implemented as debug-only active hooks plus inert release shim | binary-level release verification and physical-device validation |
| Project filesystem isolation | design only | enforced scoped filesystem and traversal tests |
| Resource quotas | Rust admission contract only | enforced platform quotas and cancellation measurements |
| WebView bridge schema validation | existing structured bridge preserved; no expansion | canonical schema validation and hostile-message tests |
| Agent permission mediation | not implemented | expiring scoped grants, approval, revocation, cancellation, rollback |
| Audit privacy | not implemented | metadata-only default, encrypted opt-in diagnostics, retention/redaction tests |

## Release-hook decision

`MutationTestCheckpoints` is required by validated Phase 4.1 process-death tests. Removing it entirely would weaken those tests. In 4.2A the active implementation is moved to `app/src/debug`; `app/src/release` contains an inert API-compatible no-op. The production WebView method remains only as a compatibility surface, but release behavior performs no suspension and no filesystem write. `tools/check_architecture.py` fails if release behavior reappears. This is a verifiable exclusion of behavior, not yet a claim that the JavaScript method name is absent from release bytecode.

## Residual risks

1. Release artifacts still expose the inert JavaScript method name because removing it requires deeper bridge restructuring.
2. Network isolation currently proves namespace behavior on Linux, not Android application behavior.
3. S0 has no enforced filesystem/process sandbox yet.
4. Reproducibility infrastructure does not yet prove every artifact bit-for-bit reproducible.
