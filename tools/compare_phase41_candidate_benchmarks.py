#!/usr/bin/env python3
"""Produce a machine-readable comparison of revalidated Phase 4.1 baseline and candidate artifacts."""
import csv
import json
import sys
from pathlib import Path

MEMORY_METRICS = (
    "duration_ms",
    "peak_managed_heap_increase_bytes",
    "peak_managed_live_heap_increase_bytes",
    "peak_native_heap_increase_bytes",
    "peak_rss_increase_bytes",
    "managed_heap_retained_bytes",
    "native_heap_retained_bytes",
    "rss_retained_bytes",
)
WORKFLOW_METRICS = ("export_ms", "restore_ms", "backup_bytes")


def rows(path):
    with open(path, newline="") as handle:
        return list(csv.DictReader(handle))


def keyed_memory(items):
    out = {}
    for row in items:
        key = (row["scenario"], row["row_count"])
        if key in out:
            raise ValueError(f"duplicate memory measurement {key}")
        out[key] = row
    return out


def keyed_workflows(items):
    out = {}
    for row in items:
        key = row["scenario"]
        if key in out:
            raise ValueError(f"duplicate workflow measurement {key}")
        out[key] = row
    return out


def number(value):
    return float(value)


def metric_comparison(baseline, candidate, metrics):
    out = {}
    for metric in metrics:
        b = number(baseline[metric])
        c = number(candidate[metric])
        out[metric] = {
            "baseline": b,
            "candidate": c,
            "delta": c - b,
            "ratio": None if b == 0 else c / b,
        }
    return out


def environment_tuple(row):
    return tuple(row.get(key, "") for key in ("device", "api", "abi", "heap_limit_mb", "environment"))


def main() -> int:
    if len(sys.argv) != 6:
        print("usage: compare_phase41_candidate_benchmarks.py baseline.csv baseline-memory.csv candidate.csv candidate-memory.csv output.json", file=sys.stderr)
        return 2
    baseline_csv, baseline_memory_csv, candidate_csv, candidate_memory_csv, output = map(Path, sys.argv[1:])
    try:
        baseline_workflows = keyed_workflows(rows(baseline_csv))
        candidate_workflows = keyed_workflows(rows(candidate_csv))
        baseline_memory = keyed_memory(rows(baseline_memory_csv))
        candidate_memory = keyed_memory(rows(candidate_memory_csv))
    except (KeyError, ValueError) as exc:
        print(f"baseline/candidate artifact structure invalid: {exc}", file=sys.stderr)
        return 1
    errors = []
    for label, base, cand in (
        ("workflow", baseline_workflows, candidate_workflows),
        ("memory", baseline_memory, candidate_memory),
    ):
        missing = sorted(set(base) - set(cand))
        extra = sorted(set(cand) - set(base)) if label == "memory" else []
        if missing:
            errors.append(f"candidate missing {label} keys {missing}")
        if extra:
            errors.append(f"candidate has unexpected {label} keys {extra}")
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    base_env = {environment_tuple(row) for row in baseline_workflows.values()} | {environment_tuple(row) for row in baseline_memory.values()}
    cand_env = {environment_tuple(row) for row in candidate_workflows.values()} | {environment_tuple(row) for row in candidate_memory.values()}
    if len(base_env) != 1 or len(cand_env) != 1 or base_env != cand_env:
        print("baseline/candidate controlled environment metadata diverges", file=sys.stderr)
        return 1
    environment = next(iter(base_env))[4]
    baseline_memory_rams = {row.get("ram_total_mb", "") for row in baseline_memory.values()}
    candidate_memory_rams = {row.get("ram_total_mb", "") for row in candidate_memory.values()}
    if len(baseline_memory_rams) != 1 or len(candidate_memory_rams) != 1 or baseline_memory_rams != candidate_memory_rams:
        print("baseline/candidate controlled memory RAM metadata diverges", file=sys.stderr)
        return 1
    baseline_revisions = {row.get("revision", "") for row in baseline_workflows.values()} | {row.get("revision", "") for row in baseline_memory.values()}
    candidate_revisions = {row.get("revision", "") for row in candidate_workflows.values()} | {row.get("revision", "") for row in candidate_memory.values()}
    if len(baseline_revisions) != 1 or len(candidate_revisions) != 1:
        print("baseline or candidate artifacts contain mixed revisions", file=sys.stderr)
        return 1
    comparisons = {
        "schemaVersion": 1,
        "environment": environment,
        "baselineRevision": next(iter(baseline_revisions)),
        "candidateRevision": next(iter(candidate_revisions)),
        "memory": {},
        "workflows": {},
    }
    for key in sorted(baseline_memory):
        if key[0] != "streaming-export":
            continue
        comparisons["memory"][f"streaming-export-{key[1]}"] = metric_comparison(baseline_memory[key], candidate_memory[key], MEMORY_METRICS)
    for key in sorted(baseline_workflows):
        comparisons["workflows"][key] = metric_comparison(baseline_workflows[key], candidate_workflows[key], WORKFLOW_METRICS)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(comparisons, indent=2, sort_keys=True) + "\n")
    print(f"wrote baseline/candidate comparison for {environment} to {output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
