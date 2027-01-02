#!/usr/bin/env python3
"""Independent validation of downloaded benchmark artifacts.

Re-validates published artifacts AFTER download — schema, scenario inventory,
revision consistency and exact CSV/JSON equivalence — proving the published
artifact is the same evidence the pipeline validated, never a substituted or
corrupted copy.
Usage: validate_downloaded_artifact.py <csv-path> [expected-revision] [memory-csv-path]
"""
import sys, csv, json, os, math

REQUIRED = ["1k-records", "10k-records", "100k-records", "100mb-workspace", "many-small-files",
            "ten-project-recovery", "binary-workspace-content", "legacy-import",
            "interrupted-restoration-retry", "insufficient-storage-pressure"]
MEMORY_REQUIRED = [("streaming-export", "1001"), ("streaming-export", "10000"),
                   ("streaming-export", "100001"), ("buffering-negative-control", "100001")]


def read_json_rows(json_path):
    with open(json_path) as jf:
        payload = json.load(jf)
    if isinstance(payload, list):
        return payload
    if isinstance(payload, dict):
        if isinstance(payload.get("measurements"), list):
            return payload["measurements"]
        if isinstance(payload.get("rows"), list):
            return payload["rows"]
    return []


def validate_csv_json_equivalence(path, rows, failures, label):
    json_path = path.rsplit(".csv", 1)[0] + ".json"
    if not os.path.isfile(json_path):
        failures.append(f"missing JSON companion in downloaded {label} artifact")
        return
    try:
        jrows = read_json_rows(json_path)
    except Exception as e:
        failures.append(f"unparsable JSON companion in downloaded {label} artifact: {e}")
        return
    key_fields = ("scenario", "row_count") if label == "memory" else ("scenario",)
    def keyed(items):
        out = {}
        duplicate = False
        for r in items:
            key = tuple(r.get(k, "") for k in key_fields)
            if key in out:
                duplicate = True
            out[key] = r
        return out, duplicate
    keyed_json, duplicate_json = keyed(jrows)
    keyed_csv, duplicate_csv = keyed(rows)
    if duplicate_json:
        failures.append(f"duplicate measurement records inside JSON companion of downloaded {label} artifact")
    if duplicate_csv:
        failures.append(f"duplicate measurement records inside CSV of downloaded {label} artifact")
    if keyed_json != keyed_csv:
        failures.append(f"CSV/JSON measurement divergence in downloaded {label} artifact")


MEMORY_REPETITION_COUNT = 5
MEMORY_REPETITION_METRICS = (
    "duration_ms",
    "peak_managed_heap_increase_bytes",
    "peak_managed_live_heap_increase_bytes",
    "peak_native_heap_increase_bytes",
    "peak_rss_increase_bytes",
    "managed_heap_retained_bytes",
    "native_heap_retained_bytes",
    "rss_retained_bytes",
)
EXPECTED_DEVICE = "Android SDK built for x86_64"

STREAMING_BUDGETS = {
    "peak_managed_heap_increase_bytes": 5 * 1024 * 1024,
    "peak_native_heap_increase_bytes": 6 * 1024 * 1024,
    "peak_rss_increase_bytes": 20 * 1024 * 1024,
    "managed_heap_retained_bytes": 2 * 1024 * 1024,
    "native_heap_retained_bytes": 3 * 1024 * 1024,
    "rss_retained_bytes": 10 * 1024 * 1024,
}


def streaming_budget_violations(rows):
    violations = []
    for row in rows:
        if row.get("scenario") != "streaming-export":
            continue
        label = row.get("row_count")
        for field, budget in STREAMING_BUDGETS.items():
            try:
                if float(row[field]) >= budget:
                    violations.append(f"streaming memory row {label} violates {field} budget")
                for repetition in range(1, MEMORY_REPETITION_COUNT + 1):
                    if float(row[f"{field}_run_{repetition}"]) >= budget:
                        violations.append(
                            f"streaming memory row {label} repetition {repetition} violates hard {field} budget"
                        )
            except Exception:
                violations.append(f"streaming memory row {label} has unparsable {field}")
    return violations



