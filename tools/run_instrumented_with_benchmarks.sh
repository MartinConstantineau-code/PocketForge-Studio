#!/usr/bin/env bash
# Round-8 P1-04: reliable instrumentation + benchmark evidence wrapper.
# Executes the instrumented suite, captures its exit status, collects and validates
# benchmark evidence unconditionally, then propagates the original test outcome.
# Instrumentation results and benchmark validation independently affect the outcome.
GRADLE_ARGS="$1"
OUT_CSV="$2"
ENVIRONMENT="$3"
MIN_SCENARIOS="$4"

# Reinstalling the same application can preserve external-files benchmark output.
# Clear both file-channel artifacts before every independent collection so fallback
# evidence cannot mix rows from an earlier measurement matrix.
adb shell rm -f /sdcard/Android/data/com.aistudio.forgelocal.vqxkzn/files/benchmark-results.csv \
  /sdcard/Android/data/com.aistudio.forgelocal.vqxkzn/files/backup-memory-benchmark.csv 2>/dev/null || true

set +e
./gradlew :app:connectedDebugAndroidTest --no-daemon $GRADLE_ARGS
TEST_RC=$?
set -e

COLLECT_RC=0
export EXPECTED_REVISION="${EXPECTED_REVISION:-${HEAD_SHA:-${GITHUB_SHA:-}}}"
OUT_BASE="$(basename "$OUT_CSV" .csv)"
case "$OUT_BASE" in
  benchmark-results) DRIVER_JSON="benchmark-driver-environment.json" ;;
  benchmark-results-comparison) DRIVER_JSON="benchmark-comparison-driver-environment.json" ;;
  benchmark-results-constrained) DRIVER_JSON="benchmark-constrained-driver-environment.json" ;;
  *) DRIVER_JSON="$OUT_BASE-driver-environment.json" ;;
esac
python3 tools/write_android_driver_environment.py "$DRIVER_JSON" "$EXPECTED_REVISION" "$ENVIRONMENT" || COLLECT_RC=1
python3 tools/collect_benchmark_evidence.py "$OUT_CSV" "$ENVIRONMENT" || COLLECT_RC=$?
if [ -f "$OUT_CSV" ]; then
EXPECTED_REVISION="$EXPECTED_REVISION" EXPECTED_ENVIRONMENT="$ENVIRONMENT" bash tools/validate_benchmark_csv.sh "$OUT_CSV" "$MIN_SCENARIOS" || COLLECT_RC=1
  cat "$OUT_CSV"
fi
# Round-10 Stage A: permanent test-discovery protection. Applies to FULL-suite runs only —
# filtered benchmark runs legitimately execute a subset. Detects initialization failures,
# missing classes, undiscovered methods, inventory reductions and unjustified skips.
DISCOVERY_RC=0
case "$GRADLE_ARGS" in
  *RunnerArguments.class=*) : ;;  # filtered run — inventory check not applicable
  *)
    python3 tools/check_test_discovery.py app/build/outputs/androidTest-results tools/test_inventory_baseline.txt || DISCOVERY_RC=$?
    ;;
esac
if [ "$TEST_RC" -ne 0 ]; then exit "$TEST_RC"; fi
if [ "$DISCOVERY_RC" -ne 0 ]; then exit "$DISCOVERY_RC"; fi
exit "$COLLECT_RC"
