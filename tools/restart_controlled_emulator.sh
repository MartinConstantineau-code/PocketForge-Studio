#!/usr/bin/env bash
# Restart the controlled CI emulator so accepted-baseline and candidate measurement
# matrices both execute immediately after equivalent cold guest boots. Reusing one
# long-lived guest leaks JIT/page-cache/process warm state from the baseline pass
# into the candidate pass and makes otherwise valid measurements non-comparable.
set -euo pipefail

PORT="${1:?emulator port required}"
RAM_MB="${2:?effective guest RAM in MiB required}"
SERIAL="emulator-$PORT"
EMULATOR_BIN="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/emulator/emulator"
if [ ! -x "$EMULATOR_BIN" ]; then
  echo "controlled emulator binary missing: $EMULATOR_BIN" >&2
  exit 1
fi

adb -s "$SERIAL" emu kill >/dev/null 2>&1 || true
for _ in $(seq 1 30); do
  if ! adb devices | awk '{print $1}' | grep -qx "$SERIAL"; then
    break
  fi
  sleep 1
done
if adb devices | awk '{print $1}' | grep -qx "$SERIAL"; then
  echo "controlled emulator did not detach before restart" >&2
  exit 1
fi

"$EMULATOR_BIN" -port "$PORT" -avd test \
  -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim \
  -qemu -m "$RAM_MB" >/tmp/pf-controlled-emulator-$PORT.log 2>&1 &
EMULATOR_PID=$!

adb -s "$SERIAL" wait-for-device
BOOTED=0
for _ in $(seq 1 180); do
  if [ "$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
    BOOTED=1
    break
  fi
  if ! kill -0 "$EMULATOR_PID" 2>/dev/null; then
    echo "controlled emulator process exited before boot" >&2
    cat "/tmp/pf-controlled-emulator-$PORT.log" >&2 || true
    exit 1
  fi
  sleep 1
done
if [ "$BOOTED" != "1" ]; then
  echo "controlled emulator failed to boot within timeout" >&2
  cat "/tmp/pf-controlled-emulator-$PORT.log" >&2 || true
  exit 1
fi
adb -s "$SERIAL" shell input keyevent 82 >/dev/null 2>&1 || true
echo "controlled emulator restarted cold on $SERIAL with ${RAM_MB} MiB effective guest RAM"
