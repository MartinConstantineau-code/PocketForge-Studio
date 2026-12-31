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

# Round-9 P1-04 C: in the CI evidence pipeline the expected tested revision is
# MANDATORY — missing, empty or literal-local expectations are evidence failures,
# not warnings. This validator is only invoked from the CI wrapper.
if [ -z "${EXPECTED_REVISION:-}" ]; then
  echo "BENCHMARK EVIDENCE FAILURE: EXPECTED_REVISION is missing or empty — CI evidence must be bound to the exact tested revision" >&2
  exit 1
fi
if [ "${EXPECTED_REVISION:-}" = "local" ]; then
  echo "BENCHMARK EVIDENCE FAILURE: EXPECTED_REVISION must never be the literal 'local'" >&2
  exit 1
fi

python3 - "$CSV" "$MIN_SCENARIOS" "${EXPECTED_REVISION:-}" <<'PYEOF'
import csv, sys, re, json, os

path, min_scenarios = sys.argv[1], int(sys.argv[2])
expected_revision = sys.argv[3]
errors = []
# Round-6 C-05: the validator must confirm the actual required scenario inventory —
# a minimum COUNT of unrelated scenario names proves nothing.
REQUIRED_SCENARIOS_STANDARD = {"1k-records", "10k-records", "100k-records", "100mb-workspace", "many-small-files", "ten-project-recovery", "binary-workspace-content", "legacy-import", "interrupted-restoration-retry", "insufficient-storage-pressure"}
try:
    with open(path) as f:
        rows = list(csv.DictReader(f))
except Exception as e:
    print(f"BENCHMARK EVIDENCE VALIDATION FAILED: unparseable CSV: {e}", file=sys.stderr)
    sys.exit(1)
required_cols = ["scenario","export_baseline_heap_bytes","export_peak_heap_bytes","export_heap_increase_bytes",
                 "export_baseline_rss_bytes","export_peak_rss_bytes","export_rss_increase_bytes","export_ms",
                 "restore_baseline_heap_bytes","restore_peak_heap_bytes","restore_heap_increase_bytes",
                 "restore_baseline_rss_bytes","restore_peak_rss_bytes","restore_rss_increase_bytes","restore_ms",
                 "backup_bytes","record_count","revision","device","api","abi","heap_limit_mb","environment",
                 "expected_outcome","actual_outcome"]
if not rows:
    errors.append("no measurement rows present")
else:
    missing = [c for c in required_cols if c not in rows[0]]
    if missing:
        errors.append(f"schema incomplete — missing columns: {missing}")
    seen_scenarios = set()
    for i, r in enumerate(rows):
        sc = (r.get("scenario") or "").strip()
        if not sc:
            errors.append(f"row {i}: empty scenario identifier")
        elif sc in seen_scenarios:
            errors.append(f"row {i}: duplicate contradictory measurement for scenario {sc!r}")
        seen_scenarios.add(sc)
        for c in ["export_baseline_heap_bytes","export_peak_heap_bytes","export_heap_increase_bytes",
                  "export_baseline_rss_bytes","export_peak_rss_bytes","export_rss_increase_bytes","export_ms",
                  "restore_baseline_heap_bytes","restore_peak_heap_bytes","restore_heap_increase_bytes",
                  "restore_baseline_rss_bytes","restore_peak_rss_bytes","restore_rss_increase_bytes","restore_ms",
                  "api","heap_limit_mb"]:
            v = (r.get(c) or "").strip()
            if not re.fullmatch(r"-?\d+(\.\d+)?", v):
                errors.append(f"row {i} ({sc or '?'}): column {c} is not numeric: {v!r}")
        for c in ["backup_bytes","record_count"]:
            v = (r.get(c) or "").strip()
            # "unavailable" is the documented explicit representation of a missing
            # measurement — a numeric zero is never acceptable as a stand-in.
            if v != "unavailable" and not re.fullmatch(r"\d+(\.\d+)?", v):
                errors.append(f"row {i} ({sc or '?'}): column {c} is neither numeric nor explicitly unavailable: {v!r}")
        # Measurement ranges: negative durations or absurd memory values are contradictory.
        for c in ["export_ms", "restore_ms"]:
            try:
                if float((r.get(c) or "-1")) < 0:
                    errors.append(f"row {i} ({sc}): negative duration in {c}")
            except ValueError:
                pass
        try:
            if int((r.get("api") or "0")) < 21:
                errors.append(f"row {i} ({sc}): invalid api level {r.get('api')!r}")
        except ValueError:
            pass
        try:
            if int((r.get("heap_limit_mb") or "0")) < 16:
                errors.append(f"row {i} ({sc}): invalid heap limit {r.get('heap_limit_mb')!r}")
        except ValueError:
            pass
        if not (r.get("revision") or "").strip():
            errors.append(f"row {i}: revision missing")
        elif expected_revision:
            rev = (r.get("revision") or "").strip()
            # Round-8 P1-04: exact-revision evidence — the literal 'local', empty,
            # missing, stale or mixed revisions are all rejected when CI supplies the
            # expected tested revision. 'local' remains acceptable only for explicitly
            # local development runs (no expected revision supplied).
            if rev == "local":
                errors.append(f"row {i} ({sc}): literal 'local' revision is not valid CI evidence")
            elif rev != expected_revision:
                errors.append(f"row {i} ({sc}): revision {rev[:12]!r} does not match the tested revision {expected_revision[:12]!r}")
        # Round-8 P1-04: unresolved interpolation placeholders are never valid evidence.
        for col, val in r.items():
            if val and "${" in val:
                errors.append(f"row {i} ({sc}): unresolved interpolation placeholder in {col}: {val[:40]!r}")
        if not (r.get("device") or "").strip():
            errors.append(f"row {i}: device configuration missing")
        if not (r.get("abi") or "").strip():
            errors.append(f"row {i} ({sc}): abi missing or empty")
