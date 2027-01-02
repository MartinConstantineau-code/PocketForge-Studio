#!/usr/bin/env python3
"""Regression controls for baseline/candidate comparison generation."""
import csv
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import test_downloaded_artifact_negative as full
import test_phase41_baseline_artifact_negative as baseline_fixtures

SCRIPT = ROOT / "tools/compare_phase41_candidate_benchmarks.py"


def invoke(bb, bm, cb, cm, out):
    return subprocess.run(
        ["python3", str(SCRIPT), str(bb), str(bm), str(cb), str(cm), str(out)],
        cwd=ROOT, capture_output=True, text=True,
    )


with tempfile.TemporaryDirectory() as td:
    root = Path(td)
    bb, bm = baseline_fixtures.write_artifact(root)
    cb, cm = full.write_artifact(root)
    out = root / "comparison.json"
    result = invoke(bb, bm, cb, cm, out)
    if result.returncode != 0 or not out.exists():
        raise AssertionError(f"valid comparison rejected: {result.stderr}")
    print("accepted valid: baseline/candidate comparison")
    rows = list(csv.DictReader(cm.open()))
    rows[0]["api"] = "34"
    full.rewrite_memory(cm, rows)
    result = invoke(bb, bm, cb, cm, out)
    if result.returncode == 0:
        raise AssertionError("mixed baseline/candidate environment metadata accepted")
    print("rejected: mixed baseline/candidate environment metadata")

    rows = list(csv.DictReader(cm.open()))
    rows[0]["api"] = "35"
    rows[0]["ram_total_mb"] = "2049"
    full.rewrite_memory(cm, rows)
    result = invoke(bb, bm, cb, cm, out)
    if result.returncode == 0:
        raise AssertionError("divergent candidate memory RAM metadata accepted")
    print("rejected: divergent candidate memory RAM metadata")

    rows = list(csv.DictReader(cm.open()))
    rows[0]["ram_total_mb"] = "2048"
    rows[0]["revision"] = "d" * 40
    full.rewrite_memory(cm, rows)
    result = invoke(bb, bm, cb, cm, out)
    if result.returncode == 0:
        raise AssertionError("mixed candidate revisions accepted")
    print("rejected: mixed candidate revision metadata")

    rows = list(csv.DictReader(cm.open()))
    rows[0]["revision"] = full.REV
    full.rewrite_memory(cm, rows + [dict(rows[0])])
    result = invoke(bb, bm, cb, cm, out)
    if result.returncode == 0:
        raise AssertionError("duplicate candidate memory measurements accepted")
    print("rejected: duplicate candidate memory measurements")
    full.rewrite_memory(cm, rows)

    workflow_rows = list(csv.DictReader(cb.open()))
    full.rewrite_benchmark(cb, workflow_rows + [dict(workflow_rows[0])])
    result = invoke(bb, bm, cb, cm, out)
    if result.returncode == 0:
        raise AssertionError("duplicate candidate workflow measurements accepted")
    print("rejected: duplicate candidate workflow measurements")
print("baseline/candidate comparison controls passed")
