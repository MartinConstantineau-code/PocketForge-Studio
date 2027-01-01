#!/usr/bin/env python3
"""Pin the reviewed measurement-only overlay digest across CI and documentation."""
import hashlib
import json
import re
import shutil
import subprocess
import tempfile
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

    # The baseline/candidate comparison is meaningful only if applying the pinned
    # overlay to the accepted baseline reproduces the candidate instrumentation
    # byte-for-byte. Reverse-apply it to the current files and compare the result
    # with the accepted-baseline file digests; this fails if either side drifts.
    accepted_baseline_digests = {
        "app/src/main/java/com/example/data/local/MemoryProfiler.kt": "44f938f0bfa1479ac2c5bae91fe5e2f5f9adb1f4c64d86b0ca22d750a1022dc0",
        "app/src/androidTest/java/com/example/Phase41RegressionInstrumentedTest.kt": "c14974169492dba0e578de350d613ef033f81ddc33ff54b36df1d43109fb99cc",
        "app/src/androidTest/java/com/example/Phase41FinalCorrectiveInstrumentedTest.kt": "b48df4aef3908a9c40f7dcb231f919f458f317ebbb95c65b699882b24925900f",
    }
    with tempfile.TemporaryDirectory() as td:
        work = Path(td)
        subprocess.run(["git", "init", "-q"], cwd=work, check=True)
        for relative in expected:
            target = work / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / relative, target)
        subprocess.run(["git", "apply", "--reverse", str(PATCH)], cwd=work, check=True)
        for relative, expected_digest in accepted_baseline_digests.items():
            actual = hashlib.sha256((work / relative).read_bytes()).hexdigest()
            if actual != expected_digest:
                raise SystemExit(
                    f"measurement overlay no longer exactly reproduces candidate instrumentation for {relative}: "
                    f"reverse digest {actual} != accepted baseline {expected_digest}"
                )
    print(f"measurement overlay integrity pinned and byte-exact: {digest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
