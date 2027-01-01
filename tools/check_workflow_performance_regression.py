#!/usr/bin/env python3
"""Compare CI benchmark workflow artifacts with pre-registered Phase 4.2A thresholds."""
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


REQUIRED_MEMORY_REPETITIONS = 5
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


def median(values: list[float]) -> float:
    ordered = sorted(values)
    return ordered[len(ordered) // 2]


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


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("benchmark_csv", type=Path)
    parser.add_argument("memory_csv", type=Path)
    parser.add_argument("--expected-revision", required=True)
    parser.add_argument("--environment", default="standard")
    args = parser.parse_args()
    if not HEX40.fullmatch(args.expected_revision):
        fail("expected revision must be an exact lowercase 40-character commit SHA")

    benchmark = rows(args.benchmark_csv)
    memory = rows(args.memory_csv)
    errors = []
    measurements = {}

    for expected in BASELINE["workflows"]:
        scenario = expected["scenario"]
        if scenario.startswith("streaming-export-"):
            count = scenario.removeprefix("streaming-export-")
            row = next((item for item in memory if item.get("scenario") == "streaming-export" and item.get("row_count") == count), None)
            if row is None:
                errors.append(f"missing memory workflow row {scenario}")
                continue
            validate_common(row, args.expected_revision, args.environment, scenario, errors)
            measurements[scenario] = {
                "backupBytes": row.get("backup_bytes"),
                "sourceRow": row,
            }
            for metric, field in MEMORY_REPETITION_FIELDS.items():
                measurements[scenario][metric] = row.get(field)
        else:
            short = scenario.removeprefix("backup-restore-")
            row = next((item for item in benchmark if item.get("scenario") == short), None)
            if row is None:
                errors.append(f"missing benchmark workflow row {scenario}")
                continue
            validate_common(row, args.expected_revision, args.environment, scenario, errors)
            measurements[scenario] = {
                "backupBytes": row.get("backup_bytes"),
                "exportMs": row.get("export_ms"),
                "restoreMs": row.get("restore_ms"),
                "sourceRow": row,
            }

    for expected in BASELINE["workflows"]:
        scenario = expected["scenario"]
        measured = measurements.get(scenario)
        if measured is None:
            continue
        if args.environment == "constrained":
            thresholds = expected.get("constrainedThresholds")
            if not isinstance(thresholds, dict) or not thresholds:
                errors.append(f"{scenario} missing pre-registered constrained-environment thresholds")
                continue
        else:
            thresholds = expected["thresholds"]
        for key, limit in thresholds.items():
            metric = key.removesuffix("Max")
            value = measured.get(metric)
            if not finite(value, allow_negative=retention_metric(metric)):
                errors.append(f"{scenario}.{metric} missing, malformed or nonfinite: {value!r}")
                continue
            comparison = float(value)
            if scenario.startswith("backup-restore-"):
                row = measured.get("sourceRow", {})
                repetition_field = {"exportMs": "export_ms", "restoreMs": "restore_ms"}.get(metric)
                if repetition_field is not None:
                    runs = []
                    malformed_run = False
                    for repetition in range(1, 4):
                        run_value = row.get(f"{repetition_field}_run_{repetition}")
                        if not finite(run_value):
                            errors.append(f"{scenario}.{metric} run {repetition} missing, malformed or nonfinite: {run_value!r}")
                            malformed_run = True
                            break
                        runs.append(float(run_value))
                    if malformed_run:
                        continue
                    repetition_median = median(runs)
                    if repetition_median != comparison:
                        errors.append(
                            f"{scenario}.{metric} aggregate mismatch: {comparison} != median repetition {repetition_median}"
                        )
                        continue
                    worst = max(runs)
                    worst_limit = (expected.get("constrainedWorstThresholds", {}) if args.environment == "constrained" else expected.get("worstThresholds", {})).get(key)
                    if worst_limit is None:
                        errors.append(f"{scenario}.{metric} missing pre-registered worst-repetition threshold")
                    elif worst > worst_limit:
                        errors.append(f"{scenario}.{metric} worst repetition: {worst} > pre-registered worst threshold {worst_limit}")
                    variance = (expected.get("constrainedVarianceThresholds", {}) if args.environment == "constrained" else expected.get("varianceThresholds", {}))
                    metric_variance = variance.get(metric) or {}
                    delta_limit = metric_variance.get("maximumWorstToMedianDelta")
                    if delta_limit is not None and comparison > 0 and worst - comparison > float(delta_limit):
                        errors.append(
                            f"{scenario}.{metric} repetition variance: worst-to-median delta {worst - comparison} exceeds pre-registered limit {delta_limit}"
                        )
            if scenario.startswith("streaming-export-"):
                row = measured.get("sourceRow", {})
                if row.get("repetitions") != str(REQUIRED_MEMORY_REPETITIONS):
                    errors.append(
                        f"{scenario}.{metric} repetition count mismatch: "
                        f"{row.get('repetitions')!r} != {REQUIRED_MEMORY_REPETITIONS}"
                    )
                    continue
                repetition_field = MEMORY_REPETITION_FIELDS.get(metric)
                if repetition_field is None:
                    errors.append(f"{scenario}.{metric} has no registered repetition field")
                    continue
                runs = []
                malformed_run = False
                for repetition in range(1, REQUIRED_MEMORY_REPETITIONS + 1):
                    run_value = row.get(f"{repetition_field}_run_{repetition}")
                    if not finite(run_value, allow_negative=retention_metric(metric)):
                        errors.append(f"{scenario}.{metric} run {repetition} missing, malformed or nonfinite: {run_value!r}")
                        malformed_run = True
                        break
                    runs.append(float(run_value))
                if malformed_run:
                    continue
                repetition_median = median(runs)
                if repetition_median != comparison:
                    errors.append(
                        f"{scenario}.{metric} aggregate mismatch: {comparison} != median repetition {repetition_median}"
                    )
                    continue
                worst = max(runs)
                worst_limit = (expected.get("constrainedWorstThresholds", {}) if args.environment == "constrained" else expected.get("worstThresholds", {})).get(key)
                if worst_limit is None:
                    errors.append(f"{scenario}.{metric} missing pre-registered worst-repetition threshold")
                elif worst > worst_limit:
                    errors.append(f"{scenario}.{metric} worst repetition: {worst} > pre-registered worst threshold {worst_limit}")
                variance = (expected.get("constrainedVarianceThresholds", {}) if args.environment == "constrained" else expected.get("varianceThresholds", {}))
                metric_variance = variance.get(metric) or {}
                delta_limit = metric_variance.get("maximumWorstToMedianDelta")
                if delta_limit is not None and comparison > 0 and not retention_metric(metric):
                    if worst - comparison > float(delta_limit):
                        errors.append(
                            f"{scenario}.{metric} repetition variance: worst-to-median delta {worst - comparison} exceeds "
                            f"pre-registered limit {delta_limit}"
                        )
            if comparison > limit:
                errors.append(f"{scenario}.{metric} median: {comparison} > pre-registered threshold {limit}")

    if errors:
        for error in errors:
            print(f"- {error}", file=sys.stderr)
        return 1
    print(f"workflow performance artifacts satisfy pre-registered thresholds at revision {args.expected_revision}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
