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
require(standard.count("restart_controlled_emulator.sh 5554 2048") == 2,
        "standard baseline, comparison matrix and full suite must be separated by cold controlled-emulator restarts")
require(constrained.count("restart_controlled_emulator.sh 5556 1536") == 1,
        "constrained baseline and candidate matrix must be separated by a cold controlled-emulator restart")
require("bash tools/run_standard_encrypted_storage_ci.sh" in workflow,
        "workflow does not invoke the fail-closed standard runner")
require("bash tools/run_constrained_performance_ci.sh" in workflow,
        "workflow does not invoke the fail-closed constrained runner")
require("ram-size: 2048\n" in workflow and "-qemu -m 2048" in workflow,
        "standard emulator must request numeric MiB and enforce effective QEMU guest memory")
require("ram-size: 1536\n" in workflow and "-qemu -m 1536" in workflow,
        "constrained emulator must request numeric MiB and enforce effective QEMU guest memory")
require("ram-size: 2560\n" in workflow and "-qemu -m 2560" in workflow,
        "startup emulator must record and enforce the effective API35 memory floor")
require("ram-size: 1536M" not in workflow and "ram-size: 2048M" not in workflow and "ram-size: 512M" not in workflow,
        "emulator RAM inputs must not use suffixes that current emulator config parsing ignores")
runner = (ROOT / "tools/run_instrumented_with_benchmarks.sh").read_text()
require("benchmark-results.csv" in runner and "backup-memory-benchmark.csv" in runner and "rm -f" in runner,
        "instrumented benchmark runner does not clear both fallback file channels")
require(runner.index("rm -f") < runner.index("connectedDebugAndroidTest"),
        "fallback file channels must be cleared before instrumentation executes")
require("benchmark-results-comparison-memory.csv" in workflow,
        "workflow does not upload controlled comparison memory evidence")
require("compare_phase41_candidate_benchmarks.py" in workflow and "benchmark-results-comparison.csv" in workflow.split("compare_phase41_candidate_benchmarks.py", 1)[1],
        "standard comparator must use controlled comparison evidence, not full-suite evidence")
standard_regression = "check_workflow_performance_regression.py downloaded-benchmark-artifact/benchmark-results-comparison.csv downloaded-benchmark-artifact/benchmark-results-comparison-memory.csv"
require(standard_regression in workflow and "--baseline-benchmark-csv downloaded-benchmark-artifact/phase41-baseline-standard-benchmark-results.csv" in workflow,
        "standard regression validator must use controlled comparison evidence plus the same-job baseline timing control")
constrained_regression = "check_workflow_performance_regression.py downloaded-benchmark-artifact-constrained/benchmark-results-constrained.csv downloaded-benchmark-artifact-constrained/benchmark-results-constrained-memory.csv"
require(constrained_regression in workflow and "--baseline-benchmark-csv downloaded-benchmark-artifact-constrained/phase41-baseline-constrained-benchmark-results.csv" in workflow,
        "constrained regression validator must use controlled candidate evidence plus the same-job baseline timing control")

profiler = (ROOT / "app/src/main/java/com/example/data/local/MemoryProfiler.kt").read_text()
require('ProcessBuilder("/system/bin/sync")' in profiler and "quiesceFilesystemWrites()" in profiler,
        "measurement instrumentation must quiesce unrelated filesystem writeback before every measured operation")
require("measurement filesystem quiesce failed" in profiler and "measurement filesystem quiesce timed out" in profiler,
        "filesystem-writeback quiesce failures must fail measurement rather than silently passing")
require("settleNativeHeap()" in profiler and "measurement native heap did not settle" in profiler,
        "measurement instrumentation must wait for prior process-native cleanup before independent repetition baselines")
regression_test = (ROOT / "app/src/androidTest/java/com/example/Phase41RegressionInstrumentedTest.kt").read_text()
final_corrective_test = (ROOT / "app/src/androidTest/java/com/example/Phase41FinalCorrectiveInstrumentedTest.kt").read_text()
require("prepareBeforeMeasuredRestore" in final_corrective_test and "injectStorageFailureBeforeRetry" in final_corrective_test,
        "insufficient-storage benchmark repetitions must be homogeneous post-failure retries")
require("mixing one post-failure retry" in final_corrective_test and "arrangement differences" in final_corrective_test,
        "insufficient-storage benchmark must document why clean restores are not mixed with recovery retries")
require("primeWithCompleteRoundTrip = true" in final_corrective_test and "restored-workload arrangement" in final_corrective_test,
        "insufficient-storage benchmark must normalize first-generation versus restored physical arrangement")
require("val (primerExport, _) = com.example.data.local.MemoryProfiler.measure" in final_corrective_test and "first-use sampler/JIT initialization" in final_corrective_test,
        "insufficient-storage primer must warm the same measurement harness without recording a repetition")
baseline_script = (ROOT / "tools/revalidate_phase41_baseline.sh").read_text()
require('getString("enforceMemoryBudgets") != "false"' in regression_test,
        "candidate memory-budget enforcement must default on with an explicit baseline-control opt-out")
require("enforceMemoryBudgets=false" in baseline_script and "environmental control" in baseline_script,
        "accepted-baseline revalidation must disclose and use collect-only memory measurement mode")
require("phase41-baseline-after-performance.json" in workflow and "--baseline-after" in workflow,
        "startup candidate measurement must be bracketed by before/after same-job baseline measurements")
startup_comparator = (ROOT / "tools/compare_phase41_startup.py").read_text()
require("bracketed-before-after-midpoint" in startup_comparator and "baselineAfterRuns" in startup_comparator,
        "startup comparison must disclose and retain bracketed baseline control evidence")
performance_docs = (ROOT / "docs/phase42/PERFORMANCE_BASELINE.md").read_text()
require("writeback" in performance_docs and "quiesce" in performance_docs,
        "performance methodology must disclose the filesystem-writeback quiesce")
require("native cleanup" in performance_docs and "independent repetitions" in performance_docs,
        "performance methodology must disclose process-native cleanup settling before independent repetitions")

if failures:
    print("performance matrix consistency controls failed:", file=sys.stderr)
    for failure in failures:
        print(f"  - {failure}", file=sys.stderr)
    sys.exit(1)
print("performance matrix consistency controls passed")
