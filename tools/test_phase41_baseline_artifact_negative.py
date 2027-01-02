#!/usr/bin/env python3
"""Positive and negative controls for Phase 4.1 baseline revalidation artifacts."""
import csv
import json
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import collect_benchmark_evidence as collector
import test_downloaded_artifact_negative as fixtures

SCRIPT = ROOT / "tools/validate_phase41_baseline_artifact.py"
REV = "4b2c1125e3acce79b852e1a332aebf6195fe8dd4"
SCENARIOS = fixtures.BENCH_SCENARIOS


def write_artifact(root, environment="standard"):
    bench_rows = []
    for scenario in SCENARIOS:
        row = fixtures.bench_row(scenario, environment)
        row["revision"] = REV
        bench_rows.append(row)
    memory_rows = [
        fixtures.memory_row("streaming-export", "1001", environment),
        fixtures.memory_row("streaming-export", "10000", environment),
        fixtures.memory_row("streaming-export", "100001", environment),
        fixtures.memory_row("buffering-negative-control", "100001", environment, control=True),
    ]
    for row in memory_rows:
        row["revision"] = REV
    stem = "phase41-baseline-constrained-benchmark-results" if environment == "constrained" else "phase41-baseline-standard-benchmark-results"
    bench_base = root / stem
    memory_base = root / f"{stem}-memory"
    fixtures.write_pair(bench_base, collector.EXPECTED_HEADER.split(","), bench_rows, environment)
    fixtures.write_pair(memory_base, collector.EXPECTED_MEMORY_HEADER.split(","), memory_rows, environment)
    driver = {
        "schemaVersion": 1,
        "driverMetadataSchema": "pocketforge.android-driver-environment/v1",
        "revision": REV,
        "environment": environment,
        "device": fixtures.DEVICE,
        "api": "35",
        "abi": "x86_64",
        "heapLimitMb": 192,
        "ramTotalMb": 1536 if environment == "constrained" else 2048,
        "captureChannel": "host-adb",
    }
    (root / f"phase41-baseline-{environment}-driver-environment.json").write_text(json.dumps(driver, indent=2) + "\n")
    return bench_base.with_suffix(".csv"), memory_base.with_suffix(".csv")


def run(bench, memory):
    return subprocess.run(
        ["python3", str(SCRIPT), str(bench), REV, str(memory)],
        cwd=ROOT, capture_output=True, text=True,
    )


def expect(bench, memory, ok, label):
    result = run(bench, memory)
    if ok and result.returncode != 0:
        raise AssertionError(f"{label}: valid baseline artifact rejected\n{result.stderr}")
    if not ok and result.returncode == 0:
        raise AssertionError(f"{label}: manipulated baseline artifact accepted")
    print(("accepted valid" if ok else "rejected") + f": {label}")


def rewrite_bench(csv_path, rows):
    with csv_path.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=collector.EXPECTED_HEADER.split(","))
        writer.writeheader(); writer.writerows(rows)
    json_path = csv_path.with_suffix(".json")
    payload = json.loads(json_path.read_text())
    payload["measurements"] = rows
    json_path.write_text(json.dumps(payload, indent=2) + "\n")


def rewrite_memory(csv_path, rows):
    with csv_path.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=collector.EXPECTED_MEMORY_HEADER.split(","))
        writer.writeheader(); writer.writerows(rows)
    json_path = csv_path.with_suffix(".json")
    payload = json.loads(json_path.read_text())
    payload["measurements"] = rows
    json_path.write_text(json.dumps(payload, indent=2) + "\n")


def main():
    with tempfile.TemporaryDirectory() as td:
        bench, memory = write_artifact(Path(td))
        expect(bench, memory, True, "standard baseline artifact")
        rows = list(csv.DictReader(bench.open()))
        extra = dict(rows[0]); extra["scenario"] = "substituted-row"
        rewrite_bench(bench, rows + [extra])
        expect(bench, memory, False, "unexpected substituted workflow row")
        rows = list(csv.DictReader(bench.open()))
        rows[0]["export_ms"] = "11"
        rewrite_bench(bench, rows)
        expect(bench, memory, False, "aggregate export median mismatch")
        # A historical baseline may truthfully expose a pre-existing hard-budget
        # violation. That performance fact must remain visible in comparison evidence,
        # not stop candidate measurement; strict budget enforcement remains mandatory
        # for candidate artifacts and is covered by downloaded-artifact negative tests.
        bench, memory = write_artifact(Path(td))
        memory_rows = list(csv.DictReader(memory.open()))
        victim = next(row for row in memory_rows if row["scenario"] == "streaming-export" and row["row_count"] == "100001")
        victim["peak_managed_heap_increase_bytes_run_1"] = str(6 * 1024 * 1024)
        rewrite_memory(memory, memory_rows)
        expect(bench, memory, True, "baseline hard-budget violation remains visible reference evidence")
    with tempfile.TemporaryDirectory() as td:
        bench, memory = write_artifact(Path(td), "constrained")
        expect(bench, memory, True, "constrained baseline artifact")
    print("phase41 baseline artifact negative controls passed")


if __name__ == "__main__":
    main()
