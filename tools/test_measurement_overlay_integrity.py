#!/usr/bin/env python3
"""Pin the reviewed measurement-only overlay digest across CI and documentation."""
import hashlib
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = ROOT / "tools/benchmarking/phase41-measurement-v2-backport.patch"


def main() -> int:
    digest = hashlib.sha256(PATCH.read_bytes()).hexdigest()
    script = (ROOT / "tools/revalidate_phase41_baseline.sh").read_text()
    match = re.search(r'PATCH_SHA256="([0-9a-f]{64})"', script)
    if not match:
        raise SystemExit("baseline revalidation script does not pin a 64-character overlay digest")
    baseline = json.loads((ROOT / "docs/phase42/performance/baseline-android.json").read_text())
    documented = baseline["source"].get("measurementOverlaySha256")
    if digest != match.group(1) or digest != documented:
        raise SystemExit(
            f"measurement overlay digest mismatch: file={digest} script={match.group(1)} baseline={documented}"
        )
    changed_files = re.findall(r"^diff --git a/(\S+) b/", PATCH.read_text(), flags=re.M)
    expected = [
        "app/src/main/java/com/example/data/local/MemoryProfiler.kt",
        "app/src/androidTest/java/com/example/Phase41RegressionInstrumentedTest.kt",
        "app/src/androidTest/java/com/example/Phase41FinalCorrectiveInstrumentedTest.kt",
    ]
    if sorted(changed_files) != sorted(expected):
        raise SystemExit(f"measurement overlay touches unexpected files: {changed_files}")
    print(f"measurement overlay integrity pinned: {digest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
