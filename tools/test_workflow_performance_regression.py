#!/usr/bin/env python3
"""Positive and negative controls for workflow performance regression comparison."""
import csv
import json
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "tools/check_workflow_performance_regression.py"
BASELINE = json.loads((ROOT / "docs/phase42/performance/baseline-android.json").read_text())
REV = "c" * 40
BASE_REV = "b" * 40
METRICS = (
    "duration_ms",
    "peak_managed_heap_increase_bytes",
    "peak_managed_live_heap_increase_bytes",
    "peak_native_heap_increase_bytes",
    "peak_rss_increase_bytes",
    "managed_heap_retained_bytes",
    "native_heap_retained_bytes",
    "rss_retained_bytes",
)
SCENARIOS = ("1k-records", "10k-records", "100k-records", "100mb-workspace", "many-small-files", "ten-project-recovery", "binary-workspace-content", "legacy-import", "interrupted-restoration-retry", "insufficient-storage-pressure")


def write_csv(path, fieldnames, rows):
    with open(path, "w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(rows)


def fmt(value):
    return str(int(value)) if float(value).is_integer() else str(value)


def fixture(time_scale=1.0, candidate_time_ratio=1.0):
    def common(revision):
        return {"revision": revision, "device": "Android SDK built for x86_64", "api": "35", "abi": "x86_64", "heap_limit_mb": "192", "environment": "standard"}

    repetition_fields = [f"{metric}_run_{repetition}" for metric in METRICS for repetition in range(1, 6)]
    memory_fields = ["scenario","row_count","backup_bytes"] + list(METRICS) + ["revision","device","api","abi","heap_limit_mb","environment","repetitions"] + repetition_fields
    bench_fields = ["scenario","export_ms","export_ms_run_1","export_ms_run_2","export_ms_run_3","restore_ms","restore_ms_run_1","restore_ms_run_2","restore_ms_run_3","backup_bytes","revision","device","api","abi","heap_limit_mb","environment"]

    memory_base, memory_candidate, bench_base, bench_candidate = [], [], [], []
    for expected in BASELINE["workflows"]:
        scenario = expected["scenario"]
        if scenario.startswith("streaming-export-"):
            count = scenario.removeprefix("streaming-export-")
            duration = expected["baseline"]["durationMs"] * time_scale
            for target, revision, ratio in ((memory_base, BASE_REV, 1.0), (memory_candidate, REV, candidate_time_ratio)):
                row = {"scenario":"streaming-export","row_count":count,"backup_bytes":"1","repetitions":"5",**common(revision)}
                for metric in METRICS:
                    value = duration * ratio if metric == "duration_ms" else 1.0
                    row[metric] = fmt(value)
                    for repetition in range(1, 6):
                        row[f"{metric}_run_{repetition}"] = fmt(value)
                target.append(row)
        else:
            short = scenario.removeprefix("backup-restore-")
            export = expected["baseline"]["exportMs"] * time_scale
            restore = expected["baseline"]["restoreMs"] * time_scale
            for target, revision, ratio in ((bench_base, BASE_REV, 1.0), (bench_candidate, REV, candidate_time_ratio)):
                row = {"scenario": short, "backup_bytes":"1",**common(revision)}
                for prefix, value in (("export_ms", export * ratio), ("restore_ms", restore * ratio)):
                    row[prefix] = fmt(value)
                    for repetition in range(1, 4):
                        row[f"{prefix}_run_{repetition}"] = fmt(value)
                target.append(row)
    return memory_fields, memory_base, memory_candidate, bench_fields, bench_base, bench_candidate


def run(memory_rows, bench_rows, expect_ok, baseline_memory_rows=None, baseline_bench_rows=None):
    mf, base_memory, _, bf, base_bench, _ = fixture()
    baseline_memory_rows = baseline_memory_rows if baseline_memory_rows is not None else base_memory
    baseline_bench_rows = baseline_bench_rows if baseline_bench_rows is not None else base_bench
    with tempfile.TemporaryDirectory() as tmp:
        mem = Path(tmp)/"memory.csv"; bench = Path(tmp)/"bench.csv"
        base_mem = Path(tmp)/"base-memory.csv"; base_bench = Path(tmp)/"base-bench.csv"
        write_csv(mem, mf, memory_rows); write_csv(bench, bf, bench_rows)
        write_csv(base_mem, mf, baseline_memory_rows); write_csv(base_bench, bf, baseline_bench_rows)
        result = subprocess.run([
            "python3", str(SCRIPT), str(bench), str(mem),
            "--expected-revision", REV,
            "--baseline-benchmark-csv", str(base_bench),
            "--baseline-memory-csv", str(base_mem),
            "--baseline-revision", BASE_REV,
        ], capture_output=True, text=True)
    if expect_ok and result.returncode != 0:
        raise AssertionError(f"valid control rejected: {result.stderr}")
    if not expect_ok and result.returncode == 0:
        raise AssertionError("invalid workflow evidence accepted")
    return result


def main():
    _, _, memory, _, _, bench = fixture()
    run(memory, bench, True)

    _, scaled_memory_base, scaled_memory_candidate, _, scaled_bench_base, scaled_bench_candidate = fixture(time_scale=2.0)
    run(scaled_memory_candidate, scaled_bench_candidate, True, scaled_memory_base, scaled_bench_base)
    print("positive control accepted: same-job host slowdown normalized")

    _, regressed_memory_base, regressed_memory_candidate, _, regressed_bench_base, regressed_bench_candidate = fixture(time_scale=2.0, candidate_time_ratio=1.15)
    run(regressed_memory_candidate, regressed_bench_candidate, False, regressed_memory_base, regressed_bench_base)
    print("negative control rejected: normalized candidate timing regression")

    _, fast_memory_base, fast_memory_candidate, _, fast_bench_base, fast_bench_candidate = fixture(time_scale=0.5, candidate_time_ratio=1.15)
    run(fast_memory_candidate, fast_bench_candidate, True, fast_memory_base, fast_bench_base)
    print("positive control accepted: fast host does not inflate candidate timing")

    cold_first = [dict(row) for row in bench]
    many_small = next(row for row in cold_first if row["scenario"] == "many-small-files")
    many_small["export_ms_run_1"] = "1450"
    run(memory, cold_first, True)
    print("positive control accepted: bounded first-use cold outlier excluded from warm dispersion")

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
    mismatched_median = [dict(row) for row in memory]; mismatched_median[0]["duration_ms"] = str(float(mismatched_median[0]["duration_ms"]) + 1)
    run(mismatched_median, bench, False); print("negative control rejected: aggregate median mismatch")
    worst_regression = [dict(row) for row in memory]; worst_regression[0]["duration_ms_run_3"] = "999999"
    run(worst_regression, bench, False); print("negative control rejected: worst repetition regression")
    excessive_variance = [dict(row) for row in memory]
    excessive_variance[0]["duration_ms_run_1"] = "1"
    excessive_variance[0]["duration_ms_run_2"] = "1"
    excessive_variance[0]["duration_ms_run_3"] = "100000"
    excessive_variance[0]["duration_ms"] = "1"
    run(excessive_variance, bench, False); print("negative control rejected: excessive worst-to-median variance")
    print("workflow performance regression positive and negative controls passed")


if __name__ == "__main__":
    main()
