#!/usr/bin/env python3
"""Regression controls for the TypeScript exact-revision evidence validator."""
import csv
import json
import subprocess
import tempfile
from pathlib import Path

CANDIDATE = "2" * 40
BASELINE = "4" * 40
ROOT = Path(__file__).resolve().parents[1]
VALIDATOR = ROOT / "tools/devtools/dist/validate-evidence.js"


def write_fixture(root: Path, candidate_revision: str = CANDIDATE) -> None:
    with (root / "benchmark-results.csv").open("w", newline="") as handle:
        writer = csv.writer(handle)
        writer.writerow(["scenario", "revision"])
        writer.writerow(["1k-records", candidate_revision])
    (root / "benchmark-results.json").write_text(json.dumps({"measurements": [{"revision": candidate_revision}]}) + "\n")
    with (root / "phase41-baseline-standard-benchmark-results.csv").open("w", newline="") as handle:
        writer = csv.writer(handle)
        writer.writerow(["scenario", "revision"])
        writer.writerow(["1k-records", BASELINE])
    (root / "phase41-baseline-standard-benchmark-results.json").write_text(
        json.dumps({"measurements": [{"revision": BASELINE}]}) + "\n"
    )


def run_validator(directory: Path, expected: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["node", str(VALIDATOR), str(directory), expected],
        text=True,
        capture_output=True,
        check=False,
    )


def main() -> int:
    if not VALIDATOR.is_file():
        raise SystemExit("compiled TypeScript evidence validator missing; run npm build first")
    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        write_fixture(root)
        valid = run_validator(root, CANDIDATE)
        if valid.returncode != 0:
            raise SystemExit(f"validator rejected candidate plus pinned baseline fixture: {valid.stderr}")
        if "validated 2 evidence files" not in valid.stdout:
            raise SystemExit(f"validator did not explicitly count only candidate evidence files: {valid.stdout}")
        print("accepted: candidate evidence validated while separately pinned baseline artifacts are excluded")

        write_fixture(root, candidate_revision="3" * 40)
        mismatched = run_validator(root, CANDIDATE)
        if mismatched.returncode == 0 or "do not equal" not in mismatched.stderr:
            raise SystemExit("validator failed to reject candidate revision mismatch")
        print("rejected: candidate revision mismatch")

    print("typescript evidence validator controls passed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
