#!/usr/bin/env bash
# Constrained-environment controlled performance evidence. Baseline and candidate
# execute the exact same canonical measurement filter across equivalent cold controlled restarts.
set -euo pipefail
: "${HEAD_SHA:?exact tested revision is required}"

adb shell dumpsys meminfo | head -5 || true
bash tools/revalidate_phase41_baseline.sh constrained
bash tools/restart_controlled_emulator.sh 5556 1536
adb logcat -c 2>/dev/null || true
PERF_FILTER="$(bash tools/performance_matrix_filter.sh)"
bash tools/run_instrumented_with_benchmarks.sh \
  "-Pandroid.testInstrumentationRunnerArguments.class=$PERF_FILTER -Pandroid.testInstrumentationRunnerArguments.revision=$HEAD_SHA -Pandroid.testInstrumentationRunnerArguments.environment=constrained" \
  benchmark-results-constrained.csv constrained 10
