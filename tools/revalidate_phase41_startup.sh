#!/usr/bin/env bash
# Measure accepted Phase 4.1 production startup on the same emulator immediately
# before the candidate measurement. No test instrumentation or production patch is
# applied to the baseline APK.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BASELINE_SHA="4b2c1125e3acce79b852e1a332aebf6195fe8dd4"
WORKTREE="${RUNNER_TEMP:-/tmp}/pocketforge-phase41-startup-baseline"
OUT_JSON="$ROOT/build/phase41-baseline-performance.json"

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
./gradlew :app:assembleDebug --no-daemon
cd "$ROOT"
python3 tools/measure_android_baseline.py \
  "$WORKTREE/app/build/outputs/apk/debug/app-debug.apk" \
  --revision "$BASELINE_SHA" \
  --runs 5 \
  --build-configuration debug \
  --output "$OUT_JSON"
python3 tools/check_performance_regression.py "$OUT_JSON" --startup-only --expected-revision "$BASELINE_SHA"
printf 'accepted Phase 4.1 startup baseline revalidated at %s\n' "$BASELINE_SHA"
