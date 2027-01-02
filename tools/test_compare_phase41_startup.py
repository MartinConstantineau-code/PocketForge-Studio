#!/usr/bin/env python3
"""Positive/negative controls for same-job startup comparison evidence."""
import json
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "tools/compare_phase41_startup.py"
BASELINE_REV = "4" * 40
CANDIDATE_REV = "5" * 40


def payload(revision, median=100, api="35"):
    return {
        "measurementSchema": "pocketforge.android.performance/v2",
        "revision": revision,
        "repetitions": 5,
        "device": "Android SDK built for x86_64",
        "deviceClass": "android-emulator-api35-x86_64",
        "api": api,
        "abi": "x86_64",
        "buildConfiguration": "debug",
        "startup": {
            "coldStartTotalMsMedian": median,
            "coldStartTotalMsWorst": median + 10,
            "coldStartTotalMsRuns": [median] * 5,
            "postLaunchTotalPssKib": 1000,
            "debugApkBytes": 2000,
        },
    }


def invoke(directory):
    return subprocess.run(
        ["python3", str(SCRIPT), str(directory / "baseline.json"), str(directory / "candidate.json"), str(directory / "comparison.json")],
        cwd=ROOT, text=True, capture_output=True,
    )


with tempfile.TemporaryDirectory() as td:
    root = Path(td)
    (root / "baseline.json").write_text(json.dumps(payload(BASELINE_REV)))
    (root / "candidate.json").write_text(json.dumps(payload(CANDIDATE_REV, median=90)))
    result = invoke(root)
    if result.returncode != 0 or not (root / "comparison.json").is_file():
        raise SystemExit(f"valid startup comparison rejected: {result.stderr}")
    comparison = json.loads((root / "comparison.json").read_text())
    if comparison["baselineRevision"] != BASELINE_REV or comparison["candidateRevision"] != CANDIDATE_REV:
        raise SystemExit("startup comparison is not revision-bound")
    print("accepted valid: revision-bound startup comparison")

    (root / "candidate.json").write_text(json.dumps(payload(CANDIDATE_REV, median=90, api="34")))
    result = invoke(root)
    if result.returncode == 0 or "api metadata diverges" not in result.stderr:
        raise SystemExit("mixed startup environment metadata accepted")
    print("rejected: mixed startup environment metadata")

    (root / "baseline.json").write_text(json.dumps(payload(BASELINE_REV, median=100)))
    (root / "candidate.json").write_text(json.dumps(payload(CANDIDATE_REV, median=111)))
    result = invoke(root)
    if result.returncode == 0 or "coldStartTotalMsMedian same-job ratio" not in result.stderr:
        raise SystemExit(f"same-job median startup regression accepted: {result.stderr}")
    print("rejected: same-job median startup regression")

    baseline = payload(BASELINE_REV, median=100)
    baseline["startup"]["coldStartTotalMsWorst"] = 110
    candidate = payload(CANDIDATE_REV, median=109)
    candidate["startup"]["coldStartTotalMsWorst"] = 140
    (root / "baseline.json").write_text(json.dumps(baseline))
    (root / "candidate.json").write_text(json.dumps(candidate))
    result = invoke(root)
    if result.returncode == 0 or "coldStartTotalMsWorst same-job ratio" not in result.stderr:
        raise SystemExit(f"same-job worst startup regression accepted: {result.stderr}")
    print("rejected: same-job worst startup regression")

    def invoke_bracketed():
        return subprocess.run(
            [
                "python3", str(SCRIPT),
                str(root / "baseline.json"), str(root / "candidate.json"), str(root / "comparison.json"),
                "--baseline-after", str(root / "baseline-after.json"),
            ],
            cwd=ROOT, text=True, capture_output=True,
        )

    (root / "baseline.json").write_text(json.dumps(payload(BASELINE_REV, median=100)))
    (root / "baseline-after.json").write_text(json.dumps(payload(BASELINE_REV, median=120)))
    (root / "candidate.json").write_text(json.dumps(payload(CANDIDATE_REV, median=112)))
    result = invoke_bracketed()
    if result.returncode != 0:
        raise SystemExit(f"bracketed environmental-control comparison rejected: {result.stderr}")
    comparison = json.loads((root / "comparison.json").read_text())
    if comparison["baselineControlMethod"] != "bracketed-before-after-midpoint":
        raise SystemExit("bracketed startup comparison does not disclose its control method")
    if comparison["startup"]["coldStartTotalMsMedian"]["baseline"] != 110:
        raise SystemExit("bracketed startup control is not the before/after midpoint")
    print("accepted valid: bracketed baseline controls host-speed drift")

    (root / "baseline-after.json").write_text(json.dumps(payload(BASELINE_REV, median=100)))
    (root / "candidate.json").write_text(json.dumps(payload(CANDIDATE_REV, median=111)))
    result = invoke_bracketed()
    if result.returncode == 0 or "coldStartTotalMsMedian same-job ratio" not in result.stderr:
        raise SystemExit("bracketed comparison accepted a genuine same-job startup regression")
    print("rejected: bracketed comparison preserves median regression enforcement")

    (root / "baseline-after.json").write_text(json.dumps(payload("6" * 40, median=100)))
    result = invoke_bracketed()
    if result.returncode == 0 or "not the same exact revision" not in result.stderr:
        raise SystemExit("bracketed comparison accepted mismatched baseline revisions")
    print("rejected: bracketed baseline revision mismatch")
print("startup comparison controls passed")
