# Phase 4.1 — Final Reliability and Acceptance Closure (round 5)

This document is the historical closure record for the round-5 assignment. Its original
statement that PR #7 remained open and unmerged is now superseded: PR #7 was merged at
`4b2c1125e3acce79b852e1a332aebf6195fe8dd4` after exact-head CI passed at reviewed head
`bf8aa6d1cd6ddc17466de78648e2178bdca62813` (run `53070922167`). The current acceptance
record is `docs/phase42/PHASE_4_1_ACCEPTANCE_RECORD.md`.

## Scope closure summary

| Finding | Resolution | Evidence |
|---|---|---|
| P0-01 strict transaction protocol validation | VERIFIED | 143/143 JS contract tests incl. 10 round-5 cases; before/after demonstration 126/17 pre-fix |
| P0-02 genuine mid-operation process death | VERIFIED (5 checkpoints) | host-orchestrated matrix `tools/process_death_test.sh`; PROCESS_DEATH_RECOVERY.md |
| P0-03 editor concurrency | VERIFIED (documented partial-determinism) | deterministic suspension test + structural serialization |
| P0-04 migration evidence | VERIFIED | positive-evidence hierarchy + negative/positive instrumented tests |
| P1-01 atomic rollback eligibility | VERIFIED | atomic conditional SQL + per-project mutex |
| P1-02 AI validation | VERIFIED | missing assertion added; defect reproduced pre-fix; integration workflow test executes the runtime |
| P1-03 benchmark collection repair | VERIFIED | hard-failure recording + schema validation gate in CI |
| P1-04 performance matrix | PARTIALLY VERIFIED | parameterized 1k/10k/100k + 100MB + 10-project; coverage table in KNOWN_LIMITATIONS |
| P1-05 workspace preservation lifecycle | VERIFIED | mandated fixture lifecycle test, byte-exact |
| P1-06 bilingual recovery communication | VERIFIED (editor recovery paths) | string resources en/fr-CA; hardcoded English removed |

## Closing CI evidence

Final exact-head run `53070922167` passed at reviewed head
`bf8aa6d1cd6ddc17466de78648e2178bdca62813` with 110/110 instrumented tests, validated
standard and constrained benchmark artifacts, required memory rows, 9/9 mid-operation
and 7/7 mid-restoration process-death checkpoints. PR #7 was then merged on `main` as
`4b2c1125e3acce79b852e1a332aebf6195fe8dd4`.

## Self-audit defect list (round 5)

1. AI integration workflow test initially used a nonexistent promise-based runtime API —
   self-caught pre-CI, corrected to the synchronous contract.
2. Validator correction initially over-restricted positional matching, breaking
   legitimate renames — root-caused and corrected; the shared-name reassignment check
   is the correct guard because positional matching requires pair equality and can
   never misroute data.
3. The interrupted-migration regression test encoded the prohibited premise round 5
   eliminates — corrected with documented justification; replacement negative test added.
4. Migration evidence-hierarchy edit initially unbalanced braces breaking compilation —
   caught by compile check before push validation, fixed.

## Prohibited-shortcut review

No assertions weakened; no tests removed for green CI (one incorrect test corrected with
documented justification); no unknown outcomes treated as confirmed; no interruption
claimed for completed operations (the round-5 checkpoint design exists precisely because
round 4 did that); no application-object recreation represented as process termination;
no placeholder benchmark artifacts (the placeholder generation was found and removed);
no missing artifacts treated as success (collection failure now fails the job); no
documentation redefinition of unresolved requirements; no test-only implementations
replacing production behavior (checkpoints suspend but never replace the implementation).
