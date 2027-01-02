#!/usr/bin/env python3
"""Verify the assembled release APK's exposed WebView JavaScript interface.

This inspects DEX bytecode in the final APK artifact. It proves that the test-only
checkpoint method is absent while required production bridge methods remain present.
"""
from pathlib import Path
import os
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
APK = ROOT / "app/build/outputs/apk/release/app-release-unsigned.apk"
if not APK.exists():
    APK = ROOT / "app/build/outputs/apk/release/app-release.apk"
DEXDUMP_CANDIDATES = []
for sdk in [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"), str(ROOT.parent / "android-sdk"), "/home/ubuntu/android-sdk", "/usr/local/lib/android/sdk"]:
    if sdk:
        build_tools = Path(sdk) / "build-tools"
        if build_tools.exists():
            DEXDUMP_CANDIDATES += sorted(build_tools.glob("*/dexdump"))
DEXDUMP = str(DEXDUMP_CANDIDATES[-1]) if DEXDUMP_CANDIDATES else "dexdump"
BRIDGE = "Lcom/example/ui/components/OfflineAppJsBridge;"
FORBIDDEN = "testCheckpointHit"
REQUIRED = [
    "listRecords",
    "listRecordsV2",
    "addRecord",
    "toggleStatus",
    "deleteRecord",
    "clearCompleted",
    "searchNotes",
    "addRecordV2",
    "toggleStatusV2",
    "deleteRecordV2",
    "clearCompletedV2",
    "addRecordV3",
    "toggleStatusV3",
    "deleteRecordV3",
    "clearCompletedV3",
    "persistPendingOp",
    "listPendingOps",
    "finalizePendingOp",
    "opOutcome",
]


def fail(message: str) -> None:
    print(f"release JavaScript interface verification failed: {message}", file=sys.stderr)
    raise SystemExit(1)


def main() -> int:
    if not APK.exists():
        fail(f"assembled release APK missing: {APK}")
    with tempfile.TemporaryDirectory() as tmp:
        with zipfile.ZipFile(APK) as archive:
            dex_names = [name for name in archive.namelist() if name.startswith("classes") and name.endswith(".dex")]
            if not dex_names:
                fail("release APK contains no DEX bytecode")
            for name in dex_names:
                archive.extract(name, tmp)
        bridge_sections = []
        for dex in sorted(Path(tmp).glob("classes*.dex")):
            result = subprocess.run([DEXDUMP, "-f", str(dex)], text=True, errors="replace", capture_output=True)
            if result.returncode != 0:
                fail(f"dexdump failed for {dex.name}: {result.stderr.strip()}")
            lines = result.stdout.splitlines()
            in_bridge = False
            section = []
            for line in lines:
                if "Class descriptor" in line:
                    if in_bridge:
                        break
                    in_bridge = f"'{BRIDGE}'" in line
                if in_bridge:
                    section.append(line)
            if section:
                bridge_sections.append("\n".join(section))
        text = "\n".join(bridge_sections)
        if BRIDGE not in text and not bridge_sections:
            fail("OfflineAppJsBridge class not found in release DEX")
        if FORBIDDEN in text:
            fail("testCheckpointHit remains present in assembled release bridge bytecode")
        missing = [name for name in REQUIRED if name not in text]
        if missing:
            fail(f"required production bridge methods missing from release DEX: {missing}")
    print("assembled release APK exposes production JavaScript bridge methods without testCheckpointHit")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
