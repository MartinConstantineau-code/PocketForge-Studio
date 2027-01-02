#!/usr/bin/env python3
"""Negative controls proving architecture-boundary checks reject prohibited dependencies."""
import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "tools/check_architecture.py"
IGNORE = shutil.ignore_patterns(".git", "build", "target", "node_modules", ".dart_tool", ".gradle")


def copy_repo(destination: Path) -> Path:
    repo = destination / "repo"
    shutil.copytree(ROOT, repo, ignore=IGNORE)
    return repo


def run(repo: Path) -> subprocess.CompletedProcess:
    return subprocess.run(["python3", str(SCRIPT), str(repo)], text=True, capture_output=True)


def expect_rejected(name: str, mutate) -> None:
    with tempfile.TemporaryDirectory() as tmp:
        repo = copy_repo(Path(tmp))
        mutate(repo)
        result = run(repo)
        if result.returncode == 0:
            raise AssertionError(f"architecture negative control accepted: {name}\n{result.stdout}")
        print(f"architecture negative control rejected as required: {name}")


def main() -> None:
    positive = run(ROOT)
    if positive.returncode != 0:
        raise AssertionError(f"positive architecture control failed:\n{positive.stdout}\n{positive.stderr}")
    print("positive architecture control passed")

    def flutter_persistence(repo: Path):
        target = repo / "apps/studio_flutter/lib/main.dart"
        target.write_text("import 'package:sqflite/sqflite.dart';\n" + target.read_text())

    def core_dependency(repo: Path):
        target = repo / "core/pocketforge_core/Cargo.toml"
        target.write_text(target.read_text().replace("[dependencies]", "[dependencies]\nanyhow = \"1\""))

    def release_hook_active(repo: Path):
        target = repo / "app/src/release/java/com/example/data/local/MutationTestCheckpoints.kt"
        target.write_text(target.read_text() + "\n// Thread.sleep\n")

    def missing_lockfile(repo: Path):
        (repo / "apps/studio_flutter/pubspec.lock").unlink()

    def production_hook_exposure(repo: Path):
        target = repo / "app/src/main/java/com/example/ui/components/OfflineAppRuntimeWebView.kt"
        target.write_text(target.read_text() + "\n// testCheckpointHit\n")

    def missing_containment(repo: Path):
        (repo / "tools/s0_containment.py").unlink()

    def missing_android_registry(repo: Path):
        (repo / "apps/studio_flutter/android/app/src/main/kotlin/com/pocketforge/studio_flutter/AndroidOperationRegistry.kt").unlink()

    def missing_generated_lifecycle(repo: Path):
        target = repo / "apps/studio_flutter/android/app/src/main/kotlin/com/pocketforge/studio_flutter/AndroidCapabilityApi.g.kt"
        target.write_text(target.read_text().replace("completeOperation", "removedCompleteOperation"))

    def semantic_domain_duplication(repo: Path):
        target = repo / "apps/studio_flutter/lib/main.dart"
        target.write_text(target.read_text() + "\n// if (schemaVersion > 1) normalizedProjectId = id;\n")

    def direct_platform_channel(repo: Path):
        target = repo / "apps/studio_flutter/lib/main.dart"
        target.write_text(target.read_text() + "\n// MethodChannel('direct-privileged')\n")

    def kotlin_semantic_domain_duplication(repo: Path):
        target = repo / "apps/studio_flutter/android/app/src/main/kotlin/com/pocketforge/studio_flutter/MainActivity.kt"
        target.write_text(target.read_text() + "\n// if (schemaVersion > 1) normalizedProjectId = id\n")

    def missing_offline_policy(repo: Path):
        (repo / "tools/offline_network_policy.json").unlink()

    expect_rejected("Flutter persistence ownership violation", flutter_persistence)
    expect_rejected("Rust core external dependency violation", core_dependency)
    expect_rejected("active release test hook", release_hook_active)
    expect_rejected("missing Flutter lockfile", missing_lockfile)
    expect_rejected("production WebView checkpoint exposure", production_hook_exposure)
    expect_rejected("missing S0 containment harness", missing_containment)
    expect_rejected("missing Android operation registry", missing_android_registry)
    expect_rejected("missing generated lifecycle binding", missing_generated_lifecycle)
    expect_rejected("semantic domain duplication in Flutter", semantic_domain_duplication)
    expect_rejected("direct Flutter platform channel", direct_platform_channel)
    expect_rejected("semantic domain duplication in Kotlin", kotlin_semantic_domain_duplication)
    expect_rejected("missing offline network policy", missing_offline_policy)
    print("architecture boundary negative controls passed")


if __name__ == "__main__":
    main()