def median(values):
    return sorted(values)[len(values) // 2]


def finite_number(value, allow_negative=False):
    try:
        number = float(value)
    except (TypeError, ValueError):
        return False
    return math.isfinite(number) and (allow_negative or number >= 0)


def validate_benchmark_repetition_schema(rows, failures):
    for row in rows:
        if row.get("actual_outcome") != "pass":
            continue
        for metric in ("export_ms", "restore_ms"):
            try:
                runs = [float(row[f"{metric}_run_{index}"]) for index in range(1, 4)]
                if any(not math.isfinite(value) or value < 0 for value in runs):
                    raise ValueError("nonfinite or negative repetition")
                if float(row[metric]) != median(runs):
                    raise ValueError("aggregate is not repetition median")
            except Exception:
                failures.append(
                    f"benchmark row {row.get('scenario')!r} lacks genuine finite three-repetition {metric} evidence"
                )
                break


def validate_environment_metadata(rows, failures, label, expected_environment):
    tuples = set()
    for row in rows:
        name = f"{label} row {row.get('scenario')!r}/{row.get('row_count', '')!r}"
        if row.get("environment") != expected_environment:
            failures.append(f"{name} environment mismatch: {row.get('environment')!r} != {expected_environment!r}")
            continue
        if row.get("device") != EXPECTED_DEVICE:
            failures.append(f"{name} manipulated or unexpected device metadata: {row.get('device')!r}")
            continue
        if row.get("api") != "35":
            failures.append(f"{name} manipulated or unexpected API metadata: {row.get('api')!r}")
            continue
        if "x86_64" not in (row.get("abi") or ""):
            failures.append(f"{name} manipulated or unexpected ABI metadata: {row.get('abi')!r}")
            continue
        if not finite_number(row.get("heap_limit_mb")) or not 128 <= float(row.get("heap_limit_mb", "0")) <= 512:
            failures.append(f"{name} implausible heap limit metadata: {row.get('heap_limit_mb')!r}")
            continue
        if label == "memory":
            if not finite_number(row.get("ram_total_mb")):
                failures.append(f"{name} missing or malformed RAM metadata")
                continue
            ram = float(row.get("ram_total_mb", "0"))
            if expected_environment == "constrained":
                if not 1400 <= ram <= 1700:
                    failures.append(f"{name} RAM metadata outside controlled constrained range: {ram}")
                    continue
            elif not 1800 <= ram <= 4096:
                failures.append(f"{name} RAM metadata outside controlled standard range: {ram}")
                continue
            if row.get("measurement_protocol") != "pocketforge-memory/v2":
                failures.append(f"{name} unsupported measurement protocol {row.get('measurement_protocol')!r}")
                continue
            if row.get("warmup_methodology") != "prime-export-memory-measured-then-five-duration-only-plus-memory-measured-pairs":
                failures.append(f"{name} unsupported warmup methodology")
                continue
            if row.get("post_gc_confirmed") != "true":
                failures.append(f"{name} lacks confirmed post-GC evidence")
                continue
            try:
                requested = int(float(row.get("gc_samples_requested", "-1")))
                confirmed = int(float(row.get("gc_samples_confirmed", "-1")))
                occupancy = int(float(row.get("occupancy_sample_count", "0")))
                native_rss = int(float(row.get("native_rss_sample_count", "0")))
            except ValueError:
                failures.append(f"{name} malformed sample accounting")
                continue
            if (
                requested <= 0
                or confirmed <= 0
                or confirmed > requested
                or confirmed * 2 < requested
                or occupancy <= 0
                or native_rss <= 0
            ):
                failures.append(f"{name} lacks sufficient independent sample/GC accounting")
                continue
        tuples.add(tuple(row.get(k, "") for k in ("revision", "device", "api", "abi", "heap_limit_mb", "environment")))
    if label == "memory":
        ram_values = {row.get("ram_total_mb", "") for row in rows}
        if len(ram_values) != 1:
            failures.append(f"mixed memory RAM metadata inside downloaded artifact: {sorted(ram_values)}")
    if len(tuples) > 1:
        failures.append(f"mixed environment/driver metadata inside downloaded {label} artifact")
    return tuples


def validate_driver_environment(driver_path, revision, expected_environment, benchmark_rows, memory_path, failures):
    """Cross-check in-process metadata against host-adb metadata recorded independently."""
    if not os.path.isfile(driver_path):
        failures.append("independently recorded host Android driver metadata missing")
        return
    try:
        with open(driver_path) as handle:
            driver = json.load(handle)
    except Exception as exc:
        failures.append(f"independent Android driver metadata unparsable: {exc}")
        return
    if driver.get("driverMetadataSchema") != "pocketforge.android-driver-environment/v1":
        failures.append("unsupported independent Android driver metadata schema")
        return
    if revision and driver.get("revision") != revision:
        failures.append("independent Android driver metadata revision mismatch")
        return
    if driver.get("environment") != expected_environment:
        failures.append("independent Android driver metadata environment mismatch")
        return
    if driver.get("captureChannel") != "host-adb":
        failures.append("independent Android driver metadata was not captured through host adb")
        return
    if driver.get("device") != EXPECTED_DEVICE:
        failures.append(f"independent driver device mismatch: {driver.get('device')!r}")
        return
    if str(driver.get("api")) != "35" or "x86_64" not in str(driver.get("abi")):
        failures.append("independent driver API/ABI metadata outside the controlled environment")
        return
    if not finite_number(driver.get("heapLimitMb")) or not 128 <= float(driver.get("heapLimitMb", 0)) <= 512:
        failures.append("independent driver heap metadata implausible")
        return
    if not finite_number(driver.get("ramTotalMb")):
        failures.append("independent driver RAM metadata malformed")
        return
    ram = float(driver.get("ramTotalMb", 0))
    if expected_environment == "constrained":
        ram_valid = 1400 <= ram <= 1700
    else:
        ram_valid = 1800 <= ram <= 4096
    if not ram_valid:
        failures.append(f"independent driver RAM metadata outside controlled {expected_environment} range: {ram}")
        return

    if benchmark_rows:
        row = benchmark_rows[0]
        for driver_key, row_key in (("device", "device"), ("api", "api"), ("abi", "abi"), ("heapLimitMb", "heap_limit_mb")):
            if str(driver.get(driver_key)) != str(row.get(row_key)):
                failures.append(f"benchmark/driver {row_key} divergence: {row.get(row_key)!r} != host {driver.get(driver_key)!r}")
    try:
        with open(memory_path, newline="") as handle:
            memory_rows = list(csv.DictReader(handle))
    except Exception:
        memory_rows = []
    if memory_rows:
        row = memory_rows[0]
        for driver_key, row_key in (("device", "device"), ("api", "api"), ("abi", "abi"), ("heapLimitMb", "heap_limit_mb")):
            if str(driver.get(driver_key)) != str(row.get(row_key)):
                failures.append(f"memory/driver {row_key} divergence: {row.get(row_key)!r} != host {driver.get(driver_key)!r}")
        try:
            if abs(float(row.get("ram_total_mb", "-999999")) - float(driver.get("ramTotalMb"))) > 2:
                failures.append(
                    f"memory/driver RAM divergence: {row.get('ram_total_mb')!r} MB != host {driver.get('ramTotalMb')!r} MB"
                )
        except (TypeError, ValueError):
            failures.append("memory/driver RAM comparison malformed")


def validate_memory_repetition_schema(rows, failures):
    for row in rows:
        label = f"{row.get('scenario')!r}/{row.get('row_count')!r}"
        if row.get("repetitions") != str(MEMORY_REPETITION_COUNT):
            failures.append(f"memory row {label} has repetitions={row.get('repetitions')!r}, expected {MEMORY_REPETITION_COUNT}")
            continue
        for metric in MEMORY_REPETITION_METRICS:
            try:
                runs = [float(row[f"{metric}_run_{i}"]) for i in range(1, MEMORY_REPETITION_COUNT + 1)]
                allow_negative = metric.endswith("retained_bytes")
                if any(not ((allow_negative or value >= 0) and math.isfinite(value)) for value in runs):
                    raise ValueError("nonfinite or invalid-sign repetition")
                if float(row[metric]) != median(runs):
                    failures.append(f"memory row {label} aggregate {metric} does not equal its repetition median")
            except Exception:
                failures.append(f"memory row {label} has missing, malformed or nonfinite {metric} repetitions")
        try:
            for repetition in range(1, MEMORY_REPETITION_COUNT + 1):
                live = float(row[f"peak_managed_live_heap_increase_bytes_run_{repetition}"])
                occupancy = float(row[f"peak_managed_heap_increase_bytes_run_{repetition}"])
                if live > occupancy:
                    failures.append(
                        f"memory row {label} repetition {repetition} live-memory increase exceeds occupancy increase"
                    )
        except Exception:
            failures.append(f"memory row {label} lacks comparable live/occupancy repetition evidence")
        try:
            if float(row["peak_managed_live_heap_bytes"]) > float(row["peak_managed_heap_bytes"]):
                failures.append(f"memory row {label} live heap peak exceeds occupancy peak")
            if float(row["peak_managed_live_heap_increase_bytes"]) > float(row["peak_managed_heap_increase_bytes"]):
                failures.append(f"memory row {label} live heap increase exceeds occupancy increase")
        except Exception:
            failures.append(f"memory row {label} has malformed live/occupancy aggregate evidence")


def validate_memory(path, revision, failures, expected_environment, enforce_streaming_budgets=True):
    if not os.path.isfile(path):
        failures.append("downloaded memory artifact missing")
        return
    with open(path) as f:
        rows = list(csv.DictReader(f))
    keys = {(r.get("scenario", ""), r.get("row_count", "")) for r in rows}
    missing = [k for k in MEMORY_REQUIRED if k not in keys]
    if missing:
        failures.append(f"missing mandatory memory measurements in downloaded artifact: {missing}")
    if len(keys) != len(rows):
        failures.append("duplicate or malformed memory rows in downloaded artifact")
    if revision:
        bad = [f"{r.get('scenario')}/{r.get('row_count')}" for r in rows if r.get("revision") != revision]
        if bad:
            failures.append(f"memory revision mismatch in downloaded artifact rows: {bad[:5]}")
    for r in rows:
        for field in ("environment", "device", "api", "abi", "revision", "peak_managed_heap_increase_bytes", "managed_heap_retained_bytes"):
            if not r.get(field):
                failures.append(f"memory row {r.get('scenario')!r}/{r.get('row_count')!r} missing mandatory field {field}")
                break
    validate_memory_repetition_schema(rows, failures)
    memory_metadata = validate_environment_metadata(rows, failures, "memory", expected_environment)
    control = next((r for r in rows if r.get("scenario") == "buffering-negative-control" and r.get("row_count") == "100001"), None)
    if control:
        try:
            budget = 5 * 1024 * 1024
            if float(control["peak_managed_heap_increase_bytes"]) <= budget:
                failures.append("downloaded memory control does not prove benchmark sensitivity")
        except Exception:
            failures.append("downloaded memory control contains unparsable measurements")
    if enforce_streaming_budgets:
        failures.extend("downloaded " + violation for violation in streaming_budget_violations(rows))
    small = next((r for r in rows if r.get("scenario") == "streaming-export" and r.get("row_count") == "1001"), None)
    large = next((r for r in rows if r.get("scenario") == "streaming-export" and r.get("row_count") == "100001"), None)
    if enforce_streaming_budgets and small and large:
        try:
            native_limit = 2.0 * float(small["peak_native_heap_increase_bytes"]) + 1024 * 1024
            rss_limit = 2.0 * float(small["peak_rss_increase_bytes"]) + 4 * 1024 * 1024
            if float(large["peak_native_heap_increase_bytes"]) > native_limit:
                failures.append("downloaded memory evidence shows unbounded native scaling")
            if float(large["peak_rss_increase_bytes"]) > rss_limit:
                failures.append("downloaded memory evidence shows unbounded RSS scaling")
        except Exception:
            failures.append("downloaded memory scaling fields are unparsable")
    validate_csv_json_equivalence(path, rows, failures, "memory")
    return memory_metadata


def main():
    path = sys.argv[1]
    revision = sys.argv[2] if len(sys.argv) > 2 else None
    memory_path = sys.argv[3] if len(sys.argv) > 3 else path.rsplit(".csv", 1)[0] + "-memory.csv"
    expected_environment = "constrained" if "constrained" in os.path.basename(path) else "standard"
    csv_stem = os.path.basename(path).rsplit(".csv", 1)[0]
    if csv_stem == "benchmark-results-comparison":
        default_driver_name = "benchmark-comparison-driver-environment.json"
    elif expected_environment == "constrained":
        default_driver_name = "benchmark-constrained-driver-environment.json"
    else:
        default_driver_name = "benchmark-driver-environment.json"
    driver_path = sys.argv[4] if len(sys.argv) > 4 else os.path.join(os.path.dirname(path), default_driver_name)
    failures = []
    with open(path) as f:
        rows = list(csv.DictReader(f))
    if not rows:
        failures.append("artifact contains no measurement rows")
    scenarios = [r.get("scenario", "") for r in rows]
    missing = [s for s in REQUIRED if s not in scenarios]
    if missing:
        failures.append(f"missing mandatory scenarios in downloaded artifact: {missing}")
    if len(set(scenarios)) != len(scenarios):
        failures.append("duplicate scenario rows in downloaded artifact")
    unexpected = sorted(set(scenarios) - set(REQUIRED))
    if unexpected:
        failures.append(f"unexpected scenario rows in downloaded artifact: {unexpected}")
    if revision:
        bad = [r["scenario"] for r in rows if r.get("revision") != revision]
        if bad:
            failures.append(f"revision mismatch in downloaded artifact rows: {bad[:5]}")
    for r in rows:
        for field in ("environment", "device", "api", "abi", "revision"):
            if not r.get(field):
                failures.append(f"row {r.get('scenario')!r} missing mandatory identity field {field}")
                break
        expected_outcome = (r.get("expected_outcome") or "").strip()
        actual_outcome = (r.get("actual_outcome") or "").strip()
        outcome_allowed = lambda value: value in {"pass", "interrupted", "unavailable"} or value.startswith("failure:")
        if not outcome_allowed(expected_outcome) or not outcome_allowed(actual_outcome):
            failures.append(f"row {r.get('scenario')!r} has unconstrained outcome metadata")
        elif expected_outcome == "pass" and actual_outcome != "pass":
            failures.append(f"row {r.get('scenario')!r} expected success but observed {actual_outcome!r}")
        elif actual_outcome == "pass" and expected_outcome != "pass":
            failures.append(f"row {r.get('scenario')!r} reports success inconsistent with expectation {expected_outcome!r}")
    validate_benchmark_repetition_schema(rows, failures)
    validate_csv_json_equivalence(path, rows, failures, "benchmark")
    benchmark_metadata = validate_environment_metadata(rows, failures, "benchmark", expected_environment)
    memory_metadata = validate_memory(memory_path, revision, failures, expected_environment) or set()
    overlapping_keys = ("revision", "device", "api", "abi", "heap_limit_mb", "environment")
    if benchmark_metadata and memory_metadata:
        b = next(iter(benchmark_metadata))
        m = next(iter(memory_metadata))
        if b != m:
            failures.append("benchmark/memory driver environment metadata divergence")
    validate_driver_environment(driver_path, revision, expected_environment, rows, memory_path, failures)
    if failures:
        print("DOWNLOADED-ARTIFACT VALIDATION FAILURE:", file=sys.stderr)
        for x in failures:
            print("  - " + x, file=sys.stderr)
        return 1
    print(f"downloaded artifacts validated: {len(rows)} benchmark rows plus mandatory memory evidence")
    return 0


if __name__ == "__main__":
    sys.exit(main() if len(sys.argv) >= 2 else 2)
