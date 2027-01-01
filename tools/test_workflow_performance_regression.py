#!/usr/bin/env python3
"""Negative controls for workflow performance regression comparison."""
import csv
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "tools/check_workflow_performance_regression.py"
REV = "c" * 40


def write_csv(path, fieldnames, rows):
    with open(path, "w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(rows)


def fixture():
    common = {"revision": REV, "device": "Android SDK built for x86_64", "api": "35", "abi": "x86_64", "heap_limit_mb": "192", "environment": "standard"}
    metrics = (
        "duration_ms",
        "peak_managed_heap_increase_bytes",
        "peak_managed_live_heap_increase_bytes",
        "peak_native_heap_increase_bytes",
        "peak_rss_increase_bytes",
        "managed_heap_retained_bytes",
        "native_heap_retained_bytes",
        "rss_retained_bytes",
    )
    repetition_fields = [
        f"{metric}_run_{repetition}"
        for metric in metrics
        for repetition in range(1, 6)
    ]
    memory_fields = ["scenario","row_count","backup_bytes"] + list(metrics) + ["revision","device","api","abi","heap_limit_mb","environment","repetitions"] + repetition_fields
    memory = []
    for count in ("1001", "10000", "100001"):
        row = {"scenario":"streaming-export","row_count":count,"backup_bytes":"1","repetitions":"5",**common}
        row.update({metric: "1" for metric in metrics})
        row.update({field: "1" for field in repetition_fields})
        memory.append(row)
    bench_fields = ["scenario","export_ms","export_ms_run_1","export_ms_run_2","export_ms_run_3","restore_ms","restore_ms_run_1","restore_ms_run_2","restore_ms_run_3","backup_bytes","revision","device","api","abi","heap_limit_mb","environment"]
    bench = []
    for scenario in ("1k-records", "10k-records", "100k-records", "100mb-workspace", "many-small-files", "ten-project-recovery", "binary-workspace-content", "legacy-import", "interrupted-restoration-retry", "insufficient-storage-pressure"):
        bench.append({"scenario":scenario,"export_ms":"1","export_ms_run_1":"1","export_ms_run_2":"1","export_ms_run_3":"1","restore_ms":"1","restore_ms_run_1":"1","restore_ms_run_2":"1","restore_ms_run_3":"1","backup_bytes":"1",**common})
    return memory_fields, memory, bench_fields, bench


def run(memory_rows, bench_rows, expect_ok):
    mf, _, bf, _ = fixture()
    with tempfile.TemporaryDirectory() as tmp:
        mem = Path(tmp)/"memory.csv"; bench = Path(tmp)/"bench.csv"
        write_csv(mem, mf, memory_rows); write_csv(bench, bf, bench_rows)
        result = subprocess.run(["python3", str(SCRIPT), str(bench), str(mem), "--expected-revision", REV], capture_output=True, text=True)
    if expect_ok and result.returncode != 0:
        raise AssertionError(f"valid control rejected: {result.stderr}")
    if not expect_ok and result.returncode == 0:
        raise AssertionError("invalid workflow evidence accepted")


def main():
    _, memory, _, bench = fixture()
    run(memory, bench, True)

    stale = [dict(row) for row in memory]; stale[0]["revision"] = "d"*40
    run(stale, bench, False); print("negative control rejected: stale revision")
    missing = memory[1:]
    run(missing, bench, False); print("negative control rejected: missing required row")
    regressed = [dict(row) for row in memory]; regressed[0]["duration_ms"] = "999999"
    run(regressed, bench, False); print("negative control rejected: threshold regression")
    malformed = [dict(row) for row in memory]; malformed[0]["duration_ms"] = "NaN"
    run(malformed, bench, False); print("negative control rejected: nonfinite metric")
    wrong_env = [dict(row) for row in memory]; wrong_env[0]["environment"] = "constrained"
    run(wrong_env, bench, False); print("negative control rejected: mismatched environment")
    missing_repetitions = [dict(row) for row in memory]; missing_repetitions[0]["repetitions"] = "1"
    run(missing_repetitions, bench, False); print("negative control rejected: missing repetitions")
    mismatched_median = [dict(row) for row in memory]; mismatched_median[0]["duration_ms"] = "2"
    run(mismatched_median, bench, False); print("negative control rejected: aggregate median mismatch")
    worst_regression = [dict(row) for row in memory]; worst_regression[0]["duration_ms_run_3"] = "999999"
    run(worst_regression, bench, False); print("negative control rejected: worst repetition regression")
    excessive_variance = [dict(row) for row in memory]
    excessive_variance[0]["duration_ms_run_1"] = "1"
    excessive_variance[0]["duration_ms_run_2"] = "1"
    excessive_variance[0]["duration_ms_run_3"] = "200"
    excessive_variance[0]["duration_ms"] = "1"
    run(excessive_variance, bench, False); print("negative control rejected: excessive worst-to-median variance")
    print("workflow performance regression negative controls passed")


if __name__ == "__main__":
    main()
