#!/usr/bin/env python3
"""Regression controls for S0 environment stripping and bounded capture."""
import importlib.util
import io
import os
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("s0_containment.py")
spec = importlib.util.spec_from_file_location("s0_containment", MODULE_PATH)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


def fail(message):
    raise AssertionError(message)


def test_environment_allowlist():
    sentinel = "PFO_TEST_AMBIENT_SECRET"
    os.environ[sentinel] = "host-secret"
    os.environ["GITHUB_TOKEN"] = "host-token"
    try:
        env = module.sandbox_environment()
    finally:
        os.environ.pop(sentinel, None)
        os.environ.pop("GITHUB_TOKEN", None)
    if sentinel in env or "GITHUB_TOKEN" in env:
        fail("ambient credentials leaked into sandbox environment")
    if env.get("HOME") != "/workspace" or env.get("PATH") != "/usr/bin":
        fail("sandbox environment allowlist is incorrect")


def test_output_capture_bounded():
    state = {
        "stdout": "",
        "stdoutTotalBytes": 0,
        "stdoutOverflow": False,
    }
    overflow_calls = []
    module.read_bounded(
        io.BytesIO(b"x" * (256 * 1024)),
        state,
        "stdout",
        module.OUTPUT_LIMIT_BYTES,
        on_overflow=lambda: overflow_calls.append(True),
    )
    if not state["stdoutOverflow"] or state["stdoutTotalBytes"] != 256 * 1024:
        fail("overflow was not detected while counting total output")
    if len(overflow_calls) != 1:
        fail("output overflow termination callback was not invoked exactly once")
    if len(state["stdout"].encode()) > module.OUTPUT_LIMIT_BYTES:
        fail("captured stdout exceeded configured memory bound")


def test_static_containment_contract():
    text = MODULE_PATH.read_text()
    for required in ["--clearenv", "env=sandbox_environment()", "fixed reviewed synthetic workloads only", "terminate_output_overrun"]:
        if required not in text:
            fail(f"missing containment contract marker {required}")


test_environment_allowlist()
test_output_capture_bounded()
test_static_containment_contract()
print("S0 containment regression controls passed")
