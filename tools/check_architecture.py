"""Architecture ownership and boundary checks for the Phase 4.2A monorepo.

These checks intentionally enforce boundaries, not implementation completeness. They fail fast
when new code is added outside the approved owner or when production test hooks regain behavior.
"""
from pathlib import Path
import hashlib
import re
import sys

ROOT = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else Path(__file__).resolve().parents[1]
FAILURES: list[str] = []


def fail(message: str) -> None:
    FAILURES.append(message)


def require(path: str) -> Path:
    result = ROOT / path
    if not result.exists():
        fail(f"required path missing: {path}")
    return result


# Required monorepo ownership roots. `app/` is the legacy production Android application kept
# at its compatibility location during 4.2A; new cross-platform code uses explicit roots.
for path in [
    "app",
    "apps/studio_flutter",
    "core/pocketforge_core",
    "tools/devtools",
    "docs/phase42",
    "research/s0",
]:
    require(path)

# Rust domain core remains platform-independent and deliberately dependency-minimal.
core_toml = require("core/pocketforge_core/Cargo.toml")
if core_toml.exists():
    text = core_toml.read_text()
    deps = text.split("[dependencies]", 1)[1] if "[dependencies]" in text else ""
    dep_lines = [line.strip() for line in deps.splitlines() if line.strip() and not line.strip().startswith("#")]
    if dep_lines:
        fail(f"core/pocketforge_core must remain std-only in 4.2A; dependencies found: {dep_lines}")

for rs in (ROOT / "core/pocketforge_core/src").rglob("*.rs") if (ROOT / "core/pocketforge_core/src").exists() else []:
    text = rs.read_text()
    forbidden = ["std::net", "webview", "tokio::", "unsafe "]
    for token in forbidden:
        if token in text.lower():
            fail(f"Rust core platform/persistence/unsafe boundary violation in {rs}: {token}")

# Flutter owns UI/presentation only in this phase. Generated bridge bindings are exempt.
flutter_lib = ROOT / "apps/studio_flutter/lib"
for dart in flutter_lib.rglob("*.dart") if flutter_lib.exists() else []:
    rel = dart.relative_to(ROOT).as_posix()
    if "/src/rust/" in rel or ".g.dart" in dart.name:
        continue
    text = dart.read_text()
    for forbidden in [
        "sqflite",
        "path_provider",
        "shared_preferences",
        "permission_handler",
        "CREATE TABLE",
        "DROP TABLE",
        "sqlcipher",
    ]:
        if forbidden.lower() in text.lower():
            fail(f"Flutter persistence/privileged ownership violation in {rel}: {forbidden}")
    for forbidden in ["MethodChannel(", "EventChannel("]:
        if forbidden in text:
            fail(f"Flutter direct platform-channel violation in {rel}: use generated Pigeon/FRB contracts instead of {forbidden}")
    # Domain validation must remain single-owner Rust logic rather than a second
    # hand-written implementation hidden in the presentation layer. Generated
    # bindings are exempt above; constructor fields alone are not a violation.
    semantic_duplication = [
        "normalizedProjectId =",
        "normalizedProjectId=",
        "schemaVersion >",
        "schemaVersion !=",
        "schemaVersion <",
    ]
    for forbidden in semantic_duplication:
        if forbidden in text:
            fail(f"Flutter semantic domain-duplication violation in {rel}: {forbidden}")

# Kotlin production and bridge code must not implement Rust bridge or cross-platform domain logic.
for kt in list((ROOT / "app/src/main").rglob("*.kt")) + list((ROOT / "apps/studio_flutter/android/app/src/main").rglob("*.kt")):
    text = kt.read_text()
    for forbidden in ["flutter_rust_bridge", "pocketforge_core", "CREATE TABLE IF NOT EXISTS projects"]:
        if forbidden in text:
            fail(f"Kotlin boundary violation in {kt.relative_to(ROOT)}: {forbidden}")

shell_kotlin_root = ROOT / "apps/studio_flutter/android/app/src/main"
if shell_kotlin_root.exists():
    for kt in shell_kotlin_root.rglob("*.kt"):
        if kt.name.endswith(".g.kt"):
            continue
        text = kt.read_text()
        for forbidden in [
            "normalizedProjectId =",
            "normalizedProjectId=",
            "schemaVersion >",
            "schemaVersion !=",
            "schemaVersion <",
        ]:
            if forbidden in text:
                fail(f"Kotlin semantic domain-duplication violation in {kt.relative_to(ROOT)}: {forbidden}")

# TypeScript development tooling must compile to a checked-in-source-compatible dist artifact in CI,
# but generated dist output is not committed.
require("tools/devtools/package.json")
require("tools/devtools/package-lock.json")
require("tools/devtools/tsconfig.json")
require("tools/devtools/src/validate-evidence.ts")

# Go is optional and requires an explicit written justification before introduction.
go_files = [p for p in ROOT.rglob("*.go") if ".git" not in p.parts and "build" not in p.parts]
if go_files and not (ROOT / "docs/phase42/GO_JUSTIFICATION.md").exists():
    fail(f"Go files introduced without docs/phase42/GO_JUSTIFICATION.md: {go_files[:5]}")

# Production WebView mutation/test hooks: active implementation only in debug, inert shim in release.
debug_hook = require("app/src/debug/java/com/example/data/local/MutationTestCheckpoints.kt")
release_hook = require("app/src/release/java/com/example/data/local/MutationTestCheckpoints.kt")
main_hook = ROOT / "app/src/main/java/com/example/data/local/MutationTestCheckpoints.kt"
if main_hook.exists():
    fail("MutationTestCheckpoints must not live in app/src/main")
