#!/usr/bin/env python3
"""Static control proving mandatory Linux CI gates cannot convert unsupported execution into success."""
from pathlib import Path

text = Path(".github/workflows/android-ci.yml").read_text()
architecture = text.split("architecture-foundations:", 1)[1].split("flutter-linux-web:", 1)[0]
for forbidden in [
    'if [ "$code" -eq 77 ]; then',
    'exit 0\n          fi\n          exit "$code"',
]:
    if forbidden in architecture:
        raise SystemExit(f"fail-closed gate violation: mandatory architecture job contains skip-to-success pattern {forbidden!r}")
for required in [
    "check_mandatory_containment_gate.py build/s0-containment.json",
    "check_mandatory_offline_gate.py offline-network-isolation.log",
    "test_fail_closed_ci_gates_negative.py",
]:
    if required not in architecture:
        raise SystemExit(f"fail-closed gate violation: missing mandatory check {required}")
print("mandatory CI containment/offline gates are fail-closed")
