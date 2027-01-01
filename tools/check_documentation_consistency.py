#!/usr/bin/env python3
"""Documentation consistency controls for the frozen Revision 3 baseline and 4.2A evidence.

These checks do not prove prose quality. They prevent the specific contradictions this repository
already experienced: stale acceptance states, missing final baseline sections, broken baseline
links, incomplete ADR status coverage and missing registration/gate documentation.
"""
from pathlib import Path
import re
import sys

ROOT = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else Path(__file__).resolve().parents[1]
FAILURES: list[str] = []


def fail(message: str) -> None:
    FAILURES.append(message)


def read(relative: str) -> str:
    path = ROOT / relative
    if not path.exists():
        fail(f"required documentation missing: {relative}")
        return ""
    return path.read_text()


def require_marker(relative: str, text: str, marker: str) -> None:
    if marker not in text:
        fail(f"{relative} missing required marker: {marker}")


plan = read("docs/phase42/revision-3/PHASE_4_2_ARCHITECTURE_PLAN.md")
adrs = read("docs/phase42/adr/ADR-042-001-020.md")
index = read("docs/phase42/revision-3/DOCUMENTATION_INDEX.md")
acceptance_record = read("docs/phase42/PHASE_4_1_ACCEPTANCE_RECORD.md")
acceptance_report = read("docs/phase42/PHASE_4_2A_ACCEPTANCE_REPORT.md")
corrective = read("docs/phase42/PHASE_4_2A_CORRECTIVE_REVIEW.md")
capability = read("docs/phase42/PLATFORM_CAPABILITY_MATRIX.md")
performance = read("docs/phase42/PERFORMANCE_BASELINE.md")
layout = read("docs/phase42/MONOREPO_LAYOUT.md")
adr_status = read("docs/phase42/ADR_4_2A_IMPLEMENTATION.md")

for marker in [
    "### 12.4 Minimum offline capabilities per Studio host",
    "### 14.1 Scope and execution ownership",
    "## 20. Implementation review protocol",
    "mandatory-versus-optional gate matrix",
]:
    require_marker("revision-3 architecture plan", plan, marker)

for marker in [
    "ADR-042-001",
    "ADR-042-020",
    "security-before-capability",
]:
    require_marker("ADR baseline", adrs, marker)

for marker in [
    "[PHASE_4_2_ARCHITECTURE_PLAN.md](PHASE_4_2_ARCHITECTURE_PLAN.md)",
    "[ADR-042-001-020.md](../adr/ADR-042-001-020.md)",
    "final planning review",
]:
    require_marker("documentation index", index, marker)

for marker in [
    "bf8aa6d1cd6ddc17466de78648e2178bdca62813",
    "4b2c1125e3acce79b852e1a332aebf6195fe8dd4",
    "53070922167",
]:
    require_marker("Phase 4.1 acceptance record", acceptance_record, marker)

for marker in [
    "## Registration procedure for new capabilities and hosts",
    "## Mandatory-versus-optional performance gate matrix",
    "## Versioned evidence schema",
]:
    require_marker("performance baseline", performance, marker)

for marker in ["platform adapters", "generated runtimes", "toolchain plugins", "research containment"]:
    require_marker("monorepo layout", layout, marker)

for number in range(1, 21):
    require_marker("ADR implementation status", adr_status, f"ADR-042-{number:03d}")

for marker in ["Verified", "Partially verified", "Unsupported", "Preserved"]:
    require_marker("platform capability matrix", capability, marker)

# Frozen Revision 3 documents intentionally contain a historical pre-acceptance snapshot.
# Current implementation evidence outside that frozen directory must not repeat the stale gate.
current_docs = {
    "docs/phase42/PHASE_4_2A_ACCEPTANCE_REPORT.md": acceptance_report,
    "docs/phase42/PHASE_4_2A_CORRECTIVE_REVIEW.md": corrective,
    "docs/phase42/PLATFORM_CAPABILITY_MATRIX.md": capability,
    "docs/phase42/ADR_4_2A_IMPLEMENTATION.md": adr_status,
}
for relative, text in current_docs.items():
    for stale in [
        "Phase 4.1 is not accepted",
        "CI pending",
        "implementation authorized and in progress",
    ]:
        if stale in text:
            fail(f"stale current-state phrase in {relative}: {stale}")

# Resolve simple relative Markdown links in the Revision 3 index.
for target in re.findall(r"\[[^\]]+\]\(([^)]+)\)", index):
    if "://" in target or target.startswith("#"):
        continue
    resolved = (ROOT / "docs/phase42/revision-3" / target).resolve()
    if not resolved.exists():
        fail(f"broken documentation-index link: {target}")

if FAILURES:
    print("documentation consistency checks failed:")
    for item in FAILURES:
        print(f"- {item}")
    sys.exit(1)
print("documentation consistency checks passed")
