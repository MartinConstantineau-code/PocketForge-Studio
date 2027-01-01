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

This milestone establishes the documentation and executable network-isolation probe only:

```bash
python3 tools/offline_network_isolation_test.py baseline
tools/offline_network_isolation_test.sh
```

The shell probe creates a real Linux network namespace where supported and proves that external TCP connectivity is absent inside it. Exit code `77` means the host cannot create namespaces and no offline result is claimed. It does not simulate isolation.

## Not yet implemented

S0 does not yet include filesystem mediation, syscall filtering, CPU/memory cgroup enforcement, generated-process lifecycle management, agent approval checkpoints or Android sandbox execution. Those remain prerequisites for expanded agent/generated-code capabilities in later milestones.
