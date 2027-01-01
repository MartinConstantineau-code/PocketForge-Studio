#!/usr/bin/env bash
# Standard-environment encrypted-storage regression and performance evidence.
# Kept as one shell program because android-emulator-runner does not reliably
# preserve shell state across script lines; a failed intermediate step must fail
# closed rather than allowing a later command to hide it.
set -euo pipefail
: "${HEAD_SHA:?exact tested revision is required}"

# Revalidate the accepted Phase 4.1 production baseline first on this exact
# emulator, using only the committed measurement instrumentation overlay.
bash tools/revalidate_phase41_baseline.sh standard
bash tools/restart_controlled_emulator.sh 5554 2048
adb logcat -G 4M 2>/dev/null || true
adb logcat -c 2>/dev/null || true

# Controlled performance matrix: candidate uses exactly the same test filter/order
# as the revalidated accepted baseline and runs immediately after it, before the
# long full suite can change emulator state. This artifact is the comparison input.
PERF_FILTER="$(bash tools/performance_matrix_filter.sh)"
adb logcat -c 2>/dev/null || true
bash tools/run_instrumented_with_benchmarks.sh \
  "-Pandroid.testInstrumentationRunnerArguments.class=$PERF_FILTER -Pandroid.testInstrumentationRunnerArguments.revision=$HEAD_SHA -Pandroid.testInstrumentationRunnerArguments.environment=standard" \
  benchmark-results-comparison.csv standard 10

# Full suite: preserves all Phase 4.1 regression coverage. Restarting again keeps
# this independent candidate evidence free of accumulated controlled-matrix state.
bash tools/restart_controlled_emulator.sh 5554 2048
adb logcat -c 2>/dev/null || true
bash tools/run_instrumented_with_benchmarks.sh \
  "-Pandroid.testInstrumentationRunnerArguments.revision=$HEAD_SHA -Pandroid.testInstrumentationRunnerArguments.environment=standard" \
  benchmark-results.csv standard 10
