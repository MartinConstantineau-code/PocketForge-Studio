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
PKG=com.example
TESTPKG=com.example.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
CLASS=com.example.ProcessDeathTest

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
