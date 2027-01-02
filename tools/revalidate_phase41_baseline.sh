#!/usr/bin/env bash
# Re-measure the accepted Phase 4.1 production baseline with the corrective
# measurement-only v2 instrumentation overlay. The overlay is applied to a
# disposable worktree; the reviewed candidate checkout is never rewritten.
set -euo pipefail

ENVIRONMENT="${1:-standard}"
if [ "$ENVIRONMENT" != "standard" ] && [ "$ENVIRONMENT" != "constrained" ]; then
  echo "usage: $0 [standard|constrained]" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BASELINE_SHA="4b2c1125e3acce79b852e1a332aebf6195fe8dd4"
PATCH_FILE="$ROOT/tools/benchmarking/phase41-measurement-v2-backport.patch"
PATCH_SHA256="470e7652a5a6c4c1f5cf6a5347819fc3e1eac274f609a7dc29f30558dd7f60ce"
WORKTREE="${RUNNER_TEMP:-/tmp}/pocketforge-phase41-baseline-measurement"
OUT_CSV="$ROOT/phase41-baseline-${ENVIRONMENT}-benchmark-results.csv"

actual_patch_hash="$(sha256sum "$PATCH_FILE" | awk '{print $1}')"
if [ "$actual_patch_hash" != "$PATCH_SHA256" ]; then
  echo "baseline measurement overlay digest mismatch: $actual_patch_hash" >&2
  exit 1
fi
if git -C "$ROOT" worktree list --porcelain | grep -Fqx "worktree $WORKTREE"; then
  git -C "$ROOT" worktree remove --force "$WORKTREE"
else
  rm -rf "$WORKTREE"
fi
if ! git -C "$ROOT" cat-file -e "$BASELINE_SHA^{commit}" 2>/dev/null; then
  git -C "$ROOT" fetch --depth=1 origin "$BASELINE_SHA"
fi
git -C "$ROOT" worktree add --detach "$WORKTREE" "$BASELINE_SHA" >/dev/null
cd "$WORKTREE"
git apply --check "$PATCH_FILE"
git apply "$PATCH_FILE"
# Prove that the applied overlay is exactly the reviewed measurement-only patch:
# reversing it must restore a clean accepted-baseline worktree.
git apply --reverse --check "$PATCH_FILE"

if java -version 2>&1 | grep -Eq 'version "21\.'; then
  # The accepted measurement baseline uses the Java 21 toolchain already installed.
  # Removing only the optional download resolver avoids a Plugin Portal failure mode;
  # baseline production source and the selected Java toolchain remain unchanged.
  grep -Fx 'plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }' settings.gradle.kts >/dev/null
  sed -i '/^plugins { id("org\.gradle\.toolchains\.foojay-resolver-convention") version "1\.0\.0" }$/d' settings.gradle.kts
fi

# The accepted baseline is an environmental control, not a candidate acceptance
# target. Collect its exact production measurements without enforcing candidate-only
# memory budgets; strict schema, repetition, environment and revision validation still
# applies to every emitted artifact. Candidate runs keep the default enforcement.
FILTER="$(bash "$ROOT/tools/performance_matrix_filter.sh")"
adb logcat -G 4M 2>/dev/null || true
adb logcat -c 2>/dev/null || true
set +e
./gradlew :app:connectedDebugAndroidTest --no-daemon \
  "-Pandroid.testInstrumentationRunnerArguments.class=$FILTER" \
  "-Pandroid.testInstrumentationRunnerArguments.revision=$BASELINE_SHA" \
  "-Pandroid.testInstrumentationRunnerArguments.environment=$ENVIRONMENT" \
  "-Pandroid.testInstrumentationRunnerArguments.enforceMemoryBudgets=false"
TEST_RC=$?
set -e

cd "$ROOT"
COLLECT_RC=0
# Host adb records the device/API/ABI/RAM/heap configuration independently of the
# application process before measurement evidence is interpreted.
python3 tools/write_android_driver_environment.py   "phase41-baseline-$ENVIRONMENT-driver-environment.json"   "$BASELINE_SHA"   "$ENVIRONMENT" || COLLECT_RC=1
EXPECTED_REVISION="$BASELINE_SHA" python3 tools/collect_benchmark_evidence.py "$OUT_CSV" "$ENVIRONMENT" --reference-baseline || COLLECT_RC=$?
if [ -f "$OUT_CSV" ]; then
  EXPECTED_REVISION="$BASELINE_SHA" EXPECTED_ENVIRONMENT="$ENVIRONMENT" bash tools/validate_benchmark_csv.sh "$OUT_CSV" 10 || COLLECT_RC=1
fi
if [ "$TEST_RC" -ne 0 ]; then
  echo "accepted-baseline revalidation instrumentation failed" >&2
  exit "$TEST_RC"
fi
if [ "$COLLECT_RC" -ne 0 ]; then
  echo "accepted-baseline revalidation evidence failed validation" >&2
  exit "$COLLECT_RC"
fi
printf 'accepted Phase 4.1 baseline revalidated with measurement overlay %s\n' "$PATCH_SHA256"
