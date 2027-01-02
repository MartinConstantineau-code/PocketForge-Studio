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
- Malicious or compromised packages, models and toolchains, including dependency/model supply-chain substitution.
- WebView content attempting bridge abuse, origin confusion or renderer compromise.
- Future coding agents attempting privilege expansion or cross-project leakage.
- Local key-custody compromise through exposed keys, credentials, diagnostics or unsafe inter-process surfaces.
- Destructive recovery/rollback paths that delete valid user data or trusted recovery evidence.
- Unsafe FFI/memory corruption and malformed serialized messages.

## Required containment properties before expanded capability

| Property | 4.2A status | Required before capability expansion |
|---|---|---|
| External-network isolation test | implemented for Linux namespaces where supported, with predeclared versus unexpected egress classified by policy; no predeclared egress exists in 4.2A | Android/Linux/Windows/Web platform-specific evidence and application-level monitoring |
| Production test-hook exclusion | **runtime-verified in assembled release APK DEX**: production bridge method absent; instrumentation-only subclass preserved | physical-device validation and canonical bridge schema hardening |
| Project filesystem isolation | **runtime-verified on Linux bubblewrap for disposable research workloads** | Android filesystem mediation and physical-device evidence |
| Resource quotas | **partially runtime-verified**: S0 enforces CPU seconds, virtual memory and output-file size on Linux | platform parity, process-count enforcement and cancellation measurements |
| WebView bridge schema validation | existing structured bridge preserved; no expansion | canonical schema validation and hostile-message tests |
| Agent permission mediation | not implemented | expiring scoped grants, approval, revocation, cancellation, rollback |
| Audit privacy | not implemented | metadata-only default, encrypted opt-in diagnostics, retention/redaction tests |

## Release-hook decision

`MutationTestCheckpoints` is required by validated Phase 4.1 process-death instrumentation, but it is not part of the production JavaScript bridge. The production `OfflineAppJsBridge` exposes no `testCheckpointHit` method. Instrumentation subclasses the production bridge inside the Android test source set and adds the checkpoint method only there. `tools/verify_release_js_interface.py` inspects the assembled release APK DEX bytecode and fails if the test-only method or required production methods are incorrect. The release `MutationTestCheckpoints` shim remains inert as an additional fail-safe.

## S0 disposable containment decision

`tools/s0_containment.py` is the smallest enforceable Linux research containment harness. It uses bubblewrap with all namespaces unshared, a fresh process namespace, no network namespace access, parent-death termination, a disposable writable workspace, read-only runtime mounts and `prlimit` CPU, virtual-memory and output-file limits. It verifies positive workspace behavior and negative filesystem, network, memory, CPU, termination and cleanup behavior. Results distinguish `verified`, `failed` and `skipped`; exit 77 means unsupported and is not represented as containment evidence.

## Residual risks

1. S0 containment is Linux-specific and is not yet an Android application sandbox.
2. Linux process-count limits are not enforced because a per-user RLIMIT_NPROC value low enough for containment breaks namespace creation on shared CI hosts; CPU, memory and file-size limits are enforced, but fork-bomb containment remains incomplete.
3. Bubblewrap is a containment boundary only when user namespaces are available; unsupported environments must skip explicitly, never claim verification.
4. Network isolation currently proves namespace behavior on Linux, not Android application behavior.
5. Reproducibility infrastructure does not yet prove every artifact bit-for-bit reproducible.
