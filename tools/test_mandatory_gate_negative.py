#!/usr/bin/env python3
"""Negative controls proving mandatory containment/offline evidence gates fail closed."""
import json
import subprocess
import tempfile
from pathlib import Path


def expect_fail(command, marker):
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode == 0:
        raise SystemExit(f"negative control accepted invalid evidence: {command}")
    if marker not in result.stderr + result.stdout:
        raise SystemExit(f"negative control rejected for wrong reason: {command}: {result.stderr}{result.stdout}")

with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp)
    skipped = root / "skipped.json"
    skipped.write_text(json.dumps({"overall": "skipped", "capabilities": [{"name": "workspace-write", "status": "skipped"}]}))
    expect_fail(["python3", "tools/check_mandatory_containment_gate.py", str(skipped)], "mandatory S0 gate failed")

    offline = root / "offline.log"
    offline.write_text("SKIP: Linux network namespaces are not permitted in this environment; no offline result is claimed\n")
    expect_fail(["python3", "tools/check_mandatory_offline_gate.py", str(offline)], "mandatory offline gate failed")

    missing = root / "missing.log"
    expect_fail(["python3", "tools/check_mandatory_offline_gate.py", str(missing)], "mandatory offline gate failed")
print("mandatory containment/offline gate negative controls passed")
