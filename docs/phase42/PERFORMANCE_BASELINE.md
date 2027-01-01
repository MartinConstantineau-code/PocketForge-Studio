# Android performance baseline — Phase 4.2A

Machine-readable baseline and pre-registered thresholds: `performance/baseline-android.json`.

## Device class and method

- Emulator class: Android API 35, x86_64, Linux host.
- Startup emulator configuration: 480x800 screen, 240 dpi, 512 MiB RAM, 4 cores, API 35 x86_64. Encrypted-storage standard evidence uses an explicit 2048 MiB API 35 x86_64 emulator configuration (validated in the 1800–4096 MB host-visible tolerance range); constrained evidence uses a separate explicit 1536 MiB emulator (validated in the 1400–1700 MB host-visible range). Baseline and candidate are always measured back-to-back in the same job/environment.
- Build: unsigned debug APK.
- Startup: install, perform one unrecorded priming launch, force-stop, then record only genuine `TotalTime` process-cold starts with `adb shell am start -W`; median and worst across exactly five repetitions. `WaitTime` is never substituted when API 35 reports `LaunchState UNKNOWN`.
- Memory: `dumpsys meminfo` total PSS after launch.
- Package: byte size and SHA-256 of the exact APK.
- Streaming backup memory: one unmeasured initialization export, then exactly five complete measured exports per required row count. The initialization run matches the accepted full-suite measurement context, where backup and cryptography paths had already executed before memory scenarios. Aggregate evidence is the median repetition; every individual repetition is also published and worst-repetition gates are enforced. Export duration is timed without memory-sampler overhead. Managed occupancy is sampled continuously and independently of GC waits; a separately labelled managed-live sample is recorded only when a requested garbage collection is confirmed to have completed. Native heap and total RSS are sampled independently; post-GC retention remains mandatory corroborating evidence.
- Full backup/restore workflow baselines: the accepted Phase 4.1 production baseline at merge SHA `4b2c1125e3acce79b852e1a332aebf6195fe8dd4` is re-measured with the same three-complete-cycle v2 protocol before the candidate executes. A committed measurement-only instrumentation overlay is applied to a disposable worktree of the accepted baseline; the production baseline code is otherwise unchanged. Baseline and candidate artifacts are independently validated after download and compared machine-readably in both standard and constrained emulator environments.


## Accepted-baseline revalidation protocol

The accepted Phase 4.1 baseline is not compared from stale v1 artifacts. CI performs this ordered protocol on each emulator environment:

1. fetch the exact accepted merge commit `4b2c1125e3acce79b852e1a332aebf6195fe8dd4` into a disposable worktree;
2. verify the SHA-256 of `tools/benchmarking/phase41-measurement-v2-backport.patch` before use;
3. apply that patch only to the disposable baseline worktree. It changes benchmark instrumentation and memory sampling, not production backup behavior;
4. execute the required streaming-memory, negative-control and full backup/restore repetition matrix using the baseline SHA as evidence revision;
5. clear instrumentation output state, execute the candidate at the exact reviewed head on the same emulator job and controlled configuration;
6. independently validate both published artifact sets after download, including exact revisions, schema, environment metadata, repetitions, finite values, majority-confirmed GC/sample accounting, CSV/JSON equivalence and host-adb environment metadata recorded independently of the application process;
7. emit revision-bound `phase41-baseline-candidate-comparison` artifacts with per-metric backup/memory deltas and ratios, plus a same-job startup comparison artifact.

The overlay digest is pinned in `tools/revalidate_phase41_baseline.sh`; a mismatch is a hard failure. Standard and constrained artifacts are validated under their own RAM/environment contracts. Constrained numerical thresholds must be explicitly registered before constrained comparison is treated as successful; absence of those thresholds is a failure, not an implicit pass.

## CI enforcement

`flutter-android-smoke` now measures the assembled production debug APK inside the emulator job and validates it with:

```bash
python3 tools/check_performance_regression.py build/phase42-performance-current.json \
  --startup-only --expected-revision "$HEAD_SHA"
```

The encrypted-storage job validates downloaded workflow benchmark artifacts with:

```bash
python3 tools/check_workflow_performance_regression.py \
  benchmark-results.csv benchmark-results-memory.csv \
  --expected-revision "$HEAD_SHA" --environment standard
```

