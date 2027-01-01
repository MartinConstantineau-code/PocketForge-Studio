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
PATCH_SHA256="b908248633ccfaece8556997468287fb127d862fc54280f7a2d64978b6102179"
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

FILTER="$(bash "$ROOT/tools/performance_matrix_filter.sh")"
adb logcat -G 4M 2>/dev/null || true
adb logcat -c 2>/dev/null || true
set +e
./gradlew :app:connectedDebugAndroidTest --no-daemon \
  "-Pandroid.testInstrumentationRunnerArguments.class=$FILTER" \
  "-Pandroid.testInstrumentationRunnerArguments.revision=$BASELINE_SHA" \
  "-Pandroid.testInstrumentationRunnerArguments.environment=$ENVIRONMENT"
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
