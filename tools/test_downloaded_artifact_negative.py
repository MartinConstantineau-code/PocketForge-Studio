#!/usr/bin/env python3
"""Negative controls for independent downloaded benchmark artifact validation."""
import csv
import json
import subprocess
import shutil
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import collect_benchmark_evidence as collector

SCRIPT = ROOT / "tools/validate_downloaded_artifact.py"
REV = "c" * 40
DEVICE = "Android SDK built for x86_64"
BENCH_SCENARIOS = ["1k-records", "10k-records", "100k-records", "100mb-workspace", "many-small-files",
                   "ten-project-recovery", "binary-workspace-content", "legacy-import",
                   "interrupted-restoration-retry", "insufficient-storage-pressure"]


def bench_row(scenario, environment):
    return {
        "scenario": scenario,
        "export_baseline_heap_bytes": "100", "export_peak_heap_bytes": "200", "export_heap_increase_bytes": "100",
        "export_baseline_rss_bytes": "1000", "export_peak_rss_bytes": "1100", "export_rss_increase_bytes": "100",
        "export_ms": "10", "export_ms_run_1": "10", "export_ms_run_2": "10", "export_ms_run_3": "10",
        "restore_baseline_heap_bytes": "100", "restore_peak_heap_bytes": "200", "restore_heap_increase_bytes": "100",
        "restore_baseline_rss_bytes": "1000", "restore_peak_rss_bytes": "1100", "restore_rss_increase_bytes": "100",
        "restore_ms": "20", "restore_ms_run_1": "20", "restore_ms_run_2": "20", "restore_ms_run_3": "20", "backup_bytes": "1000", "record_count": "10",
        "revision": REV, "device": DEVICE, "api": "35", "abi": "x86_64", "heap_limit_mb": "192",
        "environment": environment, "expected_outcome": "pass", "actual_outcome": "pass", "extra": "",
    }


def memory_row(scenario, count, environment, control=False):
    managed = str(6 * 1024 * 1024) if control else "100"
    row = {
        "scenario": scenario, "row_count": count, "backup_bytes": "1000", "uncompressed_estimate_bytes": "10000",
        "baseline_managed_heap_bytes": "1000", "peak_managed_heap_bytes": "1100",
        "peak_managed_heap_increase_bytes": managed, "post_managed_heap_bytes": "1010", "managed_heap_retained_bytes": "10",
        "peak_managed_live_heap_bytes": "1050", "peak_managed_live_heap_increase_bytes": "50",
        "baseline_native_heap_bytes": "1000", "peak_native_heap_bytes": "1100", "peak_native_heap_increase_bytes": "100",
        "post_native_heap_bytes": "1010", "native_heap_retained_bytes": "10",
        "baseline_rss_bytes": "10000", "peak_rss_bytes": "10100", "peak_rss_increase_bytes": "100",
        "post_rss_bytes": "10010", "rss_retained_bytes": "10", "duration_ms": "100",
        "revision": REV, "device": DEVICE, "api": "35", "abi": "x86_64", "heap_limit_mb": "192",
        "ram_total_mb": "1536" if environment == "constrained" else "2048",
        "environment": environment, "repetitions": "5",
        "occupancy_sample_count": "10", "native_rss_sample_count": "10",
        "gc_samples_requested": "4", "gc_samples_confirmed": "4", "post_gc_confirmed": "true",
        "measurement_protocol": "pocketforge-memory/v2",
        "warmup_methodology": "prime-export-memory-measured-then-five-duration-only-plus-memory-measured-pairs",
    }
    for metric in collector.MEMORY_REPETITION_METRICS:
        value = row[metric]
        for repetition in range(1, 6):
            row[f"{metric}_run_{repetition}"] = value
    return row


def write_pair(base, fieldnames, rows, environment):
    csv_path = base.with_suffix(".csv")
    with csv_path.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(rows)
    payload = {"environment": environment, "header": fieldnames, "measurements": rows}
    base.with_suffix(".json").write_text(json.dumps(payload, indent=2) + "\n")


