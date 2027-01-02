"""Rebuild selected artifacts and fail on bit-for-bit differences.

This is evidence infrastructure, not a claim that every platform artifact is already reproducible.
The default scope covers artifacts expected to be deterministic in 4.2A. Platform-specific scopes
can be added only after their inputs are pinned and measured.
"""
from pathlib import Path
import argparse
import hashlib
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


def run(command: list[str], cwd: Path) -> None:
    subprocess.run(command, cwd=cwd, check=True)


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def tree_hashes(path: Path) -> dict[str, str]:
    return {
        item.relative_to(path).as_posix(): sha256(item)
        for item in sorted(path.rglob("*"))
        if item.is_file()
    }


def compare(label: str, first, second) -> bool:
    if first == second:
        print(f"reproducible: {label}")
        return True
    print(f"NOT reproducible: {label}", file=sys.stderr)
    if isinstance(first, dict):
        keys = sorted(set(first) | set(second))
        for key in keys[:20]:
            if first.get(key) != second.get(key):
                print(f"  differs: {key}", file=sys.stderr)
    return False


def rust_core() -> bool:
    crate = ROOT / "core/pocketforge_core"
    artifact = crate / "target/release/libpocketforge_core.rlib"
    hashes = []
    for _ in range(2):
        shutil.rmtree(crate / "target", ignore_errors=True)
        run(["cargo", "build", "--release", "--locked"], crate)
        hashes.append(sha256(artifact))
    return compare("Rust core release library", hashes[0], hashes[1])


def typescript_devtools() -> bool:
    package = ROOT / "tools/devtools"
    hashes = []
    for _ in range(2):
        shutil.rmtree(package / "dist", ignore_errors=True)
        run(["npm", "ci", "--ignore-scripts"], package)
        run(["npm", "run", "build"], package)
        hashes.append(tree_hashes(package / "dist"))
    return compare("TypeScript devtools dist", hashes[0], hashes[1])


def flutter_web() -> bool:
    app = ROOT / "apps/studio_flutter"
    hashes = []
    for _ in range(2):
        shutil.rmtree(app / "build/web", ignore_errors=True)
        run(["flutter", "build", "web", "--release", "--no-web-resources-cdn"], app)
        hashes.append(tree_hashes(app / "build/web"))
    return compare("Flutter web release bundle", hashes[0], hashes[1])


def android_debug_apk() -> bool:
    apk = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
    hashes = []
    env_command = ["./gradlew", ":app:clean", ":app:assembleDebug", "--no-daemon"]
    for _ in range(2):
        run(env_command, ROOT)
        hashes.append(sha256(apk))
    return compare("Android debug APK", hashes[0], hashes[1])


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--include-flutter-web", action="store_true")
    parser.add_argument("--include-android-debug", action="store_true")
    args = parser.parse_args()
    checks = [rust_core(), typescript_devtools()]
    if args.include_flutter_web:
        checks.append(flutter_web())
    if args.include_android_debug:
        checks.append(android_debug_apk())
    return 0 if all(checks) else 1


if __name__ == "__main__":
    raise SystemExit(main())
