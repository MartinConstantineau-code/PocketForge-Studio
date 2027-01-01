"""Verify compiled release MutationTestCheckpoints methods are behaviorally inert."""
from pathlib import Path
import subprocess
import sys

CLASSES = Path("app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes")
CLASS = "com.example.data.local.MutationTestCheckpoints"
FORBIDDEN = [
    "CountDownLatch.await",
    "CountDownLatch.countDown",
    "java/io/FileOutputStream",
    "writeText",
    "checkpoint_ready",
    "Thread.sleep",
]


def main() -> int:
    if not (CLASSES / "com/example/data/local/MutationTestCheckpoints.class").exists():
        print("release hook class not found; run :app:compileReleaseKotlin first", file=sys.stderr)
        return 1
    output = subprocess.check_output(
        ["javap", "-classpath", str(CLASSES), "-c", CLASS], text=True
    )
    violations = [item for item in FORBIDDEN if item in output]
    if violations:
        print(f"release hook is not inert; forbidden bytecode references: {violations}", file=sys.stderr)
        return 1
    for method in ["armPause", "disarmPause", "hit"]:
        if method not in output:
            print(f"release hook compatibility method missing: {method}", file=sys.stderr)
            return 1
    print("compiled release MutationTestCheckpoints is behaviorally inert")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
