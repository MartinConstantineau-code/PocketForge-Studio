#!/bin/bash
# Genuine mid-operation process-termination verification (P0-02 round 5).
#
# For each checkpoint in the interruption matrix:
#   1. Phase 1 executes a real production-order mutation and suspends INSIDE the
#      active operation at the checkpoint — engine open, operation never returned.
#   2. The host confirms checkpoint readiness, reads the application-recorded PID,
#      verifies the process is alive, then force-stops it and confirms death.
#   3. Phase 2 runs in a genuinely new process and verifies checkpoint-appropriate
#      recovery through production reconciliation.
#
# PID evidence uses a proper JSON parser (python3) — never regex extraction.
# Missing, malformed or contradictory PID evidence FAILS the verification.

set -e
PKG=com.aistudio.forgelocal.vqxkzn
TESTPKG=com.aistudio.forgelocal.vqxkzn.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
CLASS=com.example.ProcessDeathTest
FIXTURE=files/pd-test-state.json
READY=files/pd-checkpoint-ready.json

json_field() {
  python3 -c "
import json,sys
try:
    d=json.loads(sys.stdin.read())
    v=d.get(sys.argv[1])
    print(v if v is not None else '')
except Exception:
    print('')
" "$1" 2>/dev/null
}

read_app_file() {
  adb shell "run-as $PKG cat $1 2>/dev/null" 2>/dev/null | tr -d '\r'
}

positive_int() {
  case "$1" in ''|*[!0-9]*) return 1;; esac
  [ "$1" -gt 0 ] 2>/dev/null
}

verify_pid_evidence() {
  # $1 = phase label. Reads the fixture, validates structure, echoes "PID1 PID2".
  local fixture_json p1 p2
  fixture_json=$(read_app_file "$FIXTURE")
  if [ -z "$fixture_json" ]; then
    echo "FAIL: no fixture evidence ($1)"; exit 1
  fi
  p1=$(echo "$fixture_json" | json_field processId)
  p2=$(echo "$fixture_json" | json_field processIdPhase2)
  if ! positive_int "$p1"; then echo "FAIL: missing or invalid phase-1 PID evidence ($1): '$p1'"; exit 1; fi
  if ! positive_int "$p2"; then echo "FAIL: missing or invalid phase-2 PID evidence ($1): '$p2'"; exit 1; fi
  if [ "$p1" = "$p2" ]; then
    echo "FAIL: identical process identifiers ($p1) — no genuine process termination ($1)"
    exit 1
  fi
  echo "$p1 $p2"
}

# ---------- Round-6 A-03: verified installation and readiness preamble ----------
# The orchestration must never depend on installation performed by another job.
PKG_APK=app/build/outputs/apk/debug/app-debug.apk
TEST_APK=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

echo "== emulator readiness =="
adb wait-for-device
for i in $(seq 1 60); do
  BOOT=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
  [ "$BOOT" = "1" ] && break
  sleep 2
done
SERIAL=$(adb devices | awk '/emulator|device\t/{print $1}' | head -1)
echo "emulator serial: ${SERIAL:-default}"
adb shell getprop sys.boot_completed >/dev/null

echo "== explicit APK installation =="
if [ -f "$PKG_APK" ]; then
  adb install -r "$PKG_APK" 2>&1 | tail -1
fi
if [ -f "$TEST_APK" ]; then
  adb install -r "$TEST_APK" 2>&1 | tail -1
fi
if ! adb shell pm list packages 2>/dev/null | grep -q "package:$PKG\$"; then
  echo "FAIL: application package $PKG not installed — cannot orchestrate process death"
  exit 1
fi
if ! adb shell pm list packages 2>/dev/null | grep -q "package:$TESTPKG\$"; then
  echo "FAIL: instrumentation package $TESTPKG not installed"
  exit 1
fi
if ! adb shell pm list instrumentation 2>/dev/null | grep -q "$TESTPKG"; then
  echo "FAIL: instrumentation runner not registered for $TESTPKG"
  exit 1
fi
echo "application + instrumentation packages verified"

# Minimal instrumentation readiness probe: the phase tests no-op without a checkpoint
# argument — a clean pass proves the runner, the bridge and the app process all work.
echo "== instrumentation readiness probe =="
adb shell am instrument -w -e class "${CLASS}#phase1SuspendInsideOperation" "${TESTPKG}/${RUNNER}" >/tmp/pd-probe.log 2>&1 || true
if ! grep -q "OK (1 test)" /tmp/pd-probe.log; then
  echo "FAIL: instrumentation readiness probe did not pass — diagnostics:"
  sed -n '1,30p' /tmp/pd-probe.log
  adb shell pm list instrumentation 2>/dev/null
  exit 1
