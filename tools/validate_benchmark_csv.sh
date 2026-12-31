#!/usr/bin/env bash
# Round-5 P1-03: mandatory benchmark artifact validation. A verification job whose
# measurement evidence is missing, empty, malformed or incomplete has FAILED —
# silently uploading placeholders or tolerating absent artifacts is prohibited.
set -euo pipefail
CSV="$1"
MIN_SCENARIOS="${2:-1}"

if [ ! -f "$CSV" ]; then
  echo "BENCHMARK EVIDENCE FAILURE: $CSV does not exist" >&2
  exit 1
fi
if [ ! -s "$CSV" ]; then
  echo "BENCHMARK EVIDENCE FAILURE: $CSV is empty" >&2
  exit 1
fi

python3 - "$CSV" "$MIN_SCENARIOS" <<'PYEOF'
import csv, sys, re

path, min_scenarios = sys.argv[1], int(sys.argv[2])
errors = []
with open(path) as f:
    rows = list(csv.DictReader(f))
required_cols = ["scenario","export_peak_heap_mb","export_peak_rss_mb","export_ms",
                 "restore_peak_heap_mb","restore_peak_rss_mb","restore_ms",
                 "revision","device","api","abi","heap_limit_mb"]
if not rows:
    errors.append("no measurement rows present")
else:
    missing = [c for c in required_cols if c not in rows[0]]
    if missing:
        errors.append(f"schema incomplete — missing columns: {missing}")
    for i, r in enumerate(rows):
        for c in ["export_peak_heap_mb","export_peak_rss_mb","export_ms",
                  "restore_peak_heap_mb","restore_peak_rss_mb","restore_ms","api","heap_limit_mb"]:
            v = (r.get(c) or "").strip()
            if not re.fullmatch(r"-?\d+(\.\d+)?", v):
                errors.append(f"row {i} ({r.get('scenario','?')}): column {c} is not numeric: {v!r}")
        if not (r.get("revision") or "").strip():
            errors.append(f"row {i}: revision missing")
        if not (r.get("device") or "").strip():
            errors.append(f"row {i}: device configuration missing")
scenarios = {r.get("scenario","") for r in rows}
if len(scenarios) < min_scenarios:
    errors.append(f"only {len(scenarios)} scenario(s) present, expected at least {min_scenarios}: {sorted(scenarios)}")
if errors:
    print("BENCHMARK EVIDENCE VALIDATION FAILED:", file=sys.stderr)
    for e in errors:
        print(f"  - {e}", file=sys.stderr)
    sys.exit(1)
print(f"benchmark evidence valid: {len(rows)} rows, scenarios: {sorted(scenarios)}")
PYEOF
