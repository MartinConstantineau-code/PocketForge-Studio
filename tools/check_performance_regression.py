"""Validate Android performance measurements against the pre-registered Phase 4.2A baseline."""
from pathlib import Path
import json
import sys

ROOT = Path(__file__).resolve().parents[1]
BASELINE = ROOT / "docs/phase42/performance/baseline-android.json"


def fail(msg: str) -> None:
    print(f"performance regression check failed: {msg}", file=sys.stderr)
    raise SystemExit(1)


def main() -> int:
    if len(sys.argv) not in {2, 3}:
        print("usage: python3 tools/check_performance_regression.py <measurement.json> [--startup-only]", file=sys.stderr)
        return 2
    baseline = json.loads(BASELINE.read_text())
    measurement = json.loads(Path(sys.argv[1]).read_text())
    if measurement.get("schemaVersion") != 1:
        fail("measurement schemaVersion must be 1")
    revision = measurement.get("revision")
    if not isinstance(revision, str) or len(revision) != 40:
        fail("measurement must carry an exact 40-character source revision")

    failures = []
    startup = measurement.get("startup", {})
    for key, limit in baseline["startup"]["thresholds"].items():
        value = startup.get(key.replace("Max", ""))
        if value is None:
            failures.append(f"missing startup metric {key}")
        elif value > limit:
            failures.append(f"startup {key}: {value} > {limit}")

    measured = {row.get("scenario"): row for row in measurement.get("workflows", [])}
    workflow_rows = [] if "--startup-only" in sys.argv else baseline["workflows"]
    for expected in workflow_rows:
        row = measured.get(expected["scenario"])
        if row is None:
            failures.append(f"missing workflow {expected['scenario']}")
            continue
        for key, limit in expected["thresholds"].items():
            metric = key.removesuffix("Max")
            value = row.get(metric)
            if value is None:
                failures.append(f"{expected['scenario']} missing {metric}")
            elif value > limit:
                failures.append(f"{expected['scenario']} {metric}: {value} > {limit}")
    if failures:
        for item in failures:
            print(f"- {item}", file=sys.stderr)
        return 1
    print(f"performance measurement satisfies pre-registered baseline thresholds at revision {revision}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
