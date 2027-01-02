#!/usr/bin/env python3
"""Register Phase 4.2A performance thresholds from controlled accepted-baseline evidence.

The script deliberately accepts only baseline artifacts. Candidate measurements must never
influence the registration values; candidates are compared later against the committed result.
"""
import argparse
import csv
import json
import math
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASELINE_JSON = ROOT / "docs/phase42/performance/baseline-android.json"
ACCEPTED_BASELINE_SHA = "4b2c1125e3acce79b852e1a332aebf6195fe8dd4"
HEX40 = re.compile(r"^[0-9a-f]{40}$")

MEMORY_METRICS = {
    "durationMs": "duration_ms",
    "peakManagedHeapIncreaseBytes": "peak_managed_heap_increase_bytes",
    "peakManagedLiveHeapIncreaseBytes": "peak_managed_live_heap_increase_bytes",
    "peakNativeHeapIncreaseBytes": "peak_native_heap_increase_bytes",
    "peakRssIncreaseBytes": "peak_rss_increase_bytes",
    "managedHeapRetainedBytes": "managed_heap_retained_bytes",
    "nativeHeapRetainedBytes": "native_heap_retained_bytes",
    "rssRetainedBytes": "rss_retained_bytes",
}
WORKFLOW_SOURCES = [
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
WORKFLOW_MAP = {f"backup-restore-{source}": source for source in WORKFLOW_SOURCES}
CANONICAL_SCENARIOS = [
    "streaming-export-1001",
    "streaming-export-10000",
    "streaming-export-100001",
    *[f"backup-restore-{source}" for source in WORKFLOW_SOURCES],
]
ABSOLUTE_STREAMING_BUDGETS = {
    "managedHeapRetainedBytes": 2 * 1024 * 1024,
    "nativeHeapRetainedBytes": 3 * 1024 * 1024,
    "rssRetainedBytes": 10 * 1024 * 1024,
}
BOUNDED_OCCUPANCY_BUDGETS = {
    "peakManagedHeapIncreaseBytes": 5 * 1024 * 1024,
    "peakManagedLiveHeapIncreaseBytes": 5 * 1024 * 1024,
    "peakRssIncreaseBytes": 20 * 1024 * 1024,
}
VARIANCE_MEMORY_METRICS = {"durationMs", "peakNativeHeapIncreaseBytes"}
REPETITIONS = {"memory": 5, "workflow": 3}


def fail(message: str) -> None:
    raise SystemExit(f"controlled threshold registration failed: {message}")


def finite_number(text: str, allow_negative: bool = False) -> float:
    try:
        value = float(text)
    except (TypeError, ValueError):
        fail(f"nonnumeric measurement {text!r}")
    if not math.isfinite(value) or (not allow_negative and value < 0):
        fail(f"nonfinite or invalid-sign measurement {text!r}")
    return value


def integer(value: float) -> int:
    if not float(value).is_integer():
        fail(f"measurement {value} is not integral")
    return int(value)


def median(values: list[float]) -> float:
    ordered = sorted(values)
    return ordered[len(ordered) // 2]


def rows(path: Path) -> list[dict[str, str]]:
    if not path.is_file():
        fail(f"missing baseline artifact {path}")
    with path.open(newline="") as handle:
        return list(csv.DictReader(handle))


def validate_identity(items: list[dict[str, str]], environment: str, label: str) -> None:
    if not items:
        fail(f"{label} artifact contains no rows")
    revisions = {row.get("revision", "") for row in items}
    environments = {row.get("environment", "") for row in items}
    devices = {row.get("device", "") for row in items}
    apis = {row.get("api", "") for row in items}
    abis = {row.get("abi", "") for row in items}
    heaps = {row.get("heap_limit_mb", "") for row in items}
    if revisions != {ACCEPTED_BASELINE_SHA}:
        fail(f"{label} artifact revisions {sorted(revisions)} are not the accepted baseline")
    if environments != {environment}:
        fail(f"{label} artifact environments {sorted(environments)} != {environment}")
    if devices != {"Android SDK built for x86_64"} or apis != {"35"}:
        fail(f"{label} artifact device/API metadata is outside the controlled CI environment")
    if len(abis) != 1 or "x86_64" not in next(iter(abis)):
        fail(f"{label} artifact ABI metadata is outside the controlled x86_64 environment")
    if len(heaps) != 1 or not math.isfinite(float(next(iter(heaps)))) or not 128 <= float(next(iter(heaps))) <= 512:
        fail(f"{label} artifact heap-limit metadata is implausible or mixed")
    if label.endswith("memory"):
        rams = {float(row.get("ram_total_mb", "nan")) for row in items}
        if len(rams) != 1 or not math.isfinite(next(iter(rams))):
            fail(f"{label} artifact RAM metadata is malformed or mixed")
        ram = next(iter(rams))
        low, high = (1400, 1700) if environment == "constrained" else (1800, 4096)
        if not low <= ram <= high:
            fail(f"{label} artifact RAM metadata {ram} is outside the controlled {environment} range")


def memory_row(items: list[dict[str, str]], count: int) -> dict[str, str]:
    matches = [row for row in items if row.get("scenario") == "streaming-export" and row.get("row_count") == str(count)]
    if len(matches) != 1:
        fail(f"expected exactly one streaming-export/{count} baseline memory row, got {len(matches)}")
    row = matches[0]
    if row.get("repetitions") != str(REPETITIONS["memory"]):
        fail(f"streaming-export/{count} does not have exactly {REPETITIONS['memory']} repetitions")
    if row.get("measurement_protocol") != "pocketforge-memory/v2":
        fail(f"streaming-export/{count} does not use pocketforge-memory/v2")
    return row


def memory_evidence(row: dict[str, str], count: int) -> tuple[dict[str, int], dict[str, int], dict[str, int], dict[str, dict]]:
    baseline: dict[str, int] = {"backupBytes": integer(finite_number(row["backup_bytes"]))}
    medians: dict[str, int] = {}
    worsts: dict[str, int] = {}
    variances: dict[str, dict] = {}
    for camel, field in MEMORY_METRICS.items():
        allow_negative = camel.endswith("RetainedBytes")
        runs = [
            finite_number(row[f"{field}_run_{repetition}"], allow_negative=allow_negative)
            for repetition in range(1, REPETITIONS["memory"] + 1)
        ]
        measured_median = median(runs)
        reported = finite_number(row[field], allow_negative=allow_negative)
        if reported != measured_median:
            fail(f"streaming-export/{count}.{field} aggregate is not its repetition median")
        baseline[camel] = integer(measured_median)
        if camel in ABSOLUTE_STREAMING_BUDGETS:
            medians[camel] = ABSOLUTE_STREAMING_BUDGETS[camel]
            worsts[camel] = ABSOLUTE_STREAMING_BUDGETS[camel]
        elif camel in BOUNDED_OCCUPANCY_BUDGETS:
            # GC timing and resident-page reuse make small occupancy/RSS differences
            # environmentally unstable. The non-waivable streaming bound is therefore
            # the registered correctness gate; exact baseline/candidate deltas remain
            # visible in the machine-readable comparison for review.
            medians[camel] = BOUNDED_OCCUPANCY_BUDGETS[camel]
            worsts[camel] = BOUNDED_OCCUPANCY_BUDGETS[camel]
        else:
            medians[camel] = math.ceil(measured_median * 1.10)
            worsts[camel] = math.ceil(max(runs) * 1.20)
        if camel in VARIANCE_MEMORY_METRICS and measured_median > 0:
            spread = max(runs) - measured_median
            variances[camel] = {
                "baselineWorstToMedianDelta": integer(spread),
                "maximumWorstToMedianDelta": math.ceil(max(spread * 1.20, measured_median * 0.20)),
            }
    return baseline, medians, worsts, variances


def workflow_evidence(row: dict[str, str], scenario: str) -> tuple[dict[str, int], dict[str, int], dict[str, int], dict[str, dict]]:
    baseline = {"backupBytes": integer(finite_number(row["backup_bytes"]))}
    medians: dict[str, int] = {}
    worsts: dict[str, int] = {}
    variances: dict[str, dict] = {}
    for camel, field in (("exportMs", "export_ms"), ("restoreMs", "restore_ms")):
        runs = [finite_number(row[f"{field}_run_{repetition}"]) for repetition in range(1, REPETITIONS["workflow"] + 1)]
        measured_median = median(runs)
        reported = finite_number(row[field])
        if reported != measured_median:
            fail(f"{scenario}.{field} aggregate is not its repetition median")
        baseline[camel] = integer(measured_median)
        medians[camel] = math.ceil(measured_median * 1.10)
        worsts[camel] = math.ceil(max(runs) * 1.20)
        spread = max(runs) - measured_median
        variances[camel] = {
            "baselineWorstToMedianDelta": integer(spread),
            "maximumWorstToMedianDelta": math.ceil(max(spread * 1.20, measured_median * 0.20)),
        }
    return baseline, medians, worsts, variances

def update_environment(entry: dict, prefix: str, baseline: dict, thresholds: dict, worsts: dict, variances: dict) -> None:
    variance_payload = dict(variances)
    variance_payload["note"] = (
        "worst-to-median dispersion limits are registered only where the signal is stable enough "
        "for environmental variance enforcement; duration dispersion uses symmetric unclamped host-speed normalization, "
        "native-heap byte dispersion remains absolute, and GC/RSS occupancy noise remains bounded by non-waivable hard streaming budgets"
    )
    if prefix:
        entry[f"{prefix}Baseline"] = baseline
        entry[f"{prefix}Thresholds"] = {f"{key}Max": value for key, value in thresholds.items()}
        entry[f"{prefix}WorstThresholds"] = {f"{key}Max": value for key, value in worsts.items()}
        entry[f"{prefix}VarianceThresholds"] = variance_payload
    else:
        entry["baseline"] = baseline
        entry["thresholds"] = {f"{key}Max": value for key, value in thresholds.items()}
        entry["worstThresholds"] = {f"{key}Max": value for key, value in worsts.items()}
        entry["varianceThresholds"] = variance_payload

def update_startup(config: dict, startup_path: Path) -> None:
    try:
        evidence = json.loads(startup_path.read_text())
    except Exception as exc:
        fail(f"startup baseline evidence unreadable: {exc}")
    if evidence.get("revision") != ACCEPTED_BASELINE_SHA:
        fail("startup evidence is not bound to the accepted baseline revision")
    if evidence.get("measurementSchema") != "pocketforge.android.performance/v2" or evidence.get("repetitions") != 5:
        fail("startup evidence does not use the required v2 five-repetition schema")
    if evidence.get("device") != "Android SDK built for x86_64" or evidence.get("api") != "35" or "x86_64" not in str(evidence.get("abi")):
        fail("startup evidence is outside the controlled x86_64 API 35 CI device")
    if evidence.get("deviceClass") != "android-emulator-api35-x86_64" or evidence.get("buildConfiguration") != "debug":
        fail("startup evidence device class or build configuration is outside the measurement contract")
    startup = evidence.get("startup")
    if not isinstance(startup, dict):
        fail("startup evidence lacks startup measurements")
    runs = startup.get("coldStartTotalMsRuns")
    if not isinstance(runs, list) or len(runs) != 5 or any(not isinstance(x, (int, float)) or not math.isfinite(x) or x <= 0 for x in runs):
        fail("startup repetition series is missing, malformed or nonfinite")
    baseline = {
        "coldStartTotalMsMedian": integer(median([float(x) for x in runs])),
        "coldStartTotalMsRuns": [integer(float(x)) for x in runs],
        "coldStartTotalMsWorst": integer(float(max(runs))),
        "debugApkBytes": integer(finite_number(str(startup.get("debugApkBytes")))),
        "debugApkSha256": startup.get("debugApkSha256"),
        "postLaunchTotalPssKib": integer(finite_number(str(startup.get("postLaunchTotalPssKib")))),
    }
    if not isinstance(baseline["debugApkSha256"], str) or not re.fullmatch(r"[0-9a-f]{64}", baseline["debugApkSha256"]):
        fail("startup APK digest missing or malformed")
    config["startup"]["baseline"] = baseline
    # Startup wall-clock time varies with shared CI host speed even when the emulator
    # class is fixed. Absolute timing values are therefore reference measurements, while
    # acceptance applies the pre-registered ratios to the same-job accepted baseline.
    # Package size and post-launch PSS remain absolute pre-registered ceilings.
    config["startup"]["thresholds"] = {
        "debugApkBytesMax": math.ceil(baseline["debugApkBytes"] * 1.10),
        "postLaunchTotalPssKibMax": math.ceil(baseline["postLaunchTotalPssKib"] * 1.10),
    }
    config["startup"]["regressionGuardrails"] = {
        "coldStartTotalMsMedianMaxRatioToSameJobBaseline": 1.10,
        "coldStartTotalMsWorstMaxRatioToSameJobBaseline": 1.20,
        "postLaunchTotalPssKibMaxRatioToSameJobBaseline": 1.10,
        "debugApkBytesMaxRatioToSameJobBaseline": 1.10,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--standard-workflow", type=Path, required=True)
    parser.add_argument("--standard-memory", type=Path, required=True)
    parser.add_argument("--constrained-workflow", type=Path, required=True)
    parser.add_argument("--constrained-memory", type=Path, required=True)
    parser.add_argument("--startup", type=Path, required=True)
    parser.add_argument("--ci-run-id", required=True)
    parser.add_argument("--config", type=Path, default=BASELINE_JSON)
    args = parser.parse_args()
    if not args.ci_run_id.isdigit():
        fail("CI run id must be numeric")

    config = json.loads(args.config.read_text())
    environments = {
        "": (
            rows(args.standard_workflow),
            rows(args.standard_memory),
            "standard",
        ),
        "constrained": (
            rows(args.constrained_workflow),
            rows(args.constrained_memory),
            "constrained",
        ),
    }
    for prefix, (workflow_rows, memory_rows, environment) in environments.items():
        validate_identity(workflow_rows, environment, f"{environment} workflow")
        validate_identity(memory_rows, environment, f"{environment} memory")
        existing = {entry.get("scenario"): entry for entry in config["workflows"]}
        unknown = sorted(set(existing) - set(CANONICAL_SCENARIOS))
        if unknown:
            fail(f"baseline configuration contains unrecognized workflow scenarios {unknown}")
        canonical_entries = []
        for scenario in CANONICAL_SCENARIOS:
            entry = existing.get(scenario)
            if entry is None:
                entry = {
                    "scenario": scenario,
                    "environment": "standard",
                    "evidenceRevision": ACCEPTED_BASELINE_SHA,
                }
            if scenario.startswith("streaming-export-"):
                count = int(scenario.removeprefix("streaming-export-"))
                baseline, medians, worsts, variances = memory_evidence(memory_row(memory_rows, count), count)
                entry.setdefault("rowCount", count)
            elif scenario in WORKFLOW_MAP:
                source = WORKFLOW_MAP[scenario]
                matches = [row for row in workflow_rows if row.get("scenario") == source]
                if len(matches) != 1:
                    fail(f"expected exactly one {source} baseline workflow row, got {len(matches)}")
                baseline, medians, worsts, variances = workflow_evidence(matches[0], scenario)
                record_count = matches[0].get("record_count", "")
                if re.fullmatch(r"\d+", record_count):
                    entry.setdefault("rowCount", int(record_count))
            else:
                fail(f"unrecognized registered workflow scenario {scenario}")
            update_environment(entry, prefix, baseline, medians, worsts, variances)
            canonical_entries.append(entry)
        config["workflows"] = canonical_entries

    update_startup(config, args.startup)
    source = config.setdefault("source", {})
    for obsolete_key in ("preRegistrationNote", "ciRunId", "localDevice", "localMeasurementDateUtc", "reviewedHeadSha"):
        source.pop(obsolete_key, None)
    source["benchmarkArtifact"] = "controlled accepted-baseline artifacts revalidated in the same CI job as the candidate; thresholds registered before final candidate comparison"
    source["controlledThresholdRegistration"] = {
        "ciRunId": args.ci_run_id,
        "method": "baseline-only registration: medians capped at 110% of accepted-baseline medians and worst repetitions capped at 120% of accepted-baseline worst repetitions; streaming occupancy/retention uses pre-existing absolute hard bounds because GC/RSS noise is environmental; duration and native-heap medians/worsts use 110%/120% of the accepted baseline, with absolute dispersion variance limits; no candidate measurements were inputs",
        "registeredAtUtc": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
    }
    args.config.write_text(json.dumps(config, indent=2) + "\n")
    print(f"controlled baseline thresholds registered in {args.config} from CI run {args.ci_run_id}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
