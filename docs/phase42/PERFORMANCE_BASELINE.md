# Android performance baseline — Phase 4.2A

Machine-readable baseline and pre-registered thresholds: `performance/baseline-android.json`.

## Device class and method

- Emulator class: Android API 35, x86_64, Linux host.
- Registered emulator configuration: 480x800 screen, 240 dpi, 512 MiB RAM, 4 cores, Google APIs image. The CI emulator runner is configured to match this environment because startup timing is host- and emulator-state-sensitive.
- Build: unsigned debug APK.
- Startup: force stop, `adb shell am start -W`, record `TotalTime`; median and worst across exactly five repetitions.
- Memory: `dumpsys meminfo` total PSS after launch.
- Package: byte size and SHA-256 of the exact APK.
- Streaming backup memory: one unmeasured initialization export, then exactly five complete measured exports per required row count. The initialization run matches the accepted full-suite measurement context, where backup and cryptography paths had already executed before memory scenarios. Aggregate evidence is the median repetition; every individual repetition is also published and worst-repetition gates are enforced. Export duration is timed without memory-sampler overhead. Managed heap is sampled after completed collections so allocation garbage is not represented as live workload memory; native heap, total RSS and post-GC retention remain mandatory corroborating evidence.
- Full backup/restore workflow baselines: exact-head Phase 4.1 CI artifacts at reviewed SHA `bf8aa6d1cd6ddc17466de78648e2178bdca62813`. These end-to-end workflow rows remain single complete functional runs in Phase 4.2A; the repetition expansion applied to startup and streaming memory does not claim to make them repeated measurements.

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

The validators reject stale, missing, malformed, mismatched, nonfinite or nonnumeric evidence. They validate the exact 40-character reviewed head SHA, measurement schema version, device class, build configuration, required repetition count, metadata, APK digest and monotonic median/worst relationships. Streaming-memory regression evidence must contain exactly five repetitions for duration, managed-heap increase and RSS increase; the aggregate fields must equal the repetition medians. The unchanged pre-registered median thresholds remain enforced, and additional 120%-of-baseline worst-repetition thresholds are enforced without weakening those medians. Negative-control tests prove stale evidence, malformed evidence, threshold regressions, missing repetitions, aggregate/repetition mismatches, worst-repetition regressions and nonfinite values are rejected.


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

Startup evidence uses `pocketforge.android.performance/v1` with schema version 2. Workflow evidence uses the CSV/JSON schema enforced by `tools/validate_downloaded_artifact.py`, including exact revision, environment, device metadata, repetition fields and validation status. Schema additions must be additive or given a new schema version; consumers must reject unsupported or malformed versions rather than guessing.

## Interpretation rule

Startup timing and RSS on an emulator are host-, emulator-state- and memory-pressure-sensitive. Historical exact-head Phase 4.1 workflow artifacts showed materially different single-run RSS and managed-occupancy values even when code did not change; single-run comparisons were therefore not reliable regression evidence. The corrective methodology uses repeated measurements and median/worst statistics rather than silently widening thresholds. RSS still includes transient resident and reclaimable pages, so it is corroborating evidence rather than a precise live-object measurement; native heap and post-GC retention must be evaluated with it. Therefore:

1. comparisons must use the registered emulator configuration, API, architecture, host state and measurement procedure;
2. artifact size/hash and memory must be reported beside timing;
3. a timing failure requires investigation, not silent threshold adjustment;
4. physical-device acceptance remains a later requirement and is not claimed here.

The pre-registered median thresholds were not weakened in the corrective pass. Worst-repetition limits are additional, not replacements. When repeated evidence exposed fixed transient-memory churn in the platform PBKDF2 provider, the corrective change replaced that implementation with Bouncy Castle's allocation-stable PKCS5S2 implementation rather than loosening limits; independently generated ASCII and Unicode backup-container fixtures verify compatibility. If CI exposes a systematic environment mismatch, the required correction is to match the registered environment, improve the implementation or document the blocker honestly, not to loosen the acceptance limits. Full backup/restore workflow duration repetition expansion remains a residual measurement limitation and is not represented as complete.
