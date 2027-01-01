# Android performance baseline — Phase 4.2A

Machine-readable baseline and thresholds: `performance/baseline-android.json`.

## Device class and method

- Emulator: Android API 35, x86_64, Linux host.
- Build: unsigned debug APK from the accepted Phase 4.1 baseline.
- Startup: force stop, `adb shell am start -W`, record `TotalTime`; median and worst across repeated runs.
- Memory: `dumpsys meminfo` total PSS after launch.
- Package: byte size and SHA-256 of the exact APK.
- Workflow backup/restore baselines: exact-head Phase 4.1 CI artifacts at reviewed SHA `bf8aa6d1cd6ddc17466de78648e2178bdca62813`.

`tools/measure_android_baseline.py` reproduces startup/memory/package measurements. `tools/check_performance_regression.py` compares measurements with the pre-registered thresholds and requires an exact 40-character revision.

## Interpretation rule

Startup timing on an emulator is host- and emulator-state-sensitive. Repeated local measurements of the same bit-for-bit APK can vary beyond the 10% median guardrail when host load or boot state changes. Therefore:

1. comparisons must use matched emulator image, API, architecture, host state and measurement procedure;
2. artifact size/hash and memory must be reported beside timing;
3. a timing failure requires investigation, not silent threshold adjustment;
4. physical-device acceptance remains a later requirement and is not claimed here.

Repeated startup measurements in this session used the same accepted-baseline debug artifact (`032c14f26d8773742ea3f0d5372a4db846d64265a6eea4e6985262a7226dbbca`) and still varied with emulator/host state. The final 4.2A debug artifact is not claimed to be bit-for-bit identical because moving the debug-only test-hook source can affect debug metadata; exact-head CI must validate the final artifact.