def write_artifact(root, environment="standard"):
    bench_rows = [bench_row(s, environment) for s in BENCH_SCENARIOS]
    memory_rows = [
        memory_row("streaming-export", "1001", environment),
        memory_row("streaming-export", "10000", environment),
        memory_row("streaming-export", "100001", environment),
        memory_row("buffering-negative-control", "100001", environment, control=True),
    ]
    stem = "benchmark-results-constrained" if environment == "constrained" else "benchmark-results"
    bench_base = root / stem
    memory_base = root / f"{stem}-memory"
    write_pair(bench_base, collector.EXPECTED_HEADER.split(","), bench_rows, environment)
    write_pair(memory_base, collector.EXPECTED_MEMORY_HEADER.split(","), memory_rows, environment)
    driver = {
        "schemaVersion": 1,
        "driverMetadataSchema": "pocketforge.android-driver-environment/v1",
        "revision": REV,
        "environment": environment,
        "device": DEVICE,
        "api": "35",
        "abi": "x86_64",
        "heapLimitMb": 192,
        "ramTotalMb": 1536 if environment == "constrained" else 2048,
        "captureChannel": "host-adb",
    }
    driver_name = "benchmark-constrained-driver-environment.json" if environment == "constrained" else "benchmark-driver-environment.json"
    (root / driver_name).write_text(json.dumps(driver, indent=2) + "\n")
    return bench_base.with_suffix(".csv"), memory_base.with_suffix(".csv")


def rewrite_benchmark(csv_path, rows):
    with csv_path.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=collector.EXPECTED_HEADER.split(","))
        writer.writeheader(); writer.writerows(rows)
    json_path = csv_path.with_suffix(".json")
    payload = json.loads(json_path.read_text())
    payload["measurements"] = rows
    json_path.write_text(json.dumps(payload, indent=2) + "\n")


def validate(csv_path, memory_path):
    return subprocess.run(
        ["python3", str(SCRIPT), str(csv_path), REV, str(memory_path)],
        capture_output=True, text=True, cwd=ROOT,
    )


