#!/usr/bin/env python3
"""Regression checks for the reviewed production dependency provenance record."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
lock = (ROOT / "app/gradle.lockfile").read_text()
doc = (ROOT / "docs/phase42/DEPENDENCY_PROVENANCE.md").read_text()

required_lock = ["org.bouncycastle:bcprov-jdk18on:1.81"]
required_doc = [
    "org.bouncycastle:bcprov-jdk18on:1.81",
    "Bouncy Castle Licence",
    "249f396412b0c0ce67f25c8197da757b241b8be3ec4199386c00704a2457459b",
    "zero vulnerabilities returned",
    "not globally registered",
    "Gradle artifact hashes",
    "Flutter engine provenance",
    "Mutable toolchain sources",
]
missing = [x for x in required_lock if x not in lock] + [x for x in required_doc if x not in doc]
if missing:
    raise SystemExit("dependency provenance regression: missing " + ", ".join(missing))

cargo_lock = (ROOT / "apps/studio_flutter/rust/Cargo.lock").read_text()
cargo_required = [
    'name = "anyhow"\nversion = "1.0.106"',
    'name = "tokio"\nversion = "1.55.1"',
    'name = "adler2"\nversion = "2.0.1"',
    'name = "backtrace"\nversion = "0.3.77"',
]
cargo_missing = [x for x in cargo_required if x not in cargo_lock]
if cargo_missing or 'name = "adler"\nversion = "1.0.2"' in cargo_lock:
    raise SystemExit("Rust dependency-security regression: required remediated dependency graph is absent")
print("dependency provenance regression checks passed")
