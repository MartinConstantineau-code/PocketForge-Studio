# Process-Death Recovery

Phase 4.1 reliability closure (P0-03).

## Why process termination is a normal operating condition

Android may kill the application process at any time — memory pressure, user
action, system update. Every durable guarantee must survive it. Object recreation
(WebView rebuild, engine reopening) is NOT equivalent evidence and is never
represented as such: only the externally orchestrated test below terminates the
real process.

## Verification architecture

The test controller must survive the death of the application under test, so
orchestration lives on the host, not in the application process:

1. `tools/process_death_test.sh` drives two instrumentation phases over adb.
2. Phase 1 (`setupLeavesVerifiablePendingOperation`): a mutation commits natively
   while its acknowledgement is interrupted — the durable pending envelope in
   `_forge_pending` remains outstanding. Only the project id passes to phase 2.
3. The host runs `am force-stop`, then verifies the process is gone and later
   verifies the process identifier changed (a reused pid would invalidate the test).
4. Phase 2 (`verifyRecoveryAfterProcessDeath`): in the new process, the original
   operation identity is recovered from actual persisted application state — the
   `_forge_pending` ledger, never provided manually — the runtime is recreated
   through the production WebView pathway, and reconciliation must settle the
   envelope without duplicating the committed record.

## What guarantees this establishes

- Pending-operation identity survives genuine process termination.
- Reconciliation uses the original identity — never a replacement id.
- A committed mutation is never re-executed after recovery.
- An uncommitted mutation is resubmitted with its original identity, which
  exactly-once replay protection renders duplication-proof.
- Intentional identical operations remain supported (fingerprint distinction).

## Lifecycle coverage

Termination at every transaction boundary is safe by construction:

| Boundary | Recovery behaviour |
|---|---|
| Before pending persistence | Nothing submitted; user input still in the form; explicit retry |
| During pending persistence | Write outcome unknown → mutation never submitted; retry with original identity resolves (`identical` → proceed) |
| After pending persistence, before mutation | Envelope outstanding, no outcome → resubmitted with original identity on next launch |
| During mutation execution | Either committed (outcome found) or not (resubmission, replay-protected) |
| After commit, before ack | Envelope outstanding + outcome committed → finalized without re-execution |
| During finalization | Envelope may survive — next reconciliation finalizes idempotently |
| During reconciliation | Reconciliation is idempotent and re-runs on every runtime creation |

## Independent WebViews

`pendingOperationReconcilesAcrossWebViewRecreationWithoutDuplication` exercises two
genuine WebView instances (separate JavaScript contexts) with independent
destruction and recreation. Concurrent reconciliation is serialized by the native
exactly-once mechanism: whichever runtime resubmits first establishes the outcome;
the other's resubmission is a replay-protected no-op returning the original result.

## CI

The `encrypted-storage` workflow runs the orchestration as an independently
identifiable step after the main instrumentation suite.
