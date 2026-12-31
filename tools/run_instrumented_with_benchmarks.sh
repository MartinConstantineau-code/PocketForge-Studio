#!/usr/bin/env bash
# Round-8 P1-04: reliable instrumentation + benchmark evidence wrapper.
# Executes the instrumented suite, captures its exit status, collects and validates
# benchmark evidence unconditionally, then propagates the original test outcome.
# Instrumentation results and benchmark validation independently affect the outcome.
GRADLE_ARGS="$1"
OUT_CSV="$2"
ENVIRONMENT="$3"
MIN_SCENARIOS="$4"

set +e
./gradlew :app:connectedDebugAndroidTest --no-daemon $GRADLE_ARGS
TEST_RC=$?
set -e

COLLECT_RC=0
python3 tools/collect_benchmark_evidence.py "$OUT_CSV" "$ENVIRONMENT" || COLLECT_RC=$?
if [ -f "$OUT_CSV" ]; then
  EXPECTED_REVISION="${GITHUB_SHA:-}" bash tools/validate_benchmark_csv.sh "$OUT_CSV" "$MIN_SCENARIOS" || COLLECT_RC=1
  cat "$OUT_CSV"
fi
if [ "$TEST_RC" -ne 0 ]; then exit "$TEST_RC"; fi
exit "$COLLECT_RC"