def expect(csv_path, memory_path, ok, label):
    result = validate(csv_path, memory_path)
    if ok and result.returncode != 0:
        raise AssertionError(f"{label}: valid artifact rejected\n{result.stderr}")
    if not ok and result.returncode == 0:
        raise AssertionError(f"{label}: manipulated artifact accepted")
    print(("accepted valid" if ok else "rejected") + f": {label}")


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
        root = Path(td)
        bench, memory = write_artifact(root)
        expect(bench, memory, True, "standard artifact")
        base_benchmark_rows = list(csv.DictReader(bench.open()))

        rows = list(csv.DictReader(memory.open()))
        manipulated = [dict(r) for r in rows]
        for row in manipulated:
            row["environment"] = "standard"
            row["api"] = "1"
            row["abi"] = "bogus-abi"
            row["heap_limit_mb"] = "99999"
        rewrite_memory(memory, manipulated)
        expect(bench, memory, False, "reproduced API/ABI/heap substitution")

        rows = [dict(r) for r in rows]
        rows[0]["environment"] = "constrained"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "mixed environment metadata")

        rows = [dict(r) for r in rows]
        rows[0]["environment"] = "standard"
        rows[0]["device"] = "substituted-device"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "benchmark/memory device divergence")

        rows = [dict(r) for r in rows]
        rows[0]["device"] = DEVICE
        rows[0]["ram_total_mb"] = "128"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "implausible RAM metadata")

        rows = [dict(r) for r in rows]
        rows[0]["ram_total_mb"] = "2049"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "mixed valid-range RAM metadata")

        rows = [dict(r) for r in rows]
        rows[0]["ram_total_mb"] = "2048"
        rows[0]["gc_samples_confirmed"] = "0"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "unconfirmed GC evidence")

        rows = [dict(r) for r in rows]
        rows[0]["gc_samples_confirmed"] = "4"
        rows[0]["peak_managed_heap_increase_bytes_run_3"] = "99999999"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "hard per-run streaming peak violation")

        # Restore valid memory evidence, then prove host-independent driver metadata is mandatory
        # and cross-checked rather than decorative.
        rows = [dict(r) for r in rows]
        rows[0]["peak_managed_heap_increase_bytes_run_3"] = "100"
        rows[0]["peak_managed_live_heap_increase_bytes_run_3"] = "150"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "live-memory repetition exceeding occupancy")

        rows = [dict(r) for r in rows]
        rows[0]["peak_managed_live_heap_increase_bytes_run_3"] = "50"
        rows[0]["peak_managed_live_heap_bytes"] = "1200"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "aggregate live-memory peak exceeding occupancy")

        rows = [dict(r) for r in rows]
        rows[0]["peak_managed_live_heap_bytes"] = "1050"
        rows[0]["managed_heap_retained_bytes_run_2"] = "-Infinity"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "negative-infinity signed retention repetition")

        rows = [dict(r) for r in rows]
        rows[0]["managed_heap_retained_bytes_run_2"] = "10"
        rewrite_memory(memory, rows)
        driver_path = root / "benchmark-driver-environment.json"
        original_driver = driver_path.read_text()
        driver_path.unlink()
        expect(bench, memory, False, "missing independent host driver metadata")
        driver_path.write_text(original_driver)
        driver = json.loads(original_driver)
        driver["heapLimitMb"] = 256
        driver_path.write_text(json.dumps(driver, indent=2) + "\n")
        expect(bench, memory, False, "host driver/in-process heap divergence")

        benchmark_rows = [dict(row) for row in base_benchmark_rows]
        benchmark_rows[0]["export_ms_run_2"] = "unavailable"
        rewrite_benchmark(bench, benchmark_rows)
        expect(bench, memory, False, "successful workflow row missing repetition evidence")

        benchmark_rows = [dict(row) for row in base_benchmark_rows]
        extra = dict(benchmark_rows[0])
        extra["scenario"] = "substituted-extra-scenario"
        rewrite_benchmark(bench, benchmark_rows + [extra])
        expect(bench, memory, False, "unexpected extra workflow scenario")

        memory_json_path = memory.with_suffix(".json")
        original_memory_json = memory_json_path.read_text()
        memory_payload = json.loads(original_memory_json)
        memory_payload["measurements"] = memory_payload["measurements"] + [dict(memory_payload["measurements"][0])]
        memory_json_path.write_text(json.dumps(memory_payload, indent=2) + "\n")
        expect(bench, memory, False, "duplicate memory record hidden in JSON companion")
        memory_json_path.write_text(original_memory_json)

        benchmark_json_path = bench.with_suffix(".json")
        original_benchmark_json = benchmark_json_path.read_text()
        benchmark_payload = json.loads(original_benchmark_json)
        benchmark_payload["measurements"] = benchmark_payload["measurements"] + [dict(benchmark_payload["measurements"][0])]
        benchmark_json_path.write_text(json.dumps(benchmark_payload, indent=2) + "\n")
        expect(bench, memory, False, "duplicate workflow record hidden in JSON companion")
        benchmark_json_path.write_text(original_benchmark_json)

        benchmark_rows = [dict(row) for row in base_benchmark_rows]
        benchmark_rows[0]["actual_outcome"] = "failure: injected"
        rewrite_benchmark(bench, benchmark_rows)
        expect(bench, memory, False, "expected-success row with observed failure outcome")

    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        bench, memory = write_artifact(root, "standard")
        comparison = root / "benchmark-results-comparison.csv"
        comparison_memory = root / "benchmark-results-comparison-memory.csv"
        for source, target in (
            (bench, comparison),
            (bench.with_suffix(".json"), comparison.with_suffix(".json")),
            (memory, comparison_memory),
            (memory.with_suffix(".json"), comparison_memory.with_suffix(".json")),
        ):
            shutil.copyfile(source, target)
        shutil.copyfile(root / "benchmark-driver-environment.json", root / "benchmark-comparison-driver-environment.json")
        expect(comparison, comparison_memory, True, "controlled comparison artifact with dedicated host driver metadata")
        (root / "benchmark-comparison-driver-environment.json").unlink()
        expect(comparison, comparison_memory, False, "controlled comparison artifact missing dedicated host driver metadata")

    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        bench, memory = write_artifact(root, "constrained")
        expect(bench, memory, True, "constrained artifact")
        rows = list(csv.DictReader(memory.open()))
        rows[0]["environment"] = "standard"
        rewrite_memory(memory, rows)
        expect(bench, memory, False, "constrained artifact substitution as standard")

    print("downloaded-artifact environment and integrity negative controls passed")


if __name__ == "__main__":
    main()
