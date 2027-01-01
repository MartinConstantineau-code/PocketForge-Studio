#!/usr/bin/env bash
# Round-6 A-05: benchmark evidence collection that survives instrumentation teardown.
# Primary channel: machine-readable logcat records (survive app uninstall).
# Secondary channel: the application external-files CSV (available only if the app
# has not been uninstalled yet). Collection failure is a hard failure — never a
# placeholder, never silent.
set -euo pipefail
OUT="${1:-benchmark-results.csv}"

LOGCAT_DUMP=$(adb logcat -d 2>/dev/null || true)
HEADER=$(echo "$LOGCAT_DUMP" | grep -o 'BENCHHDR|[^\r]*' | head -1 | sed 's/^BENCHHDR|//')
LINES=$(echo "$LOGCAT_DUMP" | grep -o 'BENCHCSV|[^\r]*' | sed 's/^BENCHCSV|//')

if [ -z "$LINES" ]; then
  # Secondary: try the file channel (pre-uninstall or non-teardown environments).
  if adb pull /sdcard/Android/data/com.aistudio.forgelocal.vqxkzn/files/benchmark-results.csv "$OUT" 2>/dev/null; then
    echo "collected benchmark evidence via file channel"
    exit 0
  fi
  echo "BENCHMARK EVIDENCE FAILURE: no logcat records and no file artifact" >&2
  exit 1
fi

{
  echo "${HEADER:-scenario,export_peak_heap_mb,export_peak_rss_mb,export_ms,restore_peak_heap_mb,restore_peak_rss_mb,restore_ms,revision,device,api,abi,heap_limit_mb,extra}"
  echo "$LINES" | sort -u
} > "$OUT"
echo "collected $(echo "$LINES" | sort -u | wc -l) benchmark records via logcat evidence channel"
