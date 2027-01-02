#!/usr/bin/env python3
"""Negative control proving the CI fail-closed gate checker rejects skip-as-success reinjection."""
import shutil
import subprocess
import tempfile
from pathlib import Path

repo = Path.cwd()
with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    shutil.copytree(repo / ".github", work / ".github")
    shutil.copy(repo / "tools/check_fail_closed_ci_gates.py", work / "check_fail_closed_ci_gates.py")
    workflow = work / ".github/workflows/android-ci.yml"
    text = workflow.read_text()
    text = text.replace('          test "${PIPESTATUS[0]}" -eq 0\n', '          code=${PIPESTATUS[0]}; if [ "$code" -eq 77 ]; then exit 0; fi\n')
    workflow.write_text(text)
    result = subprocess.run(["python3", "check_fail_closed_ci_gates.py"], cwd=work, capture_output=True, text=True)
    if result.returncode == 0:
        raise SystemExit("negative control failed: skip-to-success pattern was accepted")
    if "skip-to-success" not in result.stderr and "skip-to-success" not in result.stdout:
        raise SystemExit("negative control rejected for the wrong reason")
print("fail-closed CI gate negative control passed")
