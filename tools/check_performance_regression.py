"""Validate Android performance measurements against the pre-registered Phase 4.2A baseline."""
from pathlib import Path
import argparse
import json
import math
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
BASELINE = ROOT / "docs/phase42/performance/baseline-android.json"
HEX40 = re.compile(r"^[0-9a-f]{40}$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")


def fail(msg: str) -> None:
    print(f"performance regression check failed: {msg}", file=sys.stderr)
    raise SystemExit(1)


def load_json(path: Path):
    try:
        return json.loads(path.read_text())
    except (OSError, json.JSONDecodeError) as exc:
        fail(f"malformed or unreadable JSON evidence {path}: {exc}")


def finite_number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def require_finite(container: dict, key: str, label: str, errors: list[str], minimum: float = 0) -> None:
    value = container.get(key)
    if not finite_number(value) or value < minimum:
        errors.append(f"{label}.{key} must be a finite number >= {minimum}")


def validate_contract(measurement: dict, baseline: dict, expected_revision: str | None) -> list[str]:
    errors = []
    contract = baseline["measurementContract"]
    if measurement.get("schemaVersion") != contract["schemaVersion"]:
        errors.append(f"measurement schemaVersion must be {contract['schemaVersion']}")
    if measurement.get("measurementSchema") != contract["measurementSchema"]:
        errors.append("measurementSchema mismatch")
    revision = measurement.get("revision")
    if not isinstance(revision, str) or not HEX40.fullmatch(revision):
        errors.append("measurement must carry an exact lowercase 40-character source revision")
    elif expected_revision and revision != expected_revision:
        errors.append(f"measurement revision {revision} does not match expected CI head {expected_revision}")
    if measurement.get("deviceClass") != contract["deviceClass"]:
        errors.append(f"device class {measurement.get('deviceClass')!r} does not match required {contract['deviceClass']!r}")
    if measurement.get("buildConfiguration") != contract["buildConfiguration"]:
        errors.append("build configuration mismatch")
    if measurement.get("repetitions") != contract["requiredRepetitions"]:
        errors.append("required repetition count mismatch")
    for key in ("device", "hardware", "api", "abi", "measuredAtUtc"):
        if not isinstance(measurement.get(key), str) or not measurement.get(key):
            errors.append(f"missing measurement metadata {key}")
    if measurement.get("api") != "35":
        errors.append(f"API metadata {measurement.get('api')!r} does not match controlled API 35 environment")
    if "x86_64" not in str(measurement.get("abi") or ""):
        errors.append(f"ABI metadata {measurement.get('abi')!r} does not match controlled x86_64 environment")
    return errors


def validate_startup(measurement: dict, errors: list[str]) -> None:
    startup = measurement.get("startup")
    if not isinstance(startup, dict):
        errors.append("missing startup object")
        return
    for key in (
        "coldStartTotalMsMedian",
        "coldStartTotalMsWorst",
        "postLaunchTotalPssKib",
        "debugApkBytes",
    ):
        require_finite(startup, key, "startup", errors, minimum=0)
    runs = startup.get("coldStartTotalMsRuns")
    repetitions = measurement.get("repetitions")
    if not isinstance(runs, list) or len(runs) != repetitions:
        errors.append("startup repetition list is missing or does not match the required count")
    elif any(not finite_number(value) or value <= 0 for value in runs):
        errors.append("startup repetitions must all be finite positive numbers")
    digest = startup.get("debugApkSha256")
    if not isinstance(digest, str) or not HEX64.fullmatch(digest):
        errors.append("debugApkSha256 must be a lowercase SHA-256 hex digest")
    if finite_number(startup.get("coldStartTotalMsMedian")) and finite_number(startup.get("coldStartTotalMsWorst")):
        if startup["coldStartTotalMsWorst"] < startup["coldStartTotalMsMedian"]:
            errors.append("worst startup time cannot be below median startup time")
    if isinstance(runs, list) and runs and all(finite_number(value) for value in runs):
        ordered = sorted(runs)
        middle = len(ordered) // 2
        expected_median = ordered[middle] if len(ordered) % 2 else (ordered[middle - 1] + ordered[middle]) / 2
        if startup.get("coldStartTotalMsMedian") != expected_median:
            errors.append("startup median does not match the supplied repetitions")
        if startup.get("coldStartTotalMsWorst") != max(runs):
            errors.append("startup worst value does not match the supplied repetitions")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("measurement", type=Path)
    parser.add_argument("--startup-only", action="store_true")
    parser.add_argument("--expected-revision")
    args = parser.parse_args()
    baseline = load_json(BASELINE)
    measurement = load_json(args.measurement)
    if not isinstance(measurement, dict):
        fail("measurement root must be a JSON object")

    errors = validate_contract(measurement, baseline, args.expected_revision)
    validate_startup(measurement, errors)

    startup = measurement.get("startup", {}) if isinstance(measurement.get("startup"), dict) else {}
    for key, limit in baseline["startup"]["thresholds"].items():
        metric = key.removesuffix("Max")
        value = startup.get(metric)
        if value is None:
            errors.append(f"missing startup metric {metric}")
        elif finite_number(value) and value > limit:
            errors.append(f"startup {metric}: {value} > {limit}")

    measured = {row.get("scenario"): row for row in measurement.get("workflows", []) if isinstance(row, dict)}
    workflow_rows = [] if args.startup_only else baseline["workflows"]
    for expected in workflow_rows:
        row = measured.get(expected["scenario"])
        if row is None:
            errors.append(f"missing workflow {expected['scenario']}")
            continue
        for key, limit in expected["thresholds"].items():
            metric = key.removesuffix("Max")
            value = row.get(metric)
            if not finite_number(value):
                errors.append(f"{expected['scenario']} missing or nonfinite {metric}")
            elif value > limit:
                errors.append(f"{expected['scenario']} {metric}: {value} > {limit}")
    if errors:
        for item in errors:
            print(f"- {item}", file=sys.stderr)
        return 1
    print(f"performance measurement satisfies pre-registered baseline thresholds at revision {measurement['revision']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
