#!/usr/bin/env python3
"""Independent validation of downloaded benchmark artifacts.

Re-validates published artifacts AFTER download — schema, scenario inventory,
revision consistency and exact CSV/JSON equivalence — proving the published
artifact is the same evidence the pipeline validated, never a substituted or
corrupted copy.
Usage: validate_downloaded_artifact.py <csv-path> [expected-revision] [memory-csv-path]
"""
import sys, csv, json, os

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
        for r in items:
            key = tuple(r.get(k, "") for k in key_fields)
            out[key] = r
        return out
    if keyed(jrows) != keyed(rows):
        failures.append(f"CSV/JSON measurement divergence in downloaded {label} artifact")


MEMORY_REPETITION_COUNT = 5
MEMORY_REPETITION_METRICS = ("duration_ms", "peak_managed_heap_increase_bytes", "peak_rss_increase_bytes")


def median(values):
    return sorted(values)[len(values) // 2]


def validate_memory_repetition_schema(rows, failures):
    for row in rows:
        label = f"{row.get('scenario')!r}/{row.get('row_count')!r}"
        if row.get("repetitions") != str(MEMORY_REPETITION_COUNT):
            failures.append(f"memory row {label} has repetitions={row.get('repetitions')!r}, expected {MEMORY_REPETITION_COUNT}")
            continue
        for metric in MEMORY_REPETITION_METRICS:
            try:
                runs = [float(row[f"{metric}_run_{i}"]) for i in range(1, MEMORY_REPETITION_COUNT + 1)]
                if any(not (value >= 0 and value == value and value != float("inf")) for value in runs):
                    raise ValueError("nonfinite or negative repetition")
                if float(row[metric]) != median(runs):
                    failures.append(f"memory row {label} aggregate {metric} does not equal its repetition median")
            except Exception:
                failures.append(f"memory row {label} has missing, malformed or nonfinite {metric} repetitions")


def validate_memory(path, revision, failures):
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
    control = next((r for r in rows if r.get("scenario") == "buffering-negative-control" and r.get("row_count") == "100001"), None)
    if control:
        try:
            budget = 5 * 1024 * 1024
            if float(control["peak_managed_heap_increase_bytes"]) <= budget:
                failures.append("downloaded memory control does not prove benchmark sensitivity")
        except Exception:
            failures.append("downloaded memory control contains unparsable measurements")
    budgets = {
        "peak_managed_heap_increase_bytes": 5 * 1024 * 1024,
        "peak_native_heap_increase_bytes": 6 * 1024 * 1024,
        "peak_rss_increase_bytes": 20 * 1024 * 1024,
        "managed_heap_retained_bytes": 2 * 1024 * 1024,
        "native_heap_retained_bytes": 3 * 1024 * 1024,
        "rss_retained_bytes": 10 * 1024 * 1024,
    }
    for r in rows:
        if r.get("scenario") != "streaming-export":
            continue
        for field, budget in budgets.items():
            try:
                if float(r[field]) >= budget:
                    failures.append(f"downloaded streaming memory row {r.get('row_count')} violates {field} budget")
            except Exception:
                failures.append(f"downloaded streaming memory row {r.get('row_count')} has unparsable {field}")
    small = next((r for r in rows if r.get("scenario") == "streaming-export" and r.get("row_count") == "1001"), None)
    large = next((r for r in rows if r.get("scenario") == "streaming-export" and r.get("row_count") == "100001"), None)
    if small and large:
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


def main():
    path = sys.argv[1]
    revision = sys.argv[2] if len(sys.argv) > 2 else None
    memory_path = sys.argv[3] if len(sys.argv) > 3 else path.rsplit(".csv", 1)[0] + "-memory.csv"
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
    if revision:
        bad = [r["scenario"] for r in rows if r.get("revision") != revision]
        if bad:
            failures.append(f"revision mismatch in downloaded artifact rows: {bad[:5]}")
    for r in rows:
        for field in ("environment", "device", "api", "abi", "revision"):
            if not r.get(field):
                failures.append(f"row {r.get('scenario')!r} missing mandatory identity field {field}")
                break
    validate_csv_json_equivalence(path, rows, failures, "benchmark")
    validate_memory(memory_path, revision, failures)
    if failures:
        print("DOWNLOADED-ARTIFACT VALIDATION FAILURE:", file=sys.stderr)
        for x in failures:
            print("  - " + x, file=sys.stderr)
        return 1
    print(f"downloaded artifacts validated: {len(rows)} benchmark rows plus mandatory memory evidence")
    return 0


if __name__ == "__main__":
    sys.exit(main() if len(sys.argv) >= 2 else 2)
