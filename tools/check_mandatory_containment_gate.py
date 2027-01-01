#!/usr/bin/env python3
"""Fail closed when mandatory S0 containment evidence is missing, skipped or incomplete."""
import json
import sys
from pathlib import Path

REQUIRED = {
    "environment-isolation-negative",
    "output-capture-limit-negative",
    "workspace-write",
    "filesystem-isolation-negative",
    "network-isolation-negative",
    "memory-limit-negative",
    "file-size-limit-negative",
    "cpu-limit-negative",
    "workload-termination",
    "workspace-usage-bounded",
    "workspace-cleanup",
}

if len(sys.argv) != 2:
    print("usage: check_mandatory_containment_gate.py <s0-json>", file=sys.stderr)
    raise SystemExit(2)
path = Path(sys.argv[1])
try:
    payload = json.loads(path.read_text())
except Exception as exc:
    print(f"mandatory S0 gate failed: unreadable evidence {exc}", file=sys.stderr)
    raise SystemExit(1)
capabilities = {item.get("name"): item.get("status") for item in payload.get("capabilities", [])}
missing = sorted(REQUIRED - capabilities.keys())
not_verified = sorted(name for name in REQUIRED if capabilities.get(name) != "verified")
if payload.get("overall") != "verified" or missing or not_verified:
    print(
        f"mandatory S0 gate failed: overall={payload.get('overall')!r} missing={missing} notVerified={not_verified}",
        file=sys.stderr,
    )
    raise SystemExit(1)
print("mandatory S0 containment gate verified")
