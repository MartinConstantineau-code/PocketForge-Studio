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

# Round-11: exact environment binding is mandatory — standard measurements submitted
# as constrained (or vice versa) are evidence substitution.
if [ -z "${EXPECTED_ENVIRONMENT:-}" ]; then
  echo "BENCHMARK EVIDENCE FAILURE: EXPECTED_ENVIRONMENT is missing or empty" >&2
  exit 1
fi

python3 - "$CSV" "$MIN_SCENARIOS" "${EXPECTED_REVISION:-}" "${EXPECTED_ENVIRONMENT:-}" <<'PYEOF'
import csv, sys, re, json, os

path, min_scenarios = sys.argv[1], int(sys.argv[2])
expected_revision = sys.argv[3]
expected_environment = sys.argv[4]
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
                 "export_baseline_rss_bytes","export_peak_rss_bytes","export_rss_increase_bytes","export_ms","export_ms_run_1","export_ms_run_2","export_ms_run_3",
                 "restore_baseline_heap_bytes","restore_peak_heap_bytes","restore_heap_increase_bytes",
                 "restore_baseline_rss_bytes","restore_peak_rss_bytes","restore_rss_increase_bytes","restore_ms","restore_ms_run_1","restore_ms_run_2","restore_ms_run_3",
                 "backup_bytes","record_count","revision","device","api","abi","heap_limit_mb","environment",
                 "expected_outcome","actual_outcome"]
if not rows:
    errors.append("no measurement rows present")
else:
    missing = [c for c in required_cols if c not in rows[0]]
    if missing:
        errors.append(f"schema incomplete — missing columns: {missing}")
    seen_scenarios = set()
    nexpected = len(required_cols)
    for i, r in enumerate(rows):
        # Round-11: malformed record detection BEFORE any field access — DictReader
        # silently tolerates wrong-width rows (None-valued or restkeyed). Explicit
        # validation-error classification replaces substring heuristics.
        if None in r or any(v is None for v in r.values()):
            errors.append(f"row {i}: MALFORMED_RECORD — field count mismatch (expected {nexpected})")
            continue
        sc = (r.get("scenario") or "").strip()
        if not sc:
            errors.append(f"row {i}: empty scenario identifier")
        elif sc in seen_scenarios:
            errors.append(f"row {i}: duplicate contradictory measurement for scenario {sc!r}")
        seen_scenarios.add(sc)
        for c in ["export_baseline_heap_bytes","export_peak_heap_bytes","export_heap_increase_bytes",
                  "export_baseline_rss_bytes","export_peak_rss_bytes","export_rss_increase_bytes","export_ms","export_ms_run_1","export_ms_run_2","export_ms_run_3",
                  "restore_baseline_heap_bytes","restore_peak_heap_bytes","restore_heap_increase_bytes",
                  "restore_baseline_rss_bytes","restore_peak_rss_bytes","restore_rss_increase_bytes","restore_ms","restore_ms_run_1","restore_ms_run_2","restore_ms_run_3",
                  "api","heap_limit_mb"]:
            v = (r.get(c) or "").strip()
            if not re.fullmatch(r"-?\d+(\.\d+)?", v):
                errors.append(f"row {i} ({sc or '?'}): column {c} is not numeric: {v!r}")
        for c in ["backup_bytes","record_count","export_ms_run_1","export_ms_run_2","export_ms_run_3","restore_ms_run_1","restore_ms_run_2","restore_ms_run_3"]:
            v = (r.get(c) or "").strip()
            # "unavailable" is the documented explicit representation of a missing
            # measurement — a numeric zero is never acceptable as a stand-in.
            if v != "unavailable" and not re.fullmatch(r"\d+(\.\d+)?", v):
                errors.append(f"row {i} ({sc or '?'}): column {c} is neither numeric nor explicitly unavailable: {v!r}")
        if (r.get("actual_outcome") or "").strip() == "pass":
            for metric in ("export_ms", "restore_ms"):
                try:
                    runs = [float((r.get(f"{metric}_run_{index}") or "")) for index in (1, 2, 3)]
                    if sorted(runs)[1] != float((r.get(metric) or "nan")):
                        errors.append(f"row {i} ({sc}): {metric} aggregate is not the median of its three repetitions")
                except (ValueError, TypeError):
                    errors.append(f"row {i} ({sc}): missing or malformed three-repetition {metric} evidence")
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
        if not re.fullmatch(r"[0-9a-f]{40}", expected_revision):
            errors.append("expected revision binding is not an exact lowercase 40-character commit SHA")
        elif not (r.get("revision") or "").strip():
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
        if (r.get("device") or "").strip() != "Android SDK built for x86_64":
            errors.append(f"row {i}: unexpected device metadata {(r.get('device') or '')!r}")
        if (r.get("api") or "").strip() != "35":
            errors.append(f"row {i} ({sc}): unexpected API metadata {(r.get('api') or '')!r}")
        if "x86_64" not in (r.get("abi") or ""):
            errors.append(f"row {i} ({sc}): unexpected ABI metadata {(r.get('abi') or '')!r}")
        try:
            heap_limit = int((r.get("heap_limit_mb") or "0"))
            if not 128 <= heap_limit <= 512:
                errors.append(f"row {i} ({sc}): implausible heap limit {heap_limit}")
        except ValueError:
            pass
        # Round-11: expected versus actual outcome agreement. An expectation of success
        # with an observed failure is a failed measurement, never a passing record.
        exp_o = (r.get("expected_outcome") or "").strip()
        act_o = (r.get("actual_outcome") or "").strip()
        if exp_o == "pass" and act_o != "pass":
            errors.append(f"row {i} ({sc}): OUTCOME_DIVERGENCE — expected pass but actual outcome is {act_o!r}")
        if act_o == "pass" and exp_o not in ("pass",):
            errors.append(f"row {i} ({sc}): OUTCOME_DIVERGENCE — actual pass inconsistent with expectation {exp_o!r}")
        if act_o.startswith("failure:") and exp_o == "pass":
            errors.append(f"row {i} ({sc}): OUTCOME_DIVERGENCE — observed failure recorded as expected-success measurement")
        # Round-11: exact environment binding per measurement row.
        rowenv = (r.get("environment") or "").strip()
        if expected_environment and rowenv != expected_environment:
            errors.append(f"row {i} ({sc}): ENVIRONMENT_MISMATCH — measurement tagged {rowenv!r} in {expected_environment!r} evidence")