fi
echo "instrumentation readiness confirmed"

preserve_diagnostics() {
  echo "== preserving failure diagnostics =="
  echo "-- phase1 output --"; sed -n '1,40p' /tmp/pd-p1.log 2>/dev/null || echo "(none)"
  echo "-- phase2 output --"; sed -n '1,40p' /tmp/pd-p2.log 2>/dev/null || echo "(none)"
  echo "-- process state --"; adb shell pidof "$PKG" 2>/dev/null || echo "(no process)"
  echo "-- readiness evidence --"; read_app_file "$READY" 2>/dev/null || echo "(none)"
  echo "-- logcat tail --"; adb logcat -d -t 80 2>/dev/null | grep -i "forgelocal\|processdeath\|checkpoint" | tail -20 || true
}

CHECKPOINTS="before_pending_persistence during_pending_persistence after_pending_persistence before_mutation during_transaction after_commit_before_ack during_acknowledgement_handling before_pending_finalization during_reconciliation"
OVERALL=0

for CP in $CHECKPOINTS; do
  echo "================ checkpoint: $CP ================"
  # Clean prior evidence.
  adb shell "run-as $PKG rm -f $READY $FIXTURE" 2>/dev/null || true

  # Phase 1: launched in the background — it will never complete (process killed mid-test).
  adb shell am instrument -w -e class "${CLASS}#phase1SuspendInsideOperation" -e checkpoint "$CP" "${TESTPKG}/${RUNNER}" >/tmp/pd-p1.log 2>&1 &
  INSTRUMENT_PID=$!

  # Wait for checkpoint readiness evidence (the operation suspending at the boundary).
  READY_PID=""
  for i in $(seq 1 60); do
    READY_JSON=$(read_app_file "$READY")
    if [ -n "$READY_JSON" ]; then
      READY_CP=$(echo "$READY_JSON" | json_field checkpoint)
      READY_PID=$(echo "$READY_JSON" | json_field pid)
      if [ "$READY_CP" = "$CP" ] && positive_int "$READY_PID"; then break; fi
    fi
    sleep 1
  done
  if ! positive_int "$READY_PID"; then
    echo "FAIL: checkpoint readiness never established for $CP — the operation was not active at the boundary"
    preserve_diagnostics
    kill $INSTRUMENT_PID 2>/dev/null || true
    adb shell am force-stop "$PKG" 2>/dev/null || true
    exit 1
  fi
  echo "checkpoint readiness confirmed inside active operation (pid $READY_PID)"

  # The application-recorded PID must match a REAL live process.
  LIVE_PID=$(adb shell pidof "$PKG" | tr -d '\r' | awk '{print $1}')
  if ! positive_int "$LIVE_PID"; then
    echo "FAIL: no live application process found before termination"; exit 1
  fi
  if [ "$LIVE_PID" != "$READY_PID" ]; then
    echo "FAIL: live pid ($LIVE_PID) does not match application-recorded pid ($READY_PID)"; exit 1
  fi
  echo "application confirmed alive mid-operation at pid $LIVE_PID"

  # External termination.
  adb shell am force-stop "$PKG"
  sleep 2
  REMAINING=$(adb shell pidof "$PKG" | tr -d '\r' | awk '{print $1}')
  if [ -n "$REMAINING" ]; then
    echo "FAIL: application process $REMAINING still running after force-stop"; exit 1
  fi
  echo "original process $LIVE_PID verified absent after termination"
  kill $INSTRUMENT_PID 2>/dev/null || true
  wait $INSTRUMENT_PID 2>/dev/null || true

  # Phase 2: new process recovery verification.
  adb shell am instrument -w -e class "${CLASS}#phase2VerifyMidOperationRecovery" -e checkpoint "$CP" "${TESTPKG}/${RUNNER}" 2>&1 | tee /tmp/pd-p2.log
  if ! grep -q "OK (1 test)" /tmp/pd-p2.log; then
    echo "FAIL: phase 2 recovery verification failed for $CP"
    sed -n '1,40p' /tmp/pd-p2.log
    exit 1
  fi

  PIDS=$(verify_pid_evidence "$CP")
  echo "process identity verified changed: $PIDS — checkpoint $CP PASSED"
done

echo "ALL MID-OPERATION PROCESS-DEATH CHECKPOINTS VERIFIED"
