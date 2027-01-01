# Process-Death Recovery Verification (round 5)

## Design

Genuine mid-operation process death is verified by host orchestration, never simulated
inside the test process. `tools/process_death_test.sh` implements a three-phase
externally orchestrated design per checkpoint:

1. **Phase 1 — suspend inside the active operation.** The application executes the real
   production persistence/mutation path with a test checkpoint armed
   (`MutationTestCheckpoints`). When the operation reaches the checkpoint — inside the
   genuine implementation, never a replacement — it writes a readiness file containing
   the checkpoint name, its own process id and a timestamp, then suspends permanently.
   The database engine stays open; the operation never returns.
2. **Host verification and force-stop.** The host waits for the readiness file, parses
   it with a proper JSON parser (python3 — never regexes, which can capture digits from
   property names), validates a positive-integer PID, confirms the live process matches
   the app-recorded PID, then force-stops the application and confirms the process is
   gone. Missing, malformed or contradictory evidence FAILS the verification — warnings
   are never accepted as evidence.
3. **Phase 2 — relaunch and recovery verification.** The application relaunches, records
   its new process id (verified positive, distinct from the suspended one), and executes
   the production reconciliation pathway. Per-checkpoint expectations are verified
   against actual persisted state.

## Checkpoint matrix

| Checkpoint | Expected after relaunch |
|---|---|
| before pending persistence | no envelope, no record, nothing to reconcile |
| after pending persistence | envelope present, zero committed; reconciliation converges to exactly one |
| before mutation | same — atomic rollback inside the engine |
| during transaction | same — uncommitted transaction rolled back by SQLite |
| after commit before acknowledgement | exactly one committed record survives; no duplication on reconciliation |

Not instrumented as suspension points (documented limitation): during acknowledgement
handling, before finalization, during reconciliation — these execute inside the
JavaScript runtime rather than native code; their recovery behavior is covered by the
reconciliation replay test matrix instead. The checkpoints suspend execution for
testing but never replace the actual persistence or transaction implementation —
disarmed, a checkpoint is a single reference comparison.

## PID verification

Process identity is verified by the application recording `android.os.Process.myPid()`
into JSON evidence at each phase; the host parses with a real JSON parser, validates
positive integers, cross-checks the live process list, and requires the post-relaunch
PID to differ from the suspended one. Regex extraction of digits from raw output is
prohibited: it can capture digits from property names (the round-4 `processIdPhase2` defect).