scenarios = {r.get("scenario","") for r in rows}
if len(scenarios) < min_scenarios:
    errors.append(f"only {len(scenarios)} scenario(s) present, expected at least {min_scenarios}: {sorted(scenarios)}")
# Required inventory check for the standard matrix (constrained job passes min=1 and
# is inventory-exempt until its coverage expansion lands — documented limitation).
if min_scenarios >= 3:
    missing_required = REQUIRED_SCENARIOS_STANDARD - scenarios
    if missing_required:
        errors.append(f"required benchmark scenarios missing: {sorted(missing_required)}")
# Round-9 P1-04 D: CSV/JSON equivalence — both published representations must agree
# exactly on scenario inventory, revisions and numerical values. A missing JSON or any
# disagreement is an evidence failure.
json_path = path.rsplit(".csv", 1)[0] + ".json"
if not os.path.isfile(json_path):
    errors.append(f"companion JSON evidence missing: {json_path}")
else:
    try:
        with open(json_path) as jf:
            payload = json.load(jf)
        measurements = payload.get("measurements")
        if not isinstance(measurements, list):
            errors.append("JSON evidence has no measurements list")
        else:
            csv_by_scenario = {r.get("scenario"): r for r in rows}
            json_by_scenario = {m.get("scenario"): m for m in measurements if isinstance(m, dict)}
            if set(csv_by_scenario) != set(json_by_scenario):
                errors.append(
                    "CSV/JSON scenario inventory disagreement: csv-only="
                    + str(sorted(set(csv_by_scenario) - set(json_by_scenario)))
                    + " json-only=" + str(sorted(set(json_by_scenario) - set(csv_by_scenario)))
                )
            for sc in sorted(set(csv_by_scenario) & set(json_by_scenario)):
                cr, jr = csv_by_scenario[sc], json_by_scenario[sc]
                if (jr.get("revision") or "") != (cr.get("revision") or ""):
                    errors.append(f"{sc}: CSV/JSON revision disagreement")
                for col in ["export_heap_increase_bytes","export_rss_increase_bytes","export_ms",
                            "restore_heap_increase_bytes","restore_rss_increase_bytes","restore_ms"]:
                    try:
                        if float(str(jr.get(col))) != float(str(cr.get(col))):
                            errors.append(f"{sc}: CSV/JSON numerical disagreement in {col}")
                    except (TypeError, ValueError):
                        errors.append(f"{sc}: CSV/JSON unparseable numerical comparison in {col}")
    except Exception as e:
        errors.append(f"unparseable JSON evidence: {e}")

if errors:
    print("BENCHMARK EVIDENCE VALIDATION FAILED:", file=sys.stderr)
    for e in errors:
        print(f"  - {e}", file=sys.stderr)
    sys.exit(1)
print(f"benchmark evidence valid: {len(rows)} rows, scenarios: {sorted(scenarios)}")
PYEOF
