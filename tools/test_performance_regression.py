#!/usr/bin/env python3
"""Negative-control tests for strict Phase 4.2A performance evidence validation."""
import json
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CHECK = ROOT / "tools/check_performance_regression.py"
REVISION = "a" * 40


def valid_measurement():
    return {
        "schemaVersion": 2,
        "measurementSchema": "pocketforge.android.performance/v2",
        "revision": REVISION,
        "measuredAtUtc": "2027-01-01T00:00:00Z",
        "device": "sdk_gphone64_x86_64",
        "hardware": "ranchu",
        "deviceClass": "android-emulator-api35-x86_64",
        "api": "35",
        "abi": "x86_64",
        "buildConfiguration": "debug",
        "repetitions": 5,
        "startup": {
            "coldStartTotalMsMedian": 1,
            "coldStartTotalMsWorst": 2,
            "coldStartTotalMsRuns": [1, 1, 1, 1, 2],
            "postLaunchTotalPssKib": 1,
            "debugApkBytes": 1,
            "debugApkSha256": "b" * 64,
        },
        "workflows": [],
    }


def run_case(measurement, expect_ok):
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "measurement.json"
        path.write_text(json.dumps(measurement))
        result = subprocess.run(
            ["python3", str(CHECK), str(path), "--startup-only", "--expected-revision", REVISION],
            text=True,
            capture_output=True,
        )
    if expect_ok and result.returncode != 0:
        raise AssertionError(f"valid control rejected: {result.stderr}")
    if not expect_ok and result.returncode == 0:
        raise AssertionError("invalid negative control was accepted")


def main():
    base = valid_measurement()
    run_case(base, True)

    cases = []
    stale = valid_measurement(); stale["revision"] = "b" * 40; cases.append(("stale revision", stale))
    malformed = valid_measurement(); malformed["revision"] = "deadbeef"; cases.append(("malformed revision", malformed))
    wrong_schema = valid_measurement(); wrong_schema["schemaVersion"] = 1; cases.append(("wrong schema", wrong_schema))
    wrong_device = valid_measurement(); wrong_device["deviceClass"] = "physical-phone"; cases.append(("wrong device class", wrong_device))
    wrong_build = valid_measurement(); wrong_build["buildConfiguration"] = "release"; cases.append(("wrong build", wrong_build))
    missing_runs = valid_measurement(); missing_runs["startup"]["coldStartTotalMsRuns"] = [1]; cases.append(("missing repetitions", missing_runs))
    nonfinite = valid_measurement(); nonfinite["startup"]["coldStartTotalMsMedian"] = float("nan"); cases.append(("nonfinite metric", nonfinite))
    regressed = valid_measurement(); regressed["startup"]["postLaunchTotalPssKib"] = 999999; cases.append(("absolute memory/package threshold regression", regressed))
    bad_digest = valid_measurement(); bad_digest["startup"]["debugApkSha256"] = "not-a-sha"; cases.append(("malformed artifact digest", bad_digest))
    missing_metric = valid_measurement(); del missing_metric["startup"]["postLaunchTotalPssKib"]; cases.append(("missing metric", missing_metric))
    mismatched_median = valid_measurement(); mismatched_median["startup"]["coldStartTotalMsMedian"] = 2; cases.append(("mismatched median", mismatched_median))
    mismatched_worst = valid_measurement(); mismatched_worst["startup"]["coldStartTotalMsWorst"] = 3; cases.append(("mismatched worst", mismatched_worst))
    wrong_api = valid_measurement(); wrong_api["api"] = "34"; cases.append(("inconsistent API metadata", wrong_api))
    wrong_abi = valid_measurement(); wrong_abi["abi"] = "arm64-v8a"; cases.append(("inconsistent ABI metadata", wrong_abi))

    for name, measurement in cases:
        run_case(measurement, False)
        print(f"negative control rejected as required: {name}")
    print("performance evidence strict-validation positive and negative controls passed")


if __name__ == "__main__":
    main()
