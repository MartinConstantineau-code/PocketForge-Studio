#!/usr/bin/env python3
"""Negative controls for documentation consistency checks."""
import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "tools/check_documentation_consistency.py"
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
            raise AssertionError(f"documentation negative control accepted: {name}\n{result.stdout}")
        print(f"documentation negative control rejected as required: {name}")


def main() -> None:
    positive = run(ROOT)
    if positive.returncode != 0:
        raise AssertionError(f"positive documentation control failed:\n{positive.stdout}\n{positive.stderr}")
    print("positive documentation control passed")

    def remove_final_section(repo: Path):
        target = repo / "docs/phase42/revision-3/PHASE_4_2_ARCHITECTURE_PLAN.md"
        target.write_text(target.read_text().replace("### 12.4 Minimum offline capabilities per Studio host", "### removed"))

    def remove_adr_status(repo: Path):
        target = repo / "docs/phase42/ADR_4_2A_IMPLEMENTATION.md"
        target.write_text(target.read_text().replace("ADR-042-020", "ADR-042-999"))

    def stale_acceptance_state(repo: Path):
        target = repo / "docs/phase42/PHASE_4_2A_ACCEPTANCE_REPORT.md"
        target.write_text(target.read_text() + "\nPhase 4.1 is not accepted\n")

    def broken_index_link(repo: Path):
        target = repo / "docs/phase42/revision-3/DOCUMENTATION_INDEX.md"
        target.write_text(target.read_text().replace("PHASE_4_2_ARCHITECTURE_PLAN.md)", "MISSING_PLAN.md)", 1))

    def missing_registration_procedure(repo: Path):
        target = repo / "docs/phase42/PERFORMANCE_BASELINE.md"
        target.write_text(target.read_text().replace("## Registration procedure for new capabilities and hosts", "## removed"))

    expect_rejected("missing final host-capability section", remove_final_section)
    expect_rejected("missing ADR implementation row", remove_adr_status)
    expect_rejected("stale Phase 4.1 acceptance state", stale_acceptance_state)
    expect_rejected("broken frozen-baseline link", broken_index_link)
    expect_rejected("missing benchmark registration procedure", missing_registration_procedure)
    print("documentation consistency negative controls passed")


if __name__ == "__main__":
    main()
