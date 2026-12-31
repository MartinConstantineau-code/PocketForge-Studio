#!/bin/bash
# Genuine mid-restoration process-termination verification.
#
# For each restoration lifecycle boundary, phase 1 executes the production encrypted-
# backup restoration pipeline and suspends inside that boundary. The host verifies
# checkpoint readiness and a live matching process identifier, externally force-stops
# the application, verifies death, then runs phase 2 in a genuinely new process.
# Phase 2 executes production startup recovery against actual persisted state and
# verifies invisibility/rollback before activation or complete survival after the
# atomic activation commit, plus journal convergence and retryability.

set -e
PKG=com.aistudio.forgelocal.vqxkzn
TESTPKG=com.aistudio.forgelocal.vqxkzn.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
CLASS=com.example.RestoreProcessDeathTest
FIXTURE=files/restore-pd-state.json
READY=files/restore-pd-checkpoint-ready.json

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
  local fixture_json p1 p2
  fixture_json=$(read_app_file "$FIXTURE")
  if [ -z "$fixture_json" ]; then
    echo "FAIL: no restoration fixture evidence ($1)"; exit 1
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

PKG_APK=app/build/outputs/apk/debug/app-debug.apk
TEST_APK=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

echo "== restoration process-death emulator readiness =="
adb wait-for-device
for i in $(seq 1 60); do
  BOOT=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
  [ "$BOOT" = "1" ] && break
  sleep 2
done
adb shell getprop sys.boot_completed >/dev/null

if [ -f "$PKG_APK" ]; then adb install -r "$PKG_APK" 2>&1 | tail -1; fi
if [ -f "$TEST_APK" ]; then adb install -r "$TEST_APK" 2>&1 | tail -1; fi
adb shell pm list packages 2>/dev/null | grep -q "package:$PKG\$" || { echo "FAIL: application package not installed"; exit 1; }
adb shell pm list packages 2>/dev/null | grep -q "package:$TESTPKG\$" || { echo "FAIL: instrumentation package not installed"; exit 1; }
adb shell pm list instrumentation 2>/dev/null | grep -q "$TESTPKG" || { echo "FAIL: instrumentation runner not registered"; exit 1; }

echo "== restoration instrumentation readiness probe =="
adb shell am instrument -w -e class "${CLASS}#phase1SuspendInsideRestore" "${TESTPKG}/${RUNNER}" >/tmp/restore-pd-probe.log 2>&1 || true
if ! grep -q "OK (1 test)" /tmp/restore-pd-probe.log; then
  echo "FAIL: restoration instrumentation readiness probe did not pass — diagnostics:"
  sed -n '1,30p' /tmp/restore-pd-probe.log
  exit 1
fi

preserve_diagnostics() {
  echo "== preserving restoration failure diagnostics =="
  echo "-- phase1 output --"; sed -n '1,40p' /tmp/restore-pd-p1.log 2>/dev/null || echo "(none)"
  echo "-- phase2 output --"; sed -n '1,60p' /tmp/restore-pd-p2.log 2>/dev/null || echo "(none)"
  echo "-- process state --"; adb shell pidof "$PKG" 2>/dev/null || echo "(no process)"
  echo "-- readiness evidence --"; read_app_file "$READY" 2>/dev/null || echo "(none)"
  echo "-- fixture evidence --"; read_app_file "$FIXTURE" 2>/dev/null || echo "(none)"
  echo "-- logcat tail --"; adb logcat -d -t 100 2>/dev/null | grep -i "forgelocal\|restorepd\|checkpoint\|AndroidRuntime" | tail -30 || true
}

# Seven lifecycle boundaries covering the durable state transitions of restoration:
# pre-insert, inserted-without-journal, journaled-before-files, partial workspace,
# in-transaction database import, verified-but-inactive, and post-activation.
CHECKPOINTS="before_project_insertion after_project_insertion after_journal_creation midway_workspace_restoration midway_database_restoration before_activation after_activation"

for CP in $CHECKPOINTS; do
  echo "================ restoration checkpoint: $CP ================"
  adb shell "run-as $PKG rm -f $READY $FIXTURE files/restore-pd-backup.pfbak" 2>/dev/null || true

  adb shell am instrument -w -e class "${CLASS}#phase1SuspendInsideRestore" -e checkpoint "$CP" "${TESTPKG}/${RUNNER}" >/tmp/restore-pd-p1.log 2>&1 &
  INSTRUMENT_PID=$!

  READY_PID=""
  for i in $(seq 1 90); do
    READY_JSON=$(read_app_file "$READY")
    if [ -n "$READY_JSON" ]; then
      READY_CP=$(echo "$READY_JSON" | json_field checkpoint)
      READY_PID=$(echo "$READY_JSON" | json_field pid)
      if [ "$READY_CP" = "$CP" ] && positive_int "$READY_PID"; then break; fi
    fi
    sleep 1
  done
  if ! positive_int "$READY_PID"; then
    echo "FAIL: restoration checkpoint readiness never established for $CP"
    preserve_diagnostics
    kill $INSTRUMENT_PID 2>/dev/null || true
    adb shell am force-stop "$PKG" 2>/dev/null || true
    exit 1
  fi
  echo "restoration checkpoint readiness confirmed inside active operation (pid $READY_PID)"

  LIVE_PID=$(adb shell pidof "$PKG" | tr -d '\r' | awk '{print $1}')
  if ! positive_int "$LIVE_PID"; then echo "FAIL: no live application process before termination"; exit 1; fi
  if [ "$LIVE_PID" != "$READY_PID" ]; then
    echo "FAIL: live pid ($LIVE_PID) does not match application-recorded pid ($READY_PID)"; exit 1
  fi

  adb shell am force-stop "$PKG"
  sleep 2
  REMAINING=$(adb shell pidof "$PKG" | tr -d '\r' | awk '{print $1}')
  if [ -n "$REMAINING" ]; then echo "FAIL: application process still running after force-stop: $REMAINING"; exit 1; fi
  echo "original process $LIVE_PID verified absent after termination"
  kill $INSTRUMENT_PID 2>/dev/null || true
  wait $INSTRUMENT_PID 2>/dev/null || true

  adb shell am instrument -w -e class "${CLASS}#phase2VerifyRestorationRecovery" -e checkpoint "$CP" "${TESTPKG}/${RUNNER}" 2>&1 | tee /tmp/restore-pd-p2.log
  if ! grep -q "OK (1 test)" /tmp/restore-pd-p2.log; then
    echo "FAIL: restoration recovery verification failed for $CP"
    sed -n '1,60p' /tmp/restore-pd-p2.log
    exit 1
  fi

  PIDS=$(verify_pid_evidence "$CP")
  echo "process identity verified changed: $PIDS — restoration checkpoint $CP PASSED"
done

echo "ALL MID-RESTORATION PROCESS-DEATH CHECKPOINTS VERIFIED"