if release_hook.exists():
    release_text = release_hook.read_text()
    for forbidden in ["Thread.sleep", "writeText", "pauseRelease?.await", "while (true)"]:
        if forbidden in release_text:
            fail(f"release mutation hook is not inert: contains {forbidden}")
    if "fun hit(checkpoint: String) = Unit" not in release_text:
        fail("release mutation hook hit() must be an explicit no-op")
if debug_hook.exists():
    debug_text = debug_hook.read_text()
    if "while (true)" not in debug_text or "writeText" not in debug_text:
        fail("debug mutation hook no longer preserves the Phase 4.1 process-death harness")

# Security and lifecycle foundation artifacts introduced in 4.2A must remain present.
for required_foundation in [
    "tools/s0_containment.py",
    "tools/offline_network_policy.json",
    "docs/phase42/MONOREPO_LAYOUT.md",
    "platform/README.md",
    "generated/README.md",
    "toolchain/README.md",
    "apps/studio_flutter/android/app/src/main/kotlin/com/pocketforge/studio_flutter/AndroidOperationRegistry.kt",
]:
    require(required_foundation)

main_bridge = require("app/src/main/java/com/example/ui/components/OfflineAppRuntimeWebView.kt")
if main_bridge.exists() and "testCheckpointHit" in main_bridge.read_text():
    fail("production WebView bridge must not expose testCheckpointHit")

pigeon_generated = ROOT / "apps/studio_flutter/android/app/src/main/kotlin/com/pocketforge/studio_flutter/AndroidCapabilityApi.g.kt"
if pigeon_generated.exists():
    generated_text = pigeon_generated.read_text()
    for required_method in ["completeOperation", "cleanupFinishedOperations", "expireStaleOperations"]:
        if required_method not in generated_text:
            fail(f"generated Pigeon bindings missing lifecycle method {required_method}")

frb_api = ROOT / "apps/studio_flutter/lib/src/rust/api/core.dart"
if frb_api.exists():
    frb_text = frb_api.read_text()
    for required_method in ["beginOperation", "operationLifecycleStatus", "cleanupFinishedOperations"]:
        if required_method not in frb_text:
            fail(f"generated FRB bindings missing lifecycle method {required_method}")

# Lockfiles are mandatory for every introduced dependency ecosystem.
for lockfile in [
    "core/pocketforge_core/Cargo.lock",
    "apps/studio_flutter/rust/Cargo.lock",
    "apps/studio_flutter/pubspec.lock",
    "tools/devtools/package-lock.json",
    "app/gradle.lockfile",
    "settings-gradle.lockfile",
    "apps/studio_flutter/android/app/gradle.lockfile",
]:
    require(lockfile)


# Wrapper launcher binaries are pinned by hash as provenance evidence.
for wrapper, expected in {
    "gradle/wrapper/gradle-wrapper.jar": "b3a875ddc1f044746e1b1a55f645584505f4a10438c1afea9f15e92a7c42ec13",
    "apps/studio_flutter/android/gradle/wrapper/gradle-wrapper.jar": "16caeaf66d57a0d1d2087fef6a97efa62de8da69afa5b908f40db35afc4342da",
}.items():
    path = require(wrapper)
    if path.exists():
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        if digest != expected:
            fail(f"wrapper hash changed for {wrapper}: {digest}; update requires explicit provenance review")

# Reject dynamic dependency versions in owned manifests.
manifest_files = [
    ROOT / "app/build.gradle.kts",
    ROOT / "gradle/libs.versions.toml",
    ROOT / "apps/studio_flutter/pubspec.yaml",
    ROOT / "apps/studio_flutter/rust/Cargo.toml",
    ROOT / "core/pocketforge_core/Cargo.toml",
    ROOT / "tools/devtools/package.json",
]
for manifest in manifest_files:
    if manifest.exists() and re.search(r"[:=]\s*[\"']?(?:latest|[0-9]+\+|\+)\b", manifest.read_text()):
        fail(f"dynamic dependency version found in {manifest.relative_to(ROOT)}")

# Generated integration evidence must exist and stay revisioned with source.
for generated in [
    "apps/studio_flutter/lib/src/rust/frb_generated.dart",
    "apps/studio_flutter/rust/src/frb_generated.rs",
    "apps/studio_flutter/lib/src/platform/android_capability_api.g.dart",
    "apps/studio_flutter/android/app/src/main/kotlin/com/pocketforge/studio_flutter/AndroidCapabilityApi.g.kt",
]:
    require(generated)

frb_dart = ROOT / "apps/studio_flutter/lib/src/rust/frb_generated.dart"
frb_rust = ROOT / "apps/studio_flutter/rust/src/frb_generated.rs"
if frb_dart.exists() and 'flutter_rust_bridge`@ 2.13.0' not in frb_dart.read_text():
    fail("Dart FRB bindings were not generated by pinned flutter_rust_bridge 2.13.0")
if frb_rust.exists() and 'FLUTTER_RUST_BRIDGE_CODEGEN_VERSION: &str = "2.13.0"' not in frb_rust.read_text():
    fail("Rust FRB bindings were not generated by pinned flutter_rust_bridge 2.13.0")

if FAILURES:
    print("architecture boundary checks failed:")
    for item in FAILURES:
        print(f"- {item}")
    sys.exit(1)
print("architecture ownership, dependency lockfile, generated-binding and release-test-hook boundary checks passed")
