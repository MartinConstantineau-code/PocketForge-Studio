#!/usr/bin/env python3
"""Positive and negative controls for baseline-only performance threshold registration."""
import csv
import json
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import test_phase41_baseline_artifact_negative as baseline_fixtures

SCRIPT = ROOT / "tools/register_controlled_performance_thresholds.py"
SOURCE_CONFIG = ROOT / "docs/phase42/performance/baseline-android.json"
REV = baseline_fixtures.REV


def write_startup(path: Path):
    payload = {
        "measurementSchema": "pocketforge.android.performance/v2",
        "schemaVersion": 2,
        "revision": REV,
        "repetitions": 5,
        "device": baseline_fixtures.fixtures.DEVICE,
        "deviceClass": "android-emulator-api35-x86_64",
        "api": "35",
        "abi": "x86_64",
        "buildConfiguration": "debug",
        "startup": {
            "coldStartTotalMsMedian": 100,
            "coldStartTotalMsWorst": 110,
            "coldStartTotalMsRuns": [90, 100, 100, 105, 110],
            "postLaunchTotalPssKib": 1000,
            "debugApkBytes": 2000,
            "debugApkSha256": "a" * 64,
        },
    }
    path.write_text(json.dumps(payload, indent=2) + "\n")


def invoke(root: Path):
    return subprocess.run(
        [
            "python3", str(SCRIPT),
            "--standard-workflow", str(root / "phase41-baseline-standard-benchmark-results.csv"),
            "--standard-memory", str(root / "phase41-baseline-standard-benchmark-results-memory.csv"),
            "--constrained-workflow", str(root / "phase41-baseline-constrained-benchmark-results.csv"),
            "--constrained-memory", str(root / "phase41-baseline-constrained-benchmark-results-memory.csv"),
            "--startup", str(root / "startup.json"),
            "--ci-run-id", "12345",
            "--config", str(root / "baseline-android.json"),
        ],
        cwd=ROOT, capture_output=True, text=True,
    )


def make_fixture(root: Path):
    baseline_fixtures.write_artifact(root, "standard")
    baseline_fixtures.write_artifact(root, "constrained")
    write_startup(root / "startup.json")
    (root / "baseline-android.json").write_text(SOURCE_CONFIG.read_text())


def rewrite_workflow(path: Path, rows):
    with path.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=rows[0].keys())
        writer.writeheader(); writer.writerows(rows)


def main():
    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        make_fixture(root)
        result = invoke(root)
        if result.returncode != 0:
            raise AssertionError(f"valid controlled baseline evidence rejected\n{result.stderr}")
        config = json.loads((root / "baseline-android.json").read_text())
        scenarios = [entry["scenario"] for entry in config["workflows"]]
        expected = {"backup-restore-100mb-workspace", "backup-restore-many-small-files", "backup-restore-insufficient-storage-pressure"}
        if not expected.issubset(set(scenarios)):
            raise AssertionError("registration did not upsert the complete workflow inventory")
        if len(config["workflows"]) != 13:
            raise AssertionError(f"expected 13 canonical workflow registrations, got {len(config['workflows'])}")
        for entry in config["workflows"]:
            if not entry.get("constrainedThresholds") or not entry.get("constrainedWorstThresholds"):
                raise AssertionError(f"missing constrained registration for {entry['scenario']}")
        if "preRegistrationNote" in config.get("source", {}):
            raise AssertionError("provisional pre-registration note survived controlled registration")
        print("accepted valid: complete controlled baseline-only registration")

    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        make_fixture(root)
        rows = list(csv.DictReader((root / "phase41-baseline-standard-benchmark-results.csv").open()))
        rows[0]["revision"] = "d" * 40
        rewrite_workflow(root / "phase41-baseline-standard-benchmark-results.csv", rows)
        result = invoke(root)
        if result.returncode == 0:
            raise AssertionError("candidate/substituted workflow revision accepted as baseline evidence")
        print("rejected: non-baseline workflow revision")

    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        make_fixture(root)
        startup = json.loads((root / "startup.json").read_text())
        startup["deviceClass"] = "uncontrolled-device"
        (root / "startup.json").write_text(json.dumps(startup, indent=2) + "\n")
        result = invoke(root)
        if result.returncode == 0:
            raise AssertionError("uncontrolled startup device class accepted")
        print("rejected: uncontrolled startup device class")

    print("controlled threshold registration controls passed")


if __name__ == "__main__":
    main()
