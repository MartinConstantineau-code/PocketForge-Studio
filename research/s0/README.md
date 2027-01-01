# S0 research containment environment

S0 is the lowest-capability containment tier. It exists so future generated-code, dependency, toolchain and agent experiments can be tested without granting host authority by default.

## Containment invariants

1. No credentials, production project databases or user secrets are present.
2. Network access is denied unless an experiment explicitly requires and documents a controlled egress exception.
3. File access is confined to a disposable workspace.
4. No generated or agent-controlled process may alter its own permissions.
5. Resource limits and cancellation behavior are measured before any expanded capability is exposed.
6. Test hooks and diagnostics must be absent or inert in release artifacts.
7. A feature flag can hide incomplete work but is never the security boundary.

## Current Phase 4.2A implementation

`tools/s0_containment.py` implements the first disposable execution harness on Linux. It uses bubblewrap with all namespaces unshared, a fresh process namespace, no network namespace access, parent-death termination, a disposable writable workspace, read-only runtime mounts and enforced CPU, virtual-memory and output-file limits. It produces `build/s0-containment.json` with explicit positive and negative evidence.

The harness verifies:

- workspace writes succeed inside the disposable root;
- host canary files, `/etc/passwd` and the real home directory are not visible;
- writes to read-only system locations are denied;
- outbound TCP connection attempts fail inside the namespace;
- memory over-allocation is denied;
- CPU-bound work is terminated by the configured limit;
- a still-running workload is terminated when the harness timeout expires;
- temporary workspaces are removed after execution.

Result status is explicit: `verified`, `failed` or `skipped`. Exit code `77` means the host cannot support the mandatory containment mechanism and no containment result is claimed.

## Known limitation

Linux process-count limits are not enforced in this milestone because a per-user `RLIMIT_NPROC` low enough to contain fork bombs breaks namespace creation on shared CI hosts. CPU, memory and output-file limits are enforced, but fork-bomb containment remains incomplete and must not be claimed.

## Deferred prerequisites

S0 does not yet execute arbitrary generated applications, provide Android sandbox execution, mediate project files through a production capability service, enforce syscall filtering beyond bubblewrap namespace isolation or implement agent approval checkpoints. Those remain prerequisites for expanded agent/generated-code capabilities in later milestones.
