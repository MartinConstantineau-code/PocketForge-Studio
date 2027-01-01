#!/usr/bin/env python3
"""Static regression controls for the canonical baseline/candidate performance matrix."""
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
failures = []

def require(condition, message):
    if not condition:
        failures.append(message)

filter_text = subprocess.check_output(["bash", str(ROOT / "tools/performance_matrix_filter.sh")], text=True)
entries = filter_text.split(",")
require(len(entries) == 14, f"canonical performance matrix must contain exactly 14 tests, found {len(entries)}")
require(len(entries) == len(set(entries)), "canonical performance matrix contains duplicate tests")
require(all("#" in entry for entry in entries), "every canonical matrix entry must use class#method syntax")
for required in (
    "com.example.Phase41FinalCorrectiveInstrumentedTest#largeRecordCountRoundTripWithPeakMemoryMeasurement",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#recordCount1kRoundTripBenchmark",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#recordCount10kRoundTripBenchmark",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#largeWorkspace100MbRoundTripWithPeakMemoryMeasurement",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#manySmallFilesRoundTripBenchmark",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#tenProjectRecoveryRoundTripBenchmark",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#binaryWorkspaceContentRoundTripBenchmark",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#genuineLegacyV2BackupImportBenchmark",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#interruptedRestorationRetryBenchmark",
    "com.example.Phase41FinalCorrectiveInstrumentedTest#insufficientStoragePressureBenchmark",
    "com.example.Phase41EndToEndInstrumentedTest#backupMemoryScalingBenchmark",
    "com.example.Phase41EndToEndInstrumentedTest#backupMemoryBenchmarkLargestSize",
    "com.example.Phase41EndToEndInstrumentedTest#backupMemoryNegativeControlDetectsBuffering",
    "com.example.Phase41EndToEndInstrumentedTest#memoryProfilerDetectsShortTransientAllocation",
):
    require(required in entries, f"canonical performance matrix missing {required}")

baseline = (ROOT / "tools/revalidate_phase41_baseline.sh").read_text()
standard = (ROOT / "tools/run_standard_encrypted_storage_ci.sh").read_text()
constrained = (ROOT / "tools/run_constrained_performance_ci.sh").read_text()
workflow = (ROOT / ".github/workflows/android-ci.yml").read_text()

for label, text in (("baseline", baseline), ("standard", standard), ("constrained", constrained)):
    require("performance_matrix_filter.sh" in text, f"{label} runner does not use the canonical matrix helper")
    require("set -euo pipefail" in text, f"{label} runner is not fail-closed shell script")

require('FILTER="$(bash "$ROOT/tools/performance_matrix_filter.sh")"' in baseline,
        "baseline revalidation must execute the canonical matrix verbatim")
require("benchmark-results-comparison.csv" in standard,
        "standard controlled candidate comparison artifact is missing")
require("benchmark-results.csv standard 10" in standard,
        "standard full regression suite invocation is missing")
require(standard.index("benchmark-results-comparison.csv standard 10") < standard.index("benchmark-results.csv standard 10"),
        "controlled comparison matrix must run immediately after baseline and before the full regression suite")
require("bash tools/run_standard_encrypted_storage_ci.sh" in workflow,
        "workflow does not invoke the fail-closed standard runner")
require("bash tools/run_constrained_performance_ci.sh" in workflow,
        "workflow does not invoke the fail-closed constrained runner")
runner = (ROOT / "tools/run_instrumented_with_benchmarks.sh").read_text()
require("benchmark-results.csv" in runner and "backup-memory-benchmark.csv" in runner and "rm -f" in runner,
        "instrumented benchmark runner does not clear both fallback file channels")
require(runner.index("rm -f") < runner.index("connectedDebugAndroidTest"),
        "fallback file channels must be cleared before instrumentation executes")
require("benchmark-results-comparison-memory.csv" in workflow,
        "workflow does not upload controlled comparison memory evidence")
require("compare_phase41_candidate_benchmarks.py" in workflow and "benchmark-results-comparison.csv" in workflow.split("compare_phase41_candidate_benchmarks.py", 1)[1],
        "standard comparator must use controlled comparison evidence, not full-suite evidence")

if failures:
    print("performance matrix consistency controls failed:", file=sys.stderr)
    for failure in failures:
        print(f"  - {failure}", file=sys.stderr)
    sys.exit(1)
print("performance matrix consistency controls passed")
