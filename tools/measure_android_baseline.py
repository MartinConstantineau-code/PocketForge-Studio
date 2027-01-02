"""Measure reproducible Android startup, memory and package-size evidence on a connected device."""
from pathlib import Path
import argparse
import datetime as dt
import hashlib
import json
import re
import statistics
import subprocess
import time

PACKAGE = "com.aistudio.forgelocal.vqxkzn"
ACTIVITY = "com.example.MainActivity"
MEASUREMENT_SCHEMA = "pocketforge.android.performance/v2"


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
    parser.add_argument("--build-configuration", default="debug", choices=["debug", "release"])
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    if not re.fullmatch(r"[0-9a-f]{40}", args.revision):
        raise SystemExit("measurement revision must be an exact lowercase 40-character commit SHA")
    if args.runs <= 0:
        raise SystemExit("measurement repetitions must be positive")
    if not args.apk.is_file():
        raise SystemExit(f"APK missing: {args.apk}")

    subprocess.run(["adb", "install", "-r", str(args.apk)], check=True, stdout=subprocess.DEVNULL)
    # The very first launch after package installation can report LaunchState UNKNOWN
    # rather than a cold-start TotalTime on API 35 emulators. Prime then force-stop the
    # process so every recorded repetition is a genuine process-cold start under the
    # same protocol for baseline and candidate.
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/{ACTIVITY}")
    time.sleep(2)
    adb("shell", "am", "force-stop", PACKAGE)
    time.sleep(1)
    times = []
    attempts = 0
    while len(times) < args.runs:
        adb("shell", "am", "force-stop", PACKAGE)
        time.sleep(1)
        output = adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/{ACTIVITY}")
        match = re.search(r"TotalTime:\s*(\d+)", output)
        if match:
            times.append(int(match.group(1)))
            attempts = 0
            continue
        attempts += 1
        # API 35 occasionally reports UNKNOWN immediately after a reinstall or an
        # interrupted prime. Do not substitute WaitTime and do not record a partial
        # repetition: force-stop and retry the same cold-start measurement.
        if "LaunchState: UNKNOWN" not in output or attempts > 2:
            raise RuntimeError(f"TotalTime missing from am start output: {output}")
    time.sleep(2)
    meminfo = adb("shell", "dumpsys", "meminfo", PACKAGE)
    pss = re.search(r"TOTAL PSS:\s*(\d+)", meminfo)
    if not pss:
        raise RuntimeError("TOTAL PSS missing from dumpsys meminfo")
    model = adb("shell", "getprop", "ro.product.model").strip()
    hardware = adb("shell", "getprop", "ro.product.hardware").strip() or adb("shell", "getprop", "ro.hardware").strip() or "unknown"
    api = adb("shell", "getprop", "ro.build.version.sdk").strip()
    abi = adb("shell", "getprop", "ro.product.cpu.abi").strip()
    emulator_hint = any(token in model.lower() for token in ("sdk", "emulator", "gphone")) or any(
        token in hardware.lower() for token in ("goldfish", "ranchu")
    )
    device_kind = "android-emulator" if emulator_hint else "android-physical"
    result = {
        "schemaVersion": 2,
        "measurementSchema": MEASUREMENT_SCHEMA,
        "revision": args.revision,
        "measuredAtUtc": dt.datetime.now(dt.UTC).isoformat().replace("+00:00", "Z"),
        "device": model,
        "deviceClass": f"{device_kind}-api{api}-{abi}",
        "hardware": hardware,
        "api": api,
        "abi": abi,
        "buildConfiguration": args.build_configuration,
        "repetitions": args.runs,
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
    print(f"wrote Android startup measurement to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
