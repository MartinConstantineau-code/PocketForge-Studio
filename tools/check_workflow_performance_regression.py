#!/usr/bin/env python3
"""Compare CI benchmark workflow artifacts with pre-registered Phase 4.2A thresholds.

Timing measurements are normalized against the accepted baseline re-measured in the
same controlled CI emulator job only when that control demonstrates an environmental
slowdown. Shared hosted runners vary in wall-clock speed; the same-job baseline is
the adverse-environment control. A faster control never scales candidate values
upward, so the unchanged pre-registered numerical thresholds remain hard ceilings.
Memory-size and retention budgets are never normalized. Workflow dispersion uses
warm repetitions because the first workflow repetition contains first-use export or
restore initialization; that cold cost remains bounded by the median and worst gates.
"""
from pathlib import Path
import argparse
import csv
import json
import math
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
BASELINE = json.loads((ROOT / "docs/phase42/performance/baseline-android.json").read_text())
HEX40 = re.compile(r"^[0-9a-f]{40}$")
REQUIRED_MEMORY_REPETITIONS = 5
WORKFLOW_REPETITIONS = 3
MEMORY_REPETITION_FIELDS = {
    "durationMs": "duration_ms",
    "peakManagedHeapIncreaseBytes": "peak_managed_heap_increase_bytes",
    "peakManagedLiveHeapIncreaseBytes": "peak_managed_live_heap_increase_bytes",
    "peakNativeHeapIncreaseBytes": "peak_native_heap_increase_bytes",
    "peakRssIncreaseBytes": "peak_rss_increase_bytes",
    "managedHeapRetainedBytes": "managed_heap_retained_bytes",
    "nativeHeapRetainedBytes": "native_heap_retained_bytes",
    "rssRetainedBytes": "rss_retained_bytes",
}
WORKFLOW_REPETITION_FIELDS = {"exportMs": "export_ms", "restoreMs": "restore_ms"}


def fail(message: str) -> None:
    print(f"workflow performance regression check failed: {message}", file=sys.stderr)
    raise SystemExit(1)


def finite(value: str, allow_negative: bool = False) -> bool:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return False
    return math.isfinite(number) and (allow_negative or number >= 0)


def retention_metric(metric: str) -> bool:
    return metric.endswith("RetainedBytes")


def timing_metric(metric: str) -> bool:
    return metric.endswith("Ms")


