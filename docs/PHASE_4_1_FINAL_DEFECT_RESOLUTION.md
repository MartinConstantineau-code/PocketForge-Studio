# Phase 4.1 — Final Defect Resolution (Round 7)

Resolution tracker for the five confirmed findings. Checkpoint commits: F-04/F-05 at
the first round-7 push, F-01/F-02/F-03 at `f13594d`, benchmark matrix + interruption
completion at `00b2656`. CI evidence: see the final acceptance report for the exact
tested revisions — classifications here reflect implementation state, updated after
final CI inspection.

## F-01 — Older saves overwriting newer committed content (P0)

**Root cause.** Explicit workspace saves raced: the write operation of an earlier-initiated
save could complete after a later-initiated save, replacing its newer committed content.
UI revision checks governed only what the user saw — the persisted file itself had no
ordering guarantee.

**Correction.** Authoritative write ordering at the repository persistence layer:
- Every explicit save carries a monotonically increasing generation captured
  synchronously at user-intent time (never at coroutine scheduling time).
- Writes are serialized per (project, file) through process-wide mutexes shared by all
  repository instances.
- Inside the critical section, a write whose generation does not exceed the highest
  already-committed generation is SUPERSEDED: no filesystem effect, no draft mutation,
  no state mutation, no false success reporting.

**Regression tests.** `reversedSaveCompletionNeverResurrectsOlderRevision` strengthened
with direct filesystem reads, close/reopen and repository-recreation verification;
`threeOverlappingSavesLatestGenerationRemainsAuthoritative` (test B);
`olderSaveFailureAfterNewerSuccessNeverCorruptsCommittedContent` (test C); superseded
navigation covered by `supersededFileSwitchNeverDetachesNewerEditorSession` (test D).

**Test correction note.** The pre-round-7 assertion that revision B "must remain dirty"
was incorrect under correct semantics: once B's own explicit save commits and the user
has not typed since, the editor is legitimately CLEAN. The corrected test asserts the
actual guarantee — committed content is B on disk — rather than a dirty flag whose
correctness depended on completion order.

## F-02 — Migration startup ordering (P0)

**Root cause.** `migrateIfNeeded` executed destructive operations before the recovery
decision: retention cleanup ran first, the validated encrypted temporary destination
was deleted unconditionally, and recovery evidence was rewritten (overwriting
ACTIVATION_INTENT with COMPLETION_EVIDENCE_PENDING) — invalidating exactly the material
`recoverAmbiguousActivation` needed. Startup could then proceed into empty-database
creation beside recoverable data.

**Correction.** One authoritative startup coordinator (`DatabaseStartupCoordinator`):
recovery evaluation first (read-only evidence inspection → controlled completion or
unwind → explicit recovery-required halt), then legitimate migration, then Room
initialization, retention cleanup strictly last. Migration processing no longer deletes
the validated destination, no longer rewrites evidence, no longer performs retention
cleanup. The user-facing halt message no longer recommends reinstallation or data
clearing while recovery material is at risk.

**Regression tests.** Four startup-level tests drive the ACTUAL coordinator end-to-end
with at least two consecutive startup attempts each: interrupted activation completion,
ambiguous halt with material preservation across restarts, pre-activation unwind, fresh
install + intentional deletion. The helper-level round-6 tests remain as permanent
coverage. Remaining matrix variations (corrupted metadata permutations, sidecar files)
are covered by the helper matrix — documented honestly in KNOWN_LIMITATIONS.

## F-03 — WebView renderer instability (P0)

**Root cause — structural, evidence-supported.** Test WebViews were never destroyed:
81 instrumented tests created dozens of WebView instances that accumulated in the
process, each holding renderer resources. On the memory-constrained CI emulator the
renderer was terminated under memory pressure; the in-flight evaluation never
completed, surfacing as the 30-second timeout in `verifyRecoveryAfterProcessDeath`.
The five externally orchestrated checkpoints passed separately because they run in
dedicated fresh processes.

**Correction.** Deterministic WebView ownership in every test evaluation (created,
used, destroyed within the evaluation) plus `@After` destruction of HTML-workflow
WebViews. Production renderer-termination handling: `onRenderProcessGone` captures
diagnostics (crash vs system termination, pid, heap state), destroys the dead WebView
and recreates the runtime — durable operations reconcile transparently from encrypted
storage because pending operations never live in renderer memory.

**Regression tests.** `repeatedRuntimeCreationRemainsStable` — 15 create/exercise/destroy
cycles with persisted-retrieval verification. Two-independent-WebView concurrency and
the full-suite pass are the integration evidence.

## F-04 — Toggle acknowledgement validation (P1)

**Root cause.** Any nonempty string was accepted as a successful toggle outcome.
**Correction.** Resulting statuses validated against the native operation contract —
the toggle implementation can only produce `Open` or `Done`; anything else is
uncertain, evidence preserved. Regression: 12 new direct probes exercising the real
toggle/delete/clear pathways (the fractional-affected probe previously passed through
the add pathway for the wrong reason — the audit's test-quality finding). 26/26 probes
pass; 143/143 persistence checks preserved.

## F-05 — Benchmark evidence collection (P1)

**Root cause.** `grep -o 'BENCHCSV|[^\r]*'` — inside a shell-quoted grep basic regex,
`\r` is the letter 'r', so the character class excluded 'r' and truncated every
measurement field containing it (`100k-records` → `100k-`).

**Correction.** Structured Python collector: split-once extraction, CRLF/LF handling,
RFC 4180 CSV parsing and serialization, JSON artifact publication from the same
authoritative records, exact-revision validation (rejecting outdated revisions and the
literal `local` in CI), duplicate/conflict detection, diagnostics preservation,
file-channel fallback. The measurement writer now serializes with proper CSV quoting.
Collection executes even when unrelated tests fail; validation remains authoritative.

**Regression tests.** 19 collector tests (extraction, CRLF, unicode, commas in quoted
metadata, truncation, schema, revision, duplicates, numeric validation, CSV/JSON
agreement) running in CI preflight before any emulator job.
