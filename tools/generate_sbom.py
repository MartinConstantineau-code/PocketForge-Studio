"""Generate a deterministic CycloneDX-shaped dependency inventory from checked-in lockfiles.

This is intentionally dependency-free. It is a provenance/SBOM foundation, not a vulnerability
scanner or license-compliance system.
"""
from pathlib import Path
import json
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "build/sbom/pocketforge-sbom.json"


def component(ecosystem: str, name: str, version: str, source: str) -> dict:
    return {
        "type": "library",
        "bom-ref": f"{ecosystem}:{name}@{version}",
        "ecosystem": ecosystem,
        "name": name,
        "version": version,
        "properties": [
            {"name": "pocketforge:provenance-lockfile", "value": source},
        ],
    }


def gradle_components() -> list[dict]:
    result = []
    lockfiles = [
        ROOT / "app/gradle.lockfile",
        ROOT / "apps/studio_flutter/android/app/gradle.lockfile",
    ]
    for lock in lockfiles:
        if not lock.exists():
            continue
        source = lock.relative_to(ROOT).as_posix()
        for line in lock.read_text().splitlines():
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            coordinate = line.split("=", 1)[0]
            parts = coordinate.split(":")
            if len(parts) >= 3:
                group, artifact, version = parts[0], parts[1], parts[2]
                item = component("maven", f"{group}:{artifact}", version, source)
                item["properties"].append({"name": "pocketforge:hash-status", "value": "unavailable-in-gradle-lockfile"})
                result.append(item)
    return result


def cargo_components(lock_path: Path) -> list[dict]:
    if not lock_path.exists():
        return []
    text = lock_path.read_text()
    result = []
    for block in text.split("[[package]]")[1:]:
        name = re.search(r'^name = "([^"]+)"', block, re.M)
        version = re.search(r'^version = "([^"]+)"', block, re.M)
        if name and version:
            item = component("cargo", name.group(1), version.group(1), lock_path.relative_to(ROOT).as_posix())
            checksum = re.search(r'^checksum = "([^"]+)"', block, re.M)
            item["properties"].append({"name": "pocketforge:hash", "value": checksum.group(1) if checksum else "path-or-workspace-dependency"})
            result.append(item)
    return result


def pub_components() -> list[dict]:
    lock = ROOT / "apps/studio_flutter/pubspec.lock"
    if not lock.exists():
        return []
    result = []
    current = None
    block: list[str] = []
    def flush() -> None:
        nonlocal current, block
        if not current:
            return
        text = "\n".join(block)
        version = re.search(r'version: "([^"]+)"', text)
        if version:
            item = component("pub", current, version.group(1), "apps/studio_flutter/pubspec.lock")
            sha = re.search(r'sha256: "([^"]+)"', text)
            if sha:
                item["properties"].append({"name": "pocketforge:hash", "value": sha.group(1)})
            result.append(item)
        current = None
        block = []
    for line in lock.read_text().splitlines():
        if re.match(r"^  [a-zA-Z0-9_]+:$", line):
            flush()
            current = line.strip()[:-1]
        elif current:
            block.append(line)
    flush()
    return result


def npm_components() -> list[dict]:
    lock = ROOT / "tools/devtools/package-lock.json"
    if not lock.exists():
        return []
    data = json.loads(lock.read_text())
    result = []
    for path, entry in data.get("packages", {}).items():
        if not path or "node_modules/" not in path:
            continue
        name = path.split("node_modules/")[-1]
        version = entry.get("version")
        if version:
            item = component("npm", name, version, "tools/devtools/package-lock.json")
            item["properties"].append({"name": "pocketforge:hash", "value": entry.get("integrity", "unavailable")})
            result.append(item)
    return result


def main() -> int:
    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    components = gradle_components()
    components += cargo_components(ROOT / "core/pocketforge_core/Cargo.lock")
    components += cargo_components(ROOT / "apps/studio_flutter/rust/Cargo.lock")
    components += pub_components()
    components += npm_components()
    unique = {}
    for item in components:
        unique[item["bom-ref"]] = item
    ordered = [unique[key] for key in sorted(unique)]
    if not ordered:
        print("no locked dependencies found; SBOM would be empty", file=sys.stderr)
        return 1
    document = {
        "bomFormat": "CycloneDX",
        "specVersion": "1.5",
        "version": 1,
        "metadata": {
            "component": {
                "type": "application",
                "name": "PocketForge Studio",
                "version": "4.2.0-alpha",
                "properties": [{"name": "pocketforge:source-revision", "value": revision}],
            },
            "tools": [{"name": "tools/generate_sbom.py", "version": "1.0.0"}],
        },
        "components": ordered,
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(document, indent=2, sort_keys=True) + "\n")
    print(f"wrote {OUT.relative_to(ROOT)} with {len(ordered)} locked components at revision {revision}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
