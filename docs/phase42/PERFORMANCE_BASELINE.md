# Android performance baseline — Phase 4.2A

Machine-readable baseline and pre-registered thresholds: `performance/baseline-android.json`.

## Device class and method

- Emulator class: Android API 35, x86_64, Linux host.
- Registered emulator configuration: 480x800 screen, 240 dpi, 512 MiB RAM, 4 cores, Google APIs image. The CI emulator runner is configured to match this environment because startup timing is host- and emulator-state-sensitive.
- Build: unsigned debug APK.
- Startup: force stop, `adb shell am start -W`, record `TotalTime`; median and worst across exactly five repetitions.
- Memory: `dumpsys meminfo` total PSS after launch.
- Package: byte size and SHA-256 of the exact APK.
- Workflow backup/restore baselines: exact-head Phase 4.1 CI artifacts at reviewed SHA `bf8aa6d1cd6ddc17466de78648e2178bdca62813`.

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

The validators reject stale, missing, malformed, mismatched, nonfinite or nonnumeric evidence. They validate the exact 40-character reviewed head SHA, measurement schema version, device class, build configuration, required repetition count, metadata, APK digest and monotonic median/worst relationships. Negative-control tests prove stale evidence, malformed evidence, threshold regressions and nonfinite values are rejected.

## Interpretation rule

Startup timing on an emulator is host- and emulator-state-sensitive. Repeated local measurements of materially identical artifacts can vary beyond the 10% median guardrail when host load or emulator boot state changes. Therefore:

1. comparisons must use the registered emulator configuration, API, architecture, host state and measurement procedure;
2. artifact size/hash and memory must be reported beside timing;
3. a timing failure requires investigation, not silent threshold adjustment;
4. physical-device acceptance remains a later requirement and is not claimed here.

The pre-registered thresholds were not weakened in the corrective pass. If CI exposes a systematic environment mismatch, the required correction is to match the registered environment or document the blocker honestly, not to loosen the acceptance limits.
