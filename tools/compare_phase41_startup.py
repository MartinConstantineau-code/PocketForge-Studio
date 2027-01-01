#!/usr/bin/env python3
"""Emit a machine-readable same-job comparison of accepted-baseline and candidate startup evidence."""
import json
import math
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASELINE_CONFIG = ROOT / "docs/phase42/performance/baseline-android.json"
HEX40 = re.compile(r"^[0-9a-f]{40}$")
METRICS = (
    "coldStartTotalMsMedian",
    "coldStartTotalMsWorst",
    "postLaunchTotalPssKib",
    "debugApkBytes",
)


def load(path: Path, label: str) -> dict:
    try:
        payload = json.loads(path.read_text())
    except Exception as exc:
        raise SystemExit(f"{label} startup evidence unreadable: {exc}")
    if payload.get("measurementSchema") != "pocketforge.android.performance/v2":
        raise SystemExit(f"{label} startup evidence uses unsupported measurement schema")
    if not HEX40.fullmatch(str(payload.get("revision", ""))):
        raise SystemExit(f"{label} startup evidence lacks an exact revision")
    if payload.get("repetitions") != 5:
        raise SystemExit(f"{label} startup evidence does not contain exactly five repetitions")
    if not isinstance(payload.get("startup"), dict):
        raise SystemExit(f"{label} startup evidence lacks startup measurements")
    return payload


def main() -> int:
    if len(sys.argv) != 4:
        print("usage: compare_phase41_startup.py baseline.json candidate.json output.json", file=sys.stderr)
        return 2
    baseline = load(Path(sys.argv[1]), "baseline")
    candidate = load(Path(sys.argv[2]), "candidate")
    for key in ("device", "deviceClass", "api", "abi", "buildConfiguration"):
        if baseline.get(key) != candidate.get(key):
            raise SystemExit(f"startup baseline/candidate {key} metadata diverges")
    comparisons = {}
    for metric in METRICS:
        b = baseline["startup"].get(metric)
        c = candidate["startup"].get(metric)
        if not isinstance(b, (int, float)) or not isinstance(c, (int, float)):
            raise SystemExit(f"startup metric {metric} missing or nonnumeric")
        comparisons[metric] = {
            "baseline": b,
            "candidate": c,
            "delta": c - b,
            "ratio": None if b == 0 else c / b,
        }
    output = {
        "schemaVersion": 1,
        "baselineRevision": baseline["revision"],
        "candidateRevision": candidate["revision"],
        "environment": {
            key: baseline[key] for key in ("device", "deviceClass", "api", "abi", "buildConfiguration")
        },
        "startup": comparisons,
        "baselineRuns": baseline["startup"].get("coldStartTotalMsRuns"),
        "candidateRuns": candidate["startup"].get("coldStartTotalMsRuns"),
    }
    out = Path(sys.argv[3])
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(output, indent=2, sort_keys=True) + "\n")
    print(f"wrote startup baseline/candidate comparison to {out}")

    try:
        config = json.loads(BASELINE_CONFIG.read_text())
        guardrails = config["startup"]["regressionGuardrails"]
    except Exception as exc:
        print(f"startup regression guardrails missing or unreadable: {exc}", file=sys.stderr)
        return 1
    failures = []
    for metric, limit in guardrails.items():
        if not isinstance(limit, (int, float)) or not math.isfinite(limit) or limit <= 0:
            failures.append(f"startup guardrail {metric} is malformed")
            continue
        base_metric = metric.removesuffix("MaxRatioToSameJobBaseline")
        if base_metric not in comparisons:
            failures.append(f"startup guardrail {metric} does not name a measured metric")
            continue
        baseline_value = comparisons[base_metric]["baseline"]
        ratio = comparisons[base_metric]["ratio"]
        if baseline_value == 0 or ratio is None or not math.isfinite(ratio):
            failures.append(f"startup metric {base_metric} lacks a finite same-job comparison ratio")
        elif ratio > float(limit):
            failures.append(
                f"startup {base_metric} same-job ratio {ratio:.4f} exceeds pre-registered limit {limit}"
            )
    if failures:
        for failure in failures:
            print(f"- {failure}", file=sys.stderr)
        return 1
    print("startup candidate satisfies pre-registered same-job regression guardrails")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