scenarios = {r.get("scenario","") for r in rows}
if len(scenarios) < min_scenarios:
    errors.append(f"only {len(scenarios)} scenario(s) present, expected at least {min_scenarios}: {sorted(scenarios)}")
# Required inventory check for controlled measurement matrices. Standard,
# constrained and accepted-baseline performance evidence all invoke this validator
# with min=10; smaller minima exist only for explicitly filtered diagnostics.
if min_scenarios >= 3:
    missing_required = REQUIRED_SCENARIOS_STANDARD - scenarios
    if missing_required:
        errors.append(f"required benchmark scenarios missing: {sorted(missing_required)}")
    unexpected_required = scenarios - REQUIRED_SCENARIOS_STANDARD
    if unexpected_required:
        errors.append(f"unexpected benchmark scenarios present: {sorted(unexpected_required)}")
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
            # Round-11: duplicate detection BEFORE dictionary indexing — an identical
            # or conflicting duplicate must never be silently collapsed.
            json_scenarios = [m.get("scenario") for m in measurements if isinstance(m, dict)]
            if len(json_scenarios) != len(set(json_scenarios)):
                import collections
                dupes = sorted(k for k, v in collections.Counter(json_scenarios).items() if v > 1)
                errors.append(f"JSON_DUPLICATE_MEASUREMENT: duplicate scenario measurement(s) in JSON evidence: {dupes}")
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
                for col in ["export_heap_increase_bytes","export_rss_increase_bytes","export_ms","export_ms_run_1","export_ms_run_2","export_ms_run_3",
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