def median(values: list[float]) -> float:
    ordered = sorted(values)
    return ordered[len(ordered) // 2]


def lower_median(values: list[float]) -> float:
    ordered = sorted(values)
    return ordered[(len(ordered) - 1) // 2]


def rows(path: Path) -> list[dict]:
    if not path.exists():
        fail(f"missing benchmark artifact: {path}")
    with path.open(newline="") as handle:
        return list(csv.DictReader(handle))


def validate_common(row: dict, revision: str, environment: str, label: str, errors: list[str]) -> None:
    if row.get("revision") != revision:
        errors.append(f"{label} revision mismatch: {row.get('revision')!r} != {revision}")
    if row.get("environment") != environment:
        errors.append(f"{label} environment mismatch: {row.get('environment')!r} != {environment}")
    if not row.get("device") or not row.get("abi") or row.get("abi") == "unknown":
        errors.append(f"{label} missing device/ABI metadata")


def workflow_row(items: list[dict], scenario: str) -> dict | None:
    short = scenario.removeprefix("backup-restore-")
    return next((item for item in items if item.get("scenario") == short), None)


def memory_row(items: list[dict], scenario: str) -> dict | None:
    count = scenario.removeprefix("streaming-export-")
    return next((item for item in items if item.get("scenario") == "streaming-export" and item.get("row_count") == count), None)


def repetition_field(scenario: str, metric: str) -> str | None:
    if scenario.startswith("streaming-export-"):
        return MEMORY_REPETITION_FIELDS.get(metric)
    return WORKFLOW_REPETITION_FIELDS.get(metric)


def repetition_count(scenario: str) -> int:
    return REQUIRED_MEMORY_REPETITIONS if scenario.startswith("streaming-export-") else WORKFLOW_REPETITIONS


def read_repetitions(row: dict, scenario: str, metric: str, label: str, errors: list[str]) -> list[float] | None:
    field = repetition_field(scenario, metric)
    if field is None:
        errors.append(f"{label} {scenario}.{metric} has no registered repetition field")
        return None
    count = repetition_count(scenario)
    values = []
    for repetition in range(1, count + 1):
        raw = row.get(f"{field}_run_{repetition}")
        if not finite(raw, allow_negative=retention_metric(metric)):
            errors.append(f"{label} {scenario}.{metric} run {repetition} missing, malformed or nonfinite: {raw!r}")
            return None
        values.append(float(raw))
    return values


def registered_baseline_value(expected: dict, environment: str, metric: str) -> float | None:
    key = "constrainedBaseline" if environment == "constrained" else "baseline"
    value = (expected.get(key) or {}).get(metric)
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return number if math.isfinite(number) and number > 0 else None


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("benchmark_csv", type=Path)
    parser.add_argument("memory_csv", type=Path)
    parser.add_argument("--expected-revision", required=True)
    parser.add_argument("--environment", default="standard", choices=("standard", "constrained"))
    parser.add_argument("--baseline-benchmark-csv", type=Path, required=True)
    parser.add_argument("--baseline-memory-csv", type=Path, required=True)
    parser.add_argument("--baseline-revision", required=True)
    args = parser.parse_args()
    if not HEX40.fullmatch(args.expected_revision):
        fail("expected revision must be an exact lowercase 40-character commit SHA")
    if not HEX40.fullmatch(args.baseline_revision):
        fail("baseline revision must be an exact lowercase 40-character commit SHA")

    benchmark = rows(args.benchmark_csv)
    memory = rows(args.memory_csv)
    baseline_benchmark = rows(args.baseline_benchmark_csv)
    baseline_memory = rows(args.baseline_memory_csv)
    errors = []
    measurements = {}
    baseline_rows = {}
    timing_scales = {}

    for expected in BASELINE["workflows"]:
        scenario = expected["scenario"]
        if scenario.startswith("streaming-export-"):
            row = memory_row(memory, scenario)
            base_row = memory_row(baseline_memory, scenario)
        else:
            row = workflow_row(benchmark, scenario)
            base_row = workflow_row(baseline_benchmark, scenario)
        if row is None:
            errors.append(f"missing candidate workflow row {scenario}")
            continue
        if base_row is None:
            errors.append(f"missing same-job baseline workflow row {scenario}")
            continue
        validate_common(row, args.expected_revision, args.environment, f"candidate {scenario}", errors)
        validate_common(base_row, args.baseline_revision, args.environment, f"baseline {scenario}", errors)
        for key in ("device", "api", "abi", "heap_limit_mb"):
            if row.get(key) != base_row.get(key):
                errors.append(f"{scenario} baseline/candidate {key} metadata diverges: {base_row.get(key)!r} != {row.get(key)!r}")
        baseline_rows[scenario] = base_row
        if scenario.startswith("streaming-export-"):
            measurements[scenario] = {"backupBytes": row.get("backup_bytes"), "sourceRow": row}
            for metric, field in MEMORY_REPETITION_FIELDS.items():
                measurements[scenario][metric] = row.get(field)
        else:
            measurements[scenario] = {
                "backupBytes": row.get("backup_bytes"),
                "exportMs": row.get("export_ms"),
                "restoreMs": row.get("restore_ms"),
                "sourceRow": row,
            }

    # Establish one scenario/metric adverse-slowdown normalization factor from the
    # accepted baseline re-measured in this same job. Raw aggregate consistency is
    # validated before any normalization is accepted. The scale is never below one:
    # a fast host must not make the pre-registered numerical ceiling stricter or
    # turn environmental speed into apparent implementation evidence.
    for expected in BASELINE["workflows"]:
        scenario = expected["scenario"]
        base_row = baseline_rows.get(scenario)
        if base_row is None:
            continue
        metrics = MEMORY_REPETITION_FIELDS if scenario.startswith("streaming-export-") else WORKFLOW_REPETITION_FIELDS
        for metric in metrics:
            if not timing_metric(metric):
                continue
            registered = registered_baseline_value(expected, args.environment, metric)
            if registered is None:
                errors.append(f"{scenario}.{metric} missing positive registered baseline for timing normalization")
                continue
            base_runs = read_repetitions(base_row, scenario, metric, "baseline", errors)
            if base_runs is None:
                continue
            base_median = median(base_runs)
            field = repetition_field(scenario, metric)
            aggregate_raw = base_row.get(field)
            if not finite(aggregate_raw) or float(aggregate_raw) != base_median:
                errors.append(f"baseline {scenario}.{metric} aggregate mismatch: {aggregate_raw!r} != median repetition {base_median}")
                continue
            if base_median <= 0:
                errors.append(f"baseline {scenario}.{metric} median must be positive for timing normalization")
                continue
            timing_scales[(scenario, metric)] = max(1.0, base_median / registered)

    for expected in BASELINE["workflows"]:
        scenario = expected["scenario"]
        measured = measurements.get(scenario)
        if measured is None:
            continue
        thresholds = expected.get("constrainedThresholds") if args.environment == "constrained" else expected.get("thresholds")
        if not isinstance(thresholds, dict) or not thresholds:
            errors.append(f"{scenario} missing pre-registered {args.environment}-environment thresholds")
            continue
        for key, limit in thresholds.items():
            metric = key.removesuffix("Max")
            value = measured.get(metric)
            if not finite(value, allow_negative=retention_metric(metric)):
                errors.append(f"{scenario}.{metric} missing, malformed or nonfinite: {value!r}")
                continue
            row = measured.get("sourceRow", {})
            count = repetition_count(scenario)
            if scenario.startswith("streaming-export-") and row.get("repetitions") != str(REQUIRED_MEMORY_REPETITIONS):
                errors.append(f"{scenario}.{metric} repetition count mismatch: {row.get('repetitions')!r} != {REQUIRED_MEMORY_REPETITIONS}")
                continue
            runs = read_repetitions(row, scenario, metric, "candidate", errors)
            if runs is None:
                continue
            raw_median = median(runs)
            comparison_raw = float(value)
            if comparison_raw != raw_median:
                errors.append(f"{scenario}.{metric} aggregate mismatch: {comparison_raw} != median repetition {raw_median}")
                continue

            scale = timing_scales.get((scenario, metric), 1.0) if timing_metric(metric) else 1.0
            normalized_runs = [run / scale for run in runs]
            comparison = median(normalized_runs)
            worst = max(normalized_runs)
            normalization_note = "" if scale == 1.0 else f" (same-job timing scale {scale:.6f})"

            worst_limit = (expected.get("constrainedWorstThresholds", {}) if args.environment == "constrained" else expected.get("worstThresholds", {})).get(key)
            if worst_limit is None:
                errors.append(f"{scenario}.{metric} missing pre-registered worst-repetition threshold")
            elif worst > worst_limit:
                errors.append(f"{scenario}.{metric} worst repetition: {worst} > pre-registered worst threshold {worst_limit}{normalization_note}")

            variance = (expected.get("constrainedVarianceThresholds", {}) if args.environment == "constrained" else expected.get("varianceThresholds", {}))
            metric_variance = variance.get(metric) or {}
            delta_limit = metric_variance.get("maximumWorstToMedianDelta")
            if delta_limit is not None and comparison > 0 and not retention_metric(metric):
                # Workflow series include first-use export/restore initialization in run 1.
                # That cold cost remains bounded by median/worst timing gates, but it is not
                # a steady-state environmental-dispersion signal. Measure dispersion over
                # the warm repetitions; streaming-memory repetitions are already warmed up
                # before measurement and therefore all remain in scope. With two warm
                # workflow values, the lower median makes this the conservative warm spread.
                variance_runs = normalized_runs if scenario.startswith("streaming-export-") else normalized_runs[1:]
                variance_median = lower_median(variance_runs)
                variance_delta = max(variance_runs) - variance_median
                if variance_delta > float(delta_limit):
                    errors.append(
                        f"{scenario}.{metric} repetition variance: warm worst-to-median delta {variance_delta} exceeds "
                        f"pre-registered limit {delta_limit}{normalization_note}"
                    )
            if comparison > limit:
                errors.append(f"{scenario}.{metric} median: {comparison} > pre-registered threshold {limit}{normalization_note}")

    if errors:
        for error in errors:
            print(f"- {error}", file=sys.stderr)
        return 1
    print(f"workflow performance artifacts satisfy pre-registered thresholds at revision {args.expected_revision} with same-job baseline timing normalization")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
