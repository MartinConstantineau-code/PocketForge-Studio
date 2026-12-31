#!/bin/bash
# Genuine process-termination recovery orchestration (P0-03).
#
# Runs the two-phase recovery verification with a real application process kill
# in between. The test controller (this host script) survives termination of the
# application under test. Requires: connected emulator/device, app + test APKs
# installed (run `adb install` for both, or gradle installDebug installDebugAndroidTest).
#
# Usage: tools/process_death_test.sh
# Exits non-zero if any phase fails or the process identity did not change.

set -e
PKG=com.aistudio.forgelocal.vqxkzn
TESTPKG=com.aistudio.forgelocal.vqxkzn.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
CLASS=com.example.ProcessDeathTest

# Install both APKs with package-manager readiness retries: gradle install tasks
# can race a freshly booted emulator.
for i in $(seq 1 30); do
  if adb shell pm path android >/dev/null 2>&1; then break; fi
  sleep 2
done
for attempt in 1 2 3; do
  if adb install -r app/build/outputs/apk/debug/app-debug.apk; then break; fi
  sleep 5
done
for attempt in 1 2 3; do
  if adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk; then break; fi
  sleep 5
done
adb shell pm list packages | grep com.example || true

echo "== process-death phase 1: setup =="
adb shell am instrument -w -e class "${CLASS}#setupLeavesVerifiablePendingOperation" "${TESTPKG}/${RUNNER}" 2>&1 | tee /tmp/pd-phase1.log
grep -q "OK (1 test)" /tmp/pd-phase1.log && echo "phase 1 PASSED" || { echo "phase 1 FAILED"; exit 1; }

PID_BEFORE=$(adb shell pidof "$PKG" | tr -d '\r' | awk '{print $1}')
echo "process id before kill: ${PID_BEFORE:-none}"

echo "== killing application process =="
adb shell am force-stop "$PKG"
sleep 2
PID_AFTER_KILL=$(adb shell pidof "$PKG" | tr -d '\r' | awk '{print $1}')
if [ -n "$PID_AFTER_KILL" ]; then
  echo "FAIL: application process still running after force-stop (pid $PID_AFTER_KILL)"
  exit 1
fi
echo "process verified dead"

echo "== process-death phase 2: verify recovery =="
adb shell am instrument -w -e class "${CLASS}#verifyRecoveryAfterProcessDeath" "${TESTPKG}/${RUNNER}" 2>&1 | tee /tmp/pd-phase2.log
grep -q "OK (1 test)" /tmp/pd-phase2.log && echo "phase 2 PASSED" || { echo "phase 2 FAILED"; exit 1; }

PID_AFTER=$(adb shell pidof "$PKG" | tr -d '\r' | awk '{print $1}')
echo "process id after relaunch: ${PID_AFTER:-exited}"
if [ -n "$PID_BEFORE" ] && [ -n "$PID_AFTER" ] && [ "$PID_BEFORE" = "$PID_AFTER" ]; then
  echo "FAIL: process identifier did not change — this was not genuine process termination"
  exit 1
fi
echo "PROCESS-DEATH RECOVERY VERIFIED (pid ${PID_BEFORE:-na} -> ${PID_AFTER:-na})"
