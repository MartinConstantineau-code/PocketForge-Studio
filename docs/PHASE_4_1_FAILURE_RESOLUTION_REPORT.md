# Phase 4.1 — Round-6 Critical Failure Resolution Report

Failure-driven corrective execution against the round-6 audit. Stage checkpoints:
A+B at `6ca9668`, C batch 1 at `1069713`, C batch 2 at `9629f12`.

## Stage A — Confirmed failure resolution

### A-01 — Workspace preservation lifecycle test

**Root cause.** The test constructed a path containing a literal `${restored.id}`
interpolation artifact (a heredoc escaping defect), so the binary verification read a
nonexistent path. **Correction.** Actual identifier resolution via string concatenation;
lifecycle extended with production proposal acceptance/rejection steps per the mandated
13-step sequence. **Classification:** corrected, CI verification pending.

### A-02 — Legitimate AI modification rejection

**Root cause — confirmed by reproduction.** The binding scanner matched ANY occurrence
of `createRuntime` and searched forward for parentheses/braces: the embedded production
runtime's own `function createRuntime(config) {` declaration was misclassified as an
executable initialization, producing an unresolved binding that conservatively rejected
every candidate inlining the runtime — including unchanged applications and CSS-only edits.

**Correction.** Structural distinction: function declarations (preceded by `function`)
and non-call references (no immediately-following parenthesis) are never bindings;
only genuine initialization calls are scanned. Positive control (unchanged application
accepted), CSS-only acceptance and reassignment rejection all verified in the permanent
regression test `embeddedRuntimeDeclarationNeverBlocksLegitimateEdits` — including the
audit requirement that negative tests are meaningless without a positive control.

### A-03 — Process-death infrastructure

**Root cause.** The fresh emulator never had the APKs explicitly installed (the job
depended on installation by an earlier step), and the workflow invoked the orchestration
script twice. **Correction.** Verified installation preamble: boot confirmation, serial
resolution, explicit install of both APKs, package and instrumentation registration
checks, readiness probe, diagnostics preservation on failure (phase outputs, logcat,
process state, readiness evidence). Duplicate invocation removed.

### A-04 — Operation payload mismatch

**Root cause.** The phase-1 fixture persisted a stripped title-only payload while the
production runtime reconstructs full payloads with explicit defaults; the native
comparison used raw serialized strings, so property ordering or default expansion read
as conflict. **Correction.** Fixture uses the exact production shape; native comparison
is now canonical-semantic (sorted keys, normalized values) — equivalent payloads with
different ordering are identical, genuinely different intents remain conflicts.

### A-05 — Benchmark artifact collection

**Root cause — determined.** Instrumentation teardown uninstalls the application,
wiping its external-files directory before the collection step ran: the writer had
succeeded (visible in instrumentation logs) but the evidence was destroyed with the
sandbox. **Correction.** Primary evidence channel is now machine-readable logcat
records (`BENCHCSV|`), which survive uninstall; the file channel is secondary.
Collection failure hard-fails; no placeholders.

## Stage B — Reproduced production defects

- **B-01**: rejection codes restricted to the recognized authoritative set
  (`validation/database/storage/unavailable/conflict`); future or unknown codes are
  uncertain — evidence preserved.
- **B-02**: value domains enforced — record ids integer, finite, positive, within
  JavaScript safe-integer range; affected counts non-negative integers; statuses
  non-empty strings.
- **B-03**: protocol version validation across preparation, acknowledgement, outcome
  lookup and reconciliation — unsupported versions never authorize submission,
  resubmission, finalization or evidence deletion.
- **B-04**: permanent probe suite `tools/js_tests/protocol_probes.test.js` — the audit's
  reference probes plus additional domain probes, **14/14 passing** (independent
  reproductions had shown 5/10 before corrections).

## Stage C — Reliability completion (in progress)

- **C-01**: controlled recovery completes interrupted activations (validated destination
  survives) or unwinds them (original aside survives); genuinely ambiguous migration
  halts startup recovery-required — never a silent empty replacement, never resurrection;
  fresh install and proven intentional deletion proceed legitimately. 4 instrumented tests.
- **C-02**: post-suspension revalidation before editor detachment + deterministic
  superseded-switch test.
- **C-03**: genuine reversed-completion save-ordering test with deterministic barriers.
- **C-04**: rollback/activation mutual exclusion made process-wide across repository
  instances.
- **C-05**: benchmark validator confirms the required scenario inventory, exact tested
  revision, non-empty ABI, valid API/heap ranges, measurement sanity, no duplicates.
- **C-07**: save-failure and editor recovery messages extracted to en/fr-CA resources.
