"""Measure reproducible Android startup, memory and package-size evidence on a connected device."""
from pathlib import Path
import argparse
import hashlib
import json
import re
import statistics
import subprocess
import time

PACKAGE = "com.aistudio.forgelocal.vqxkzn"
ACTIVITY = "com.example.MainActivity"


def adb(*args: str) -> str:
    return subprocess.check_output(["adb", *args], text=True, stderr=subprocess.DEVNULL)


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--revision", required=True)
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    subprocess.run(["adb", "install", "-r", str(args.apk)], check=True, stdout=subprocess.DEVNULL)
    times = []
    for _ in range(args.runs):
        adb("shell", "am", "force-stop", PACKAGE)
        time.sleep(1)
        output = adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/{ACTIVITY}")
        match = re.search(r"TotalTime:\s*(\d+)", output)
        if not match:
            raise RuntimeError(f"TotalTime missing from am start output: {output}")
        times.append(int(match.group(1)))
    time.sleep(2)
    meminfo = adb("shell", "dumpsys", "meminfo", PACKAGE)
    pss = re.search(r"TOTAL PSS:\s*(\d+)", meminfo)
    if not pss:
        raise RuntimeError("TOTAL PSS missing from dumpsys meminfo")
    result = {
        "schemaVersion": 1,
        "revision": args.revision,
        "device": adb("shell", "getprop", "ro.product.model").strip(),
        "api": adb("shell", "getprop", "ro.build.version.sdk").strip(),
        "abi": adb("shell", "getprop", "ro.product.cpu.abi").strip(),
        "startup": {
            "coldStartTotalMsMedian": int(statistics.median(times)),
            "coldStartTotalMsWorst": max(times),
            "coldStartTotalMsRuns": times,
            "postLaunchTotalPssKib": int(pss.group(1)),
            "debugApkBytes": args.apk.stat().st_size,
            "debugApkSha256": sha256(args.apk),
        },
        "workflows": [],
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")
    print(f"wrote Android startup baseline measurement to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
