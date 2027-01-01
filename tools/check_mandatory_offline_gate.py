#!/usr/bin/env python3
"""Fail closed when the mandatory offline-network probe is missing, skipped or inconclusive."""
import sys
from pathlib import Path

if len(sys.argv) != 2:
    print("usage: check_mandatory_offline_gate.py <offline-log>", file=sys.stderr)
    raise SystemExit(2)
try:
    text = Path(sys.argv[1]).read_text()
except Exception as exc:
    print(f"mandatory offline gate failed: unreadable evidence {exc}", file=sys.stderr)
    raise SystemExit(1)
required = [
    "baseline probe passed",
    "offline probe passed",
    "no unexpected or predeclared external TCP endpoints are reachable",
]
if any(item not in text for item in required) or "unsupported" in text.lower() or "skipped" in text.lower():
    print("mandatory offline gate failed: missing positive baseline/isolation evidence or explicit skip/unsupported marker", file=sys.stderr)
    raise SystemExit(1)
print("mandatory offline network-isolation gate verified")
