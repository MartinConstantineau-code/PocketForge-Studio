#!/usr/bin/env python3
"""Independent validation of the measurement-only Phase 4.1 baseline artifacts."""
import csv
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
import validate_downloaded_artifact as common

BASELINE_REQUIRED = [
    "1k-records",
    "10k-records",
    "100k-records",
    "100mb-workspace",
    "many-small-files",
    "ten-project-recovery",
    "binary-workspace-content",
    "legacy-import",
    "interrupted-restoration-retry",
    "insufficient-storage-pressure",
]
RUN_FIELDS = tuple(
    f"{metric}_run_{index}"
    for metric in ("export_ms", "restore_ms")
    for index in range(1, 4)
)


def finite(value):
    try:
        import math
        number = float(value)
    except (TypeError, ValueError):
        return False
    return math.isfinite(number) and number >= 0


def main() -> int:
    if len(sys.argv) < 2:
        return 2
    path = sys.argv[1]
    revision = sys.argv[2] if len(sys.argv) > 2 else "4b2c1125e3acce79b852e1a332aebf6195fe8dd4"
    memory_path = sys.argv[3] if len(sys.argv) > 3 else path.rsplit(".csv", 1)[0] + "-memory.csv"
    expected_environment = "constrained" if "constrained" in os.path.basename(path) else "standard"
    default_driver_name = f"phase41-baseline-{expected_environment}-driver-environment.json"
    driver_path = sys.argv[4] if len(sys.argv) > 4 else os.path.join(os.path.dirname(path), default_driver_name)
    failures = []
    try:
        with open(path, newline="") as handle:
            rows = list(csv.DictReader(handle))
    except Exception as exc:
        print(f"baseline artifact unreadable: {exc}", file=sys.stderr)
        return 1
    scenarios = [row.get("scenario", "") for row in rows]
    missing = [scenario for scenario in BASELINE_REQUIRED if scenario not in scenarios]
    if missing:
        failures.append(f"missing required baseline workflow rows: {missing}")
    unexpected = [scenario for scenario in scenarios if scenario not in BASELINE_REQUIRED]
    if unexpected:
        failures.append(f"unexpected baseline workflow rows: {unexpected}")
    if len(set(scenarios)) != len(scenarios):
        failures.append("duplicate baseline workflow rows")
    for row in rows:
        if row.get("revision") != revision:
            failures.append(f"baseline workflow row {row.get('scenario')!r} revision mismatch")
        for field in ("export_ms", "restore_ms", "backup_bytes", *RUN_FIELDS):
            if not finite(row.get(field)):
                failures.append(f"baseline workflow row {row.get('scenario')!r} malformed/nonfinite {field}")
                break
        for metric in ("export_ms", "restore_ms"):
            try:
                runs = sorted(float(row[f"{metric}_run_{index}"]) for index in range(1, 4))
                if float(row[metric]) != runs[1]:
                    failures.append(f"baseline workflow row {row.get('scenario')!r} {metric} is not the repetition median")
            except Exception:
                pass
    common.validate_csv_json_equivalence(path, rows, failures, "benchmark")
    benchmark_metadata = common.validate_environment_metadata(rows, failures, "benchmark", expected_environment)
    # The historical baseline is reference evidence, not a candidate acceptance gate.
    # Structural integrity, exact provenance, repetitions and environmental consistency are
    # mandatory here; hard streaming budgets remain enforced against candidate artifacts
    # and instrumented runs. This distinction lets CI measure a genuine baseline defect
    # and prove a candidate correction instead of stopping before candidate evidence exists.
    memory_metadata = common.validate_memory(
        memory_path, revision, failures, expected_environment, enforce_streaming_budgets=False
    ) or set()
    reference_budget_findings = []
    try:
        with open(memory_path, newline="") as handle:
            reference_budget_findings = common.streaming_budget_violations(list(csv.DictReader(handle)))
    except Exception:
        reference_budget_findings = []
    if benchmark_metadata and memory_metadata and next(iter(benchmark_metadata)) != next(iter(memory_metadata)):
        failures.append("baseline benchmark/memory driver environment metadata divergence")
    common.validate_driver_environment(driver_path, revision, expected_environment, rows, memory_path, failures)
    if failures:
        print("PHASE41-BASELINE ARTIFACT VALIDATION FAILURE:", file=sys.stderr)
        for failure in failures:
            print("  - " + failure, file=sys.stderr)
        return 1
    print("phase41 baseline artifact validated: exact revision, environment metadata, repetitions and memory evidence")
    for finding in reference_budget_findings:
        print("REFERENCE-BASELINE PERFORMANCE FINDING (not a candidate acceptance failure): " + finding)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
