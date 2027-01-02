#!/usr/bin/env python3
"""Regression checks for the reviewed production dependency provenance record."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
lock = (ROOT / "app/gradle.lockfile").read_text()
doc = (ROOT / "docs/phase42/DEPENDENCY_PROVENANCE.md").read_text()

required_doc = [
    "Production backup encryption does **not** use Bouncy Castle",
    "narrowly over the Android platform HMAC-SHA256 primitive",
    "not production runtime dependencies",
    "must not reappear in production compile or runtime classpaths",
    "Gradle artifact hashes",
    "Flutter engine provenance",
    "Mutable toolchain sources",
]
missing = [x for x in required_doc if x not in doc]
if missing:
    raise SystemExit("dependency provenance regression: missing " + ", ".join(missing))
for line in lock.splitlines():
    if line.startswith("org.bouncycastle:bcprov-jdk18on:1.81="):
        configurations = line.split("=", 1)[1].split(",")
        production_names = {
            "debugCompileClasspath", "debugRuntimeClasspath",
            "releaseCompileClasspath", "releaseRuntimeClasspath",
            "debugAndroidTestCompileClasspath", "debugAndroidTestRuntimeClasspath",
        }
        production = [x for x in configurations if x in production_names]
        if production:
            raise SystemExit("Bouncy Castle reintroduced in production classpath(s): " + ", ".join(production))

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
