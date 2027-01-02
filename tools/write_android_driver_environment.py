#!/usr/bin/env python3
"""Record host-side Android driver metadata independently of in-process measurements."""
import datetime as dt
import json
import re
import subprocess
import sys
from pathlib import Path


def adb(*args: str) -> str:
    return subprocess.check_output(["adb", *args], text=True, stderr=subprocess.DEVNULL).strip()


def main() -> int:
    if len(sys.argv) != 4:
        print("usage: write_android_driver_environment.py <output.json> <exact-revision> <standard|constrained>", file=sys.stderr)
        return 2
    output = Path(sys.argv[1])
    revision = sys.argv[2]
    environment = sys.argv[3]
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        print("driver environment revision must be an exact lowercase 40-character commit SHA", file=sys.stderr)
        return 2
    if environment not in {"standard", "constrained"}:
        print("driver environment must be standard or constrained", file=sys.stderr)
        return 2

    heap_text = adb("shell", "getprop", "dalvik.vm.heapgrowthlimit")
    heap_match = re.search(r"(\d+)", heap_text)
    meminfo = adb("shell", "cat", "/proc/meminfo")
    ram_match = re.search(r"MemTotal:\s*(\d+)\s*kB", meminfo)
    if not heap_match or not ram_match:
        print("unable to independently record Android heap/RAM driver metadata", file=sys.stderr)
        return 1
    payload = {
        "schemaVersion": 1,
        "driverMetadataSchema": "pocketforge.android-driver-environment/v1",
        "revision": revision,
        "environment": environment,
        "capturedAtUtc": dt.datetime.now(dt.UTC).isoformat().replace("+00:00", "Z"),
        "device": adb("shell", "getprop", "ro.product.model"),
        "api": adb("shell", "getprop", "ro.build.version.sdk"),
        "abi": adb("shell", "getprop", "ro.product.cpu.abi"),
        "heapLimitMb": int(heap_match.group(1)),
        "ramTotalMb": int(int(ram_match.group(1)) / 1024),
        "captureChannel": "host-adb",
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(payload, indent=2, sort_keys=True) + "\n")
    print(f"host Android driver environment recorded independently: {output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