The validators reject stale, missing, malformed, mismatched, nonfinite or nonnumeric evidence. They validate the exact 40-character reviewed head SHA, measurement schema version, controlled device/API/ABI/RAM/heap metadata, build configuration, required repetition count, APK digest, monotonic median/worst relationships and agreement with independently host-recorded driver metadata. Streaming-memory regression evidence must contain exactly five repetitions for every duration, peak and retention metric; the aggregate fields must equal the repetition medians. The pre-registered median thresholds remain enforced, and additional worst-repetition thresholds are enforced without weakening those medians. The initial v2 registrations are explicitly bootstrap registrations and must be reconciled to controlled same-job baseline evidence before final acceptance rather than silently treated as v1-equivalent values. Negative-control tests prove stale evidence, malformed evidence, threshold regressions, missing repetitions, aggregate/repetition mismatches, worst-repetition regressions and nonfinite values are rejected.


## Registration procedure for new capabilities and hosts

Before a candidate implementation is compared, the owning milestone must register the measurement in the milestone acceptance document and, where machine validation applies, in the machine-readable baseline artifact. Registration must happen before the comparison and must include:

1. metric name, unit, workload, exact input/data class and correctness requirement;
2. host or device class, OS/API/ABI/browser, memory, storage and build configuration;
3. repetition count, aggregation rule, median regression limit, worst-repetition limit and maximum tolerated environmental variance;
4. hard failure conditions independent of averages, including corruption, data loss, deadlock, missing evidence, incorrect revision or inability to cancel;
5. artifact schema version, required companion metadata and whether failure blocks the capability or the entire milestone;
6. the isolated exploratory baseline source when no accepted baseline exists, frozen before a separate candidate implementation is tested.

Threshold changes require recorded justification and explicit founder approval before comparison. Correctness, security, privacy and data-integrity failures cannot be traded away.

## Mandatory-versus-optional performance gate matrix

| Gate | 4.2A classification | Evidence rule |
|---|---|---|
| exact revision/device/build/schema validation | mandatory now | stale, malformed, missing or mismatched evidence fails CI |
| accepted Android startup/package/PSS baseline | mandatory now | measured in controlled emulator CI on every exact head |
| accepted streaming backup memory/duration baseline | mandatory now | five repetitions, median consistency, median and worst thresholds in standard controlled environment |
| existing backup/restore workflow baseline | mandatory now | exact-head standard workflow evidence passes registered thresholds |
| buffering negative control | mandatory now | must remain detectably outside streaming memory behavior |
| Android physical-constrained/reference devices | mandatory before user-ready mobile claims, deferred after 4.2A | emulator evidence is never relabeled physical-device evidence |
| new host/capability budgets | mandatory before the candidate comparison in that later milestone | registered using the procedure above; not retroactively tuned |
| additional exploratory measurements | optional | may inform design but cannot substitute for mandatory gates |

## Versioned evidence schema

Startup evidence uses `pocketforge.android.performance/v2` with schema version 2. Workflow evidence uses the CSV/JSON schema enforced by `tools/validate_downloaded_artifact.py`, including exact revision, environment, device metadata, repetition fields and validation status. Schema additions must be additive or given a new schema version; consumers must reject unsupported or malformed versions rather than guessing.

## Interpretation rule

Startup timing and RSS on an emulator are host-, emulator-state- and memory-pressure-sensitive. Historical exact-head Phase 4.1 workflow artifacts showed materially different single-run RSS and managed-occupancy values even when code did not change; single-run comparisons were therefore not reliable regression evidence. The corrective methodology uses repeated measurements and median/worst statistics rather than silently widening thresholds. RSS still includes transient resident and reclaimable pages, so it is corroborating evidence rather than a precise live-object measurement; native heap and post-GC retention must be evaluated with it. Therefore:

1. comparisons must use the registered emulator configuration, API, architecture, host state and measurement procedure;
2. artifact size/hash and memory must be reported beside timing;
3. a timing failure requires investigation, not silent threshold adjustment;
4. physical-device acceptance remains a later requirement and is not claimed here.

The established guardrail ratios are preserved: no more than 10% median regression or 20% worst-repetition regression unless a stricter metric-specific limit applies, and the hard streaming memory/retention budgets were not loosened. Absolute v1 timing/occupancy numbers are not falsely carried forward as if they measured the same v2 signal. Instead, the accepted baseline is re-measured under the identical v2 protocol and the same guardrail ratios are applied to that revalidated baseline. This is a measurement correction, not permission for implementation regression. Worst-repetition limits are additional, not replacements. When repeated evidence exposed fixed transient-memory churn in the platform PBKDF2 provider, the corrective change replaced that implementation with Bouncy Castle's allocation-stable PKCS5S2 implementation rather than loosening limits; independently generated ASCII and Unicode backup-container fixtures verify compatibility. If CI exposes a systematic environment mismatch, the required correction is to match the registered environment, improve the implementation or document the blocker honestly, not to loosen the acceptance limits. The original single-run Phase 4.1 artifacts are retained as historical provenance only; v2 acceptance uses the revalidated identical-protocol baseline rather than treating those older values as directly comparable.
