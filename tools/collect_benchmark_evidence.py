#!/usr/bin/env python3
"""Round-7 F-05: reliable structured benchmark evidence collector.

Primary channel: machine-readable logcat records (BENCHCSV|/BENCHHDR|) which
survive instrumentation teardown. Secondary: the application external-files CSV.
Produces both CSV and JSON artifacts from the same authoritative records.

Replaces the grep-based collector whose `[^\\r]` character class excluded the
letter 'r', truncating scenario names and measurement fields.
"""
import csv
import io
import json
import os
import subprocess
import sys
import re
import math


MARKER_ROW = "BENCHCSV|"
MARKER_HDR = "BENCHHDR|"
EXPECTED_HEADER = ("scenario,export_baseline_heap_bytes,export_peak_heap_bytes,export_heap_increase_bytes,"
                   "export_baseline_rss_bytes,export_peak_rss_bytes,export_rss_increase_bytes,export_ms,export_ms_run_1,export_ms_run_2,export_ms_run_3,"
                   "restore_baseline_heap_bytes,restore_peak_heap_bytes,restore_heap_increase_bytes,"
                   "restore_baseline_rss_bytes,restore_peak_rss_bytes,restore_rss_increase_bytes,restore_ms,restore_ms_run_1,restore_ms_run_2,restore_ms_run_3,"
                   "backup_bytes,record_count,revision,device,api,abi,heap_limit_mb,environment,"
                   "expected_outcome,actual_outcome,extra")
APP_FILES = "/sdcard/Android/data/com.aistudio.forgelocal.vqxkzn/files/benchmark-results.csv"
MEM_APP_FILES = "/sdcard/Android/data/com.aistudio.forgelocal.vqxkzn/files/backup-memory-benchmark.csv"
MEM_MARKER_ROW = "MEMCSV|"
MEM_MARKER_HDR = "MEMHDR|"
MEMORY_REPETITION_COUNT = 5
HEX40 = re.compile(r"^[0-9a-f]{40}$")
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
MEMORY_REPETITION_HEADER = ",".join(
    f"{metric}_run_{repetition}"
    for metric in MEMORY_REPETITION_METRICS
    for repetition in range(1, MEMORY_REPETITION_COUNT + 1)
)
EXPECTED_MEMORY_HEADER = ("scenario,row_count,backup_bytes,uncompressed_estimate_bytes,"
    "baseline_managed_heap_bytes,peak_managed_heap_bytes,peak_managed_heap_increase_bytes,post_managed_heap_bytes,managed_heap_retained_bytes,"
    "peak_managed_live_heap_bytes,peak_managed_live_heap_increase_bytes,"
    "baseline_native_heap_bytes,peak_native_heap_bytes,peak_native_heap_increase_bytes,post_native_heap_bytes,native_heap_retained_bytes,"
    "baseline_rss_bytes,peak_rss_bytes,peak_rss_increase_bytes,post_rss_bytes,rss_retained_bytes,duration_ms,"
    "revision,device,api,abi,heap_limit_mb,ram_total_mb,environment,repetitions,"
    "occupancy_sample_count,native_rss_sample_count,gc_samples_requested,gc_samples_confirmed,post_gc_confirmed,measurement_protocol,warmup_methodology," + MEMORY_REPETITION_HEADER)
DIAG_DIR = "benchmark-collection-diagnostics"


def extract_record(line, marker):
    """Split once on the literal marker; strip only trailing line terminators."""
    if marker not in line:
        return None
    return line.split(marker, 1)[1].rstrip("\r\n")


def parse_logcat(text):
    header = None
    rows = []
    for line in text.splitlines():
        h = extract_record(line, MARKER_HDR)
        if h is not None and header is None:
            header = h
            continue
        r = extract_record(line, MARKER_ROW)
        if r is not None:
            rows.append(r)
    return header, rows


def parse_memory_logcat(text):
    header = None
    rows = []
    for line in text.splitlines():
        h = extract_record(line, MEM_MARKER_HDR)
        if h is not None and header is None:
            header = h
            continue
        r = extract_record(line, MEM_MARKER_ROW)
        if r is not None:
            rows.append(r)
    return header, rows


# Must mirror Phase41RegressionInstrumentedTest exactly. These are absolute
# bounded-streaming ceilings, deliberately not proportional to payload size.
def memory_peak_budget(estimate):
    return 5 * 1024 * 1024


def memory_native_peak_budget(estimate):
    return 6 * 1024 * 1024


def memory_rss_peak_budget(estimate):
    return 20 * 1024 * 1024


def memory_managed_retention_budget(estimate):
    return 2 * 1024 * 1024


def memory_native_retention_budget(estimate):
    return 3 * 1024 * 1024


def memory_rss_retention_budget(estimate):
    return 10 * 1024 * 1024


def median(values):
    ordered = sorted(values)
    return ordered[len(ordered) // 2]


def validate_memory_repetitions(rec, errors):
    try:
        repetitions = int(rec.get("repetitions", ""))
    except ValueError:
        errors.append(f"missing or malformed repetition count in {rec.get('scenario')!r}/{rec.get('row_count')!r}")
        return
    if repetitions != MEMORY_REPETITION_COUNT:
        errors.append(
            f"memory measurement {rec.get('scenario')!r}/{rec.get('row_count')!r} has {repetitions} repetitions, "
            f"expected exactly {MEMORY_REPETITION_COUNT}"
        )
        return
    for metric in MEMORY_REPETITION_METRICS:
        try:
            runs = [float(rec[f"{metric}_run_{i}"]) for i in range(1, MEMORY_REPETITION_COUNT + 1)]
        except (KeyError, ValueError):
            errors.append(f"missing or malformed {metric} repetition series in {rec.get('scenario')!r}/{rec.get('row_count')!r}")
            continue
        allow_negative = metric.endswith("retained_bytes")
        if any(not ((allow_negative or value >= 0) and math.isfinite(value)) for value in runs):
            errors.append(f"nonfinite or invalid-sign {metric} repetition in {rec.get('scenario')!r}/{rec.get('row_count')!r}")
            continue
        expected_median = median(runs)
        try:
            reported = float(rec[metric])
        except ValueError:
            continue
        if reported != expected_median:
            errors.append(
                f"{metric} aggregate mismatch in {rec.get('scenario')!r}/{rec.get('row_count')!r}: "
                f"{reported} != median repetition {expected_median}"
            )
    try:
        for repetition in range(1, MEMORY_REPETITION_COUNT + 1):
            live = float(rec[f"peak_managed_live_heap_increase_bytes_run_{repetition}"])
            occupancy = float(rec[f"peak_managed_heap_increase_bytes_run_{repetition}"])
            if live > occupancy:
                errors.append(
                    f"confirmed live-memory repetition exceeds occupancy in {rec.get('scenario')!r}/{rec.get('row_count')!r} "
                    f"run {repetition}: {live} > {occupancy}"
                )
    except (KeyError, ValueError):
        pass


def validate_memory_rows(header, rows, expected_revision=None, expected_environment="standard", enforce_streaming_bounds=True):
    """Validate dedicated during-export memory measurements.

    The memory artifact is independently mandatory: post-GC retention alone cannot
    prove bounded peak memory, and the buffering control must prove the budget detects
    the regression it exists to prevent.
    """
    errors = []
    if header is None:
        errors.append("missing memory header record")
        header = EXPECTED_MEMORY_HEADER
    if header.strip() != EXPECTED_MEMORY_HEADER:
        errors.append(f"unsupported memory schema: {header!r}")
    names = EXPECTED_MEMORY_HEADER.split(",")
    nfields = len(names)
    valid = []
    seen = {}
    numeric_fields = [n for n in names if n not in ("scenario", "revision", "device", "abi", "environment", "post_gc_confirmed", "measurement_protocol", "warmup_methodology")]
    for raw in rows:
        try:
            fields = next(csv.reader(io.StringIO(raw)))
        except csv.Error as e:
            errors.append(f"malformed memory CSV record: {raw!r}: {e}")
            continue
        if len(fields) != nfields:
            errors.append(f"truncated or overlong memory record ({len(fields)} fields): {raw!r}")
            continue
        rec = dict(zip(names, fields))
        bad = False
        for nf in numeric_fields:
            try:
                v = float(rec[nf])
                if not math.isfinite(v):
                    raise ValueError("nonfinite")
            except ValueError:
                errors.append(f"invalid numerical memory field {nf} in {rec.get('scenario')!r}: {rec[nf]!r}")
                bad = True
                break
        if bad:
            continue
        for base, peak in (
            ("baseline_managed_heap_bytes", "peak_managed_heap_bytes"),
            ("baseline_native_heap_bytes", "peak_native_heap_bytes"),
            ("baseline_rss_bytes", "peak_rss_bytes"),
        ):
            if float(rec[peak]) < float(rec[base]):
                errors.append(f"logical memory violation in {rec['scenario']!r}/{rec['row_count']}: {peak} below {base}")
                bad = True
                break
        if bad:
            continue
        if float(rec["peak_managed_live_heap_bytes"]) > float(rec["peak_managed_heap_bytes"]):
            errors.append(f"logical memory violation in {rec['scenario']!r}/{rec['row_count']}: live heap peak above occupancy peak")
            continue
        if float(rec["peak_managed_live_heap_increase_bytes"]) > float(rec["peak_managed_heap_increase_bytes"]):
            errors.append(f"logical memory violation in {rec['scenario']!r}/{rec['row_count']}: live heap increase above occupancy increase")
            continue
        validate_memory_repetitions(rec, errors)
        if expected_revision:
            if not HEX40.fullmatch(expected_revision):
                errors.append("expected memory revision binding is not an exact lowercase 40-character commit SHA")
                continue
            if rec["revision"] == "local":
                errors.append(f"literal 'local' revision in memory record {rec['scenario']!r}/{rec['row_count']}")
                continue
            if rec["revision"] != expected_revision:
                errors.append(f"memory revision mismatch in {rec['scenario']!r}/{rec['row_count']}: {rec['revision']} != {expected_revision}")
                continue
        if not rec["device"] or not rec["abi"] or rec["abi"] == "unknown":
            errors.append(f"missing device/ABI memory metadata in {rec['scenario']!r}/{rec['row_count']}")
            continue
        if rec["device"] != "Android SDK built for x86_64":
            errors.append(f"unexpected memory device metadata {rec['device']!r}; expected controlled emulator Android SDK built for x86_64")
            continue
        if rec["api"] != "35":
            errors.append(f"unexpected memory API metadata {rec['api']!r}; expected API 35")
            continue
        if "x86_64" not in rec["abi"]:
            errors.append(f"unexpected memory ABI metadata {rec['abi']!r}; expected x86_64 emulator ABI")
            continue
        heap_limit = float(rec["heap_limit_mb"])
        if not 128 <= heap_limit <= 512:
            errors.append(f"implausible memory heap limit metadata {rec['heap_limit_mb']!r}")
            continue
        ram_total = float(rec["ram_total_mb"])
        if expected_environment == "constrained":
            if not 1400 <= ram_total <= 1700:
                errors.append(f"constrained memory RAM metadata {rec['ram_total_mb']!r} outside controlled 1536M tolerance")
                continue
        elif not 1800 <= ram_total <= 4096:
            errors.append(f"standard memory RAM metadata {rec['ram_total_mb']!r} outside controlled emulator tolerance")
            continue
        if rec["environment"] != expected_environment:
            errors.append(f"memory environment mismatch: {rec['environment']!r} != {expected_environment!r}")
            continue
        if rec["measurement_protocol"] != "pocketforge-memory/v2":
            errors.append(f"unsupported memory measurement protocol {rec['measurement_protocol']!r}")
            continue
        if rec["warmup_methodology"] != "prime-export-memory-measured-then-five-duration-only-plus-memory-measured-pairs":
            errors.append(f"unsupported memory warmup methodology {rec['warmup_methodology']!r}")
            continue
        if rec["post_gc_confirmed"] != "true":
            errors.append(f"memory row lacks confirmed post-operation GC completion")
            continue
        if int(float(rec["occupancy_sample_count"])) <= 0 or int(float(rec["native_rss_sample_count"])) <= 0:
            errors.append("memory row lacks independent occupancy/native-RSS samples")
            continue
        gc_confirmed = int(float(rec["gc_samples_confirmed"]))
        gc_requested = int(float(rec["gc_samples_requested"]))
        if gc_confirmed <= 0 or gc_confirmed > gc_requested or gc_confirmed * 2 < gc_requested:
            errors.append("memory row lacks sufficient confirmed managed-GC sample accounting")
            continue
        key = (rec["scenario"], rec["row_count"])
        if key in seen:
            if seen[key] == raw:
                errors.append(f"duplicate memory measurement for {key!r}")
            else:
                errors.append(f"conflicting duplicate memory measurement for {key!r}")
            continue
        seen[key] = raw
        valid.append((fields, rec))

    by_key = {(r["scenario"], r["row_count"]): r for _, r in valid}
    for rows_required in ("1001", "10000", "100001"):
        if ("streaming-export", rows_required) not in by_key:
            errors.append(f"missing mandatory streaming-export memory measurement for {rows_required} rows")
    control = by_key.get(("buffering-negative-control", "100001"))
    if control is None:
        errors.append("missing mandatory buffering negative-control memory measurement for 100001 rows")
    else:
        budget = memory_peak_budget(control["uncompressed_estimate_bytes"])
        if float(control["peak_managed_heap_increase_bytes"]) <= budget:
            errors.append("buffering negative control did not exceed the streaming managed-peak budget — benchmark sensitivity unproven")

    for row_count in ("1001", "10000", "100001"):
        streaming = by_key.get(("streaming-export", row_count))
        if streaming is None or not enforce_streaming_bounds:
            continue
        checks = (
            ("peak_managed_heap_increase_bytes", memory_peak_budget, "managed-peak"),
            ("peak_native_heap_increase_bytes", memory_native_peak_budget, "native-peak"),
            ("peak_rss_increase_bytes", memory_rss_peak_budget, "rss-peak"),
            ("managed_heap_retained_bytes", memory_managed_retention_budget, "managed-retention"),
            ("native_heap_retained_bytes", memory_native_retention_budget, "native-retention"),
            ("rss_retained_bytes", memory_rss_retention_budget, "rss-retention"),
        )
        for field, budget_fn, label in checks:
            budget = budget_fn(streaming["uncompressed_estimate_bytes"])
            if float(streaming[field]) >= budget:
                errors.append(f"streaming {row_count}-row measurement violates its {label} budget")
            for repetition in range(1, MEMORY_REPETITION_COUNT + 1):
                run_value = float(streaming[f"{field}_run_{repetition}"])
                if run_value >= budget:
                    errors.append(
                        f"streaming {row_count}-row repetition {repetition} violates hard {label} budget"
                    )
        for repetition in range(1, MEMORY_REPETITION_COUNT + 1):
            if float(streaming[f"peak_managed_live_heap_increase_bytes_run_{repetition}"]) > float(streaming[f"peak_managed_heap_increase_bytes_run_{repetition}"]):
                errors.append(f"streaming {row_count}-row repetition {repetition} live peak exceeds occupancy peak")

    small = by_key.get(("streaming-export", "1001"))
    large = by_key.get(("streaming-export", "100001"))
    if enforce_streaming_bounds and small is not None and large is not None:
        # Scaling guard: fixed startup/page-cache costs may dominate the smallest
        # fixture, but native/RSS peak growth across a 100x row-count increase must
        # remain tightly bounded. Managed heap is reported but not used as the primary
        # scaling proof because it includes GC-timing artifacts even in correct code.
        native_limit = 2.0 * float(small["peak_native_heap_increase_bytes"]) + 1024 * 1024
        rss_limit = 2.0 * float(small["peak_rss_increase_bytes"]) + 4 * 1024 * 1024
        if float(large["peak_native_heap_increase_bytes"]) > native_limit:
            errors.append("streaming native peak scales with row count beyond the bounded-export tolerance")
        if float(large["peak_rss_increase_bytes"]) > rss_limit:
            errors.append("streaming RSS peak scales with row count beyond the bounded-export tolerance")
    return valid, errors


def write_memory_artifacts(valid, out_csv, out_json):
    fields_list = [f for f, _ in valid]
    recs = [r for _, r in valid]
    with open(out_csv, "w", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(EXPECTED_MEMORY_HEADER.split(","))
        w.writerows(fields_list)
    with open(out_json, "w") as fh:
        json.dump({"header": EXPECTED_MEMORY_HEADER.split(","), "measurements": recs}, fh, indent=2, ensure_ascii=False)
        fh.write("\n")


def validate_rows(header, rows, expected_revision=None, expected_environment=None):
    """Validate measurement records. Returns (valid_rows, errors)."""
    errors = []
    if header is None:
        errors.append("missing header record")
        header = EXPECTED_HEADER
    if header.strip() != EXPECTED_HEADER:
        errors.append(f"unsupported schema: {header!r}")
    nfields = len(EXPECTED_HEADER.split(","))
    valid = []
    seen = {}
    for raw in rows:
        try:
            fields = next(csv.reader(io.StringIO(raw)))
        except csv.Error as e:
            errors.append(f"malformed CSV record: {raw!r}: {e}")
            continue
        if len(fields) != nfields:
            errors.append(f"truncated or overlong record ({len(fields)} fields): {raw!r}")
            continue
        rec = dict(zip(EXPECTED_HEADER.split(","), fields))
        numeric_failed = False
        for numfield in ("export_baseline_heap_bytes", "export_peak_heap_bytes", "export_heap_increase_bytes",
                         "export_baseline_rss_bytes", "export_peak_rss_bytes", "export_rss_increase_bytes", "export_ms",
                         "restore_baseline_heap_bytes", "restore_peak_heap_bytes", "restore_heap_increase_bytes",
                         "restore_baseline_rss_bytes", "restore_peak_rss_bytes", "restore_rss_increase_bytes", "restore_ms",
                         "api", "heap_limit_mb"):
            try:
                if not math.isfinite(float(rec[numfield])):
                    raise ValueError("nonfinite")
            except ValueError:
                errors.append(f"invalid numerical field {numfield} in {rec.get('scenario')!r}: {rec[numfield]!r}")
                numeric_failed = True
                break
        # backup_bytes / record_count may be the explicit literal "unavailable" — never zero-filled.
        if not numeric_failed:
            for optfield in ("backup_bytes", "record_count", "export_ms_run_1", "export_ms_run_2", "export_ms_run_3", "restore_ms_run_1", "restore_ms_run_2", "restore_ms_run_3"):
                v = rec.get(optfield, "")
                if v != "unavailable":
                    try:
                        if not math.isfinite(float(v)):
                            raise ValueError("nonfinite")
                    except ValueError:
                        errors.append(f"invalid numerical field {optfield} in {rec.get('scenario')!r}: {v!r}")
                        numeric_failed = True
                        break
        if not numeric_failed and rec.get("actual_outcome") == "pass":
            repetition_failed = False
            for metric in ("export_ms", "restore_ms"):
                try:
                    runs = [float(rec[f"{metric}_run_{index}"]) for index in range(1, 4)]
                    if any(not math.isfinite(value) or value < 0 for value in runs):
                        raise ValueError("nonfinite or negative repetition")
                    if float(rec[metric]) != sorted(runs)[1]:
                        raise ValueError("aggregate is not repetition median")
                except (ValueError, KeyError):
                    errors.append(
                        f"successful benchmark row {rec.get('scenario')!r} lacks genuine finite three-repetition {metric} evidence"
                    )
                    repetition_failed = True
                    break
            if repetition_failed:
                numeric_failed = True
        if numeric_failed:
            continue
        # Round-10 P1-04/P1-07: structural and logical-relationship validation.
        if not rec["scenario"].strip():
            errors.append("empty scenario name")
            continue
        def numval(f):
            try:
                return float(rec[f])
            except (ValueError, KeyError):
                return None
        # NaN and infinities are numeric for float() but are not measurements.
        nan_found = False
        for nf in ("export_baseline_heap_bytes", "export_ms"):
            v = numval(nf)
            if v is not None and math.isnan(v):
                errors.append(f"NaN measurement {nf} in {rec.get('scenario')!r} — not a measurement")
                nan_found = True
                break
        if nan_found:
            continue
        for dur in ("export_ms", "restore_ms"):
            v = numval(dur)
            if v is not None and v < 0:
                errors.append(f"negative duration {dur} in {rec.get('scenario')!r}")
                numeric_failed = True
                break
        if numeric_failed:
            continue
        # Logical relationships: peak must never be below baseline for heap and RSS.
        logical_bad = False
        for base, peak in (
            ("export_baseline_heap_bytes", "export_peak_heap_bytes"),
            ("export_baseline_rss_bytes", "export_peak_rss_bytes"),
            ("restore_baseline_heap_bytes", "restore_peak_heap_bytes"),
            ("restore_baseline_rss_bytes", "restore_peak_rss_bytes"),
        ):
            bv, pv = numval(base), numval(peak)
            if bv is not None and pv is not None and pv < bv:
                errors.append(f"logical violation in {rec.get('scenario')!r}: {peak} ({pv}) below {base} ({bv})")
                logical_bad = True
                break
        if logical_bad:
            continue
        # Constrained outcome vocabulary (round-10 P1-05): outcomes are machine-meaningful.
        ao = rec.get("actual_outcome", "")
        if not (ao == "pass" or ao == "interrupted" or ao.startswith("failure:") or ao == "unavailable"):
            errors.append(f"unconstrained actual_outcome in {rec.get('scenario')!r}: {ao!r}")
            continue
        eo = rec.get("expected_outcome", "")
        if not (eo == "pass" or eo == "interrupted" or eo.startswith("failure:") or eo == "unavailable"):
            errors.append(f"unconstrained expected_outcome in {rec.get('scenario')!r}: {eo!r}")
            continue
        # Round-11 P1-04: scenario-specific expected-versus-actual agreement. Evidence of a
        # failed scenario must NEVER be presented as passing evidence.
        if eo == "pass" and ao != "pass":
            errors.append(
                f"OUTCOME_DIVERGENCE in {rec.get('scenario')!r}: expected pass but actual {ao!r} — failing evidence cannot pass"
            )
            continue
        # Exact environment binding: measurements must come from the environment they claim.
        if expected_environment is not None:
            env = rec.get("environment", "")
            if env and env != expected_environment:
                errors.append(
                    f"ENVIRONMENT_MISMATCH in {rec.get('scenario')!r}: {env!r} recorded in {expected_environment!r} collection"
                )
                continue
        if True:
            if rec["device"] != "Android SDK built for x86_64":
                errors.append(f"unexpected benchmark device metadata {rec['device']!r}; expected controlled emulator Android SDK built for x86_64")
                continue
            if rec["api"] != "35":
                errors.append(f"unexpected benchmark API metadata {rec['api']!r}; expected API 35")
                continue
            if "x86_64" not in rec["abi"]:
                errors.append(f"unexpected benchmark ABI metadata {rec['abi']!r}; expected x86_64 emulator ABI")
                continue
            try:
                heap_limit = float(rec["heap_limit_mb"])
            except ValueError:
                heap_limit = 0
            if not 128 <= heap_limit <= 512:
                errors.append(f"implausible benchmark heap limit metadata {rec['heap_limit_mb']!r}")
                continue
            if not rec["abi"] or rec["abi"] == "unknown":
                errors.append(f"missing ABI in {rec.get('scenario')!r}")
                continue
            if not rec["device"]:
                errors.append(f"missing device in {rec.get('scenario')!r}")
                continue
            if expected_revision:
                if not HEX40.fullmatch(expected_revision):
                    errors.append("expected benchmark revision binding is not an exact lowercase 40-character commit SHA")
                    continue
                if rec["revision"] == "local":
                    errors.append(f"literal 'local' revision in {rec.get('scenario')!r} — rejected in CI")
                    continue
                if rec["revision"] != expected_revision:
                    errors.append(f"revision mismatch in {rec.get('scenario')!r}: {rec['revision']} != {expected_revision}")
                    continue
            key = rec["scenario"]
            if key in seen:
                # Even a byte-identical duplicate means the measurement pipeline emitted the
                # same scenario twice. Unique evidence cannot be inferred by silently dropping
                # one copy; reject the duplicate loudly whether or not the values conflict.
                if seen[key] == raw:
                    errors.append(f"duplicate measurement for {key!r}")
                else:
                    errors.append(f"conflicting duplicate measurement for {key!r}")
                continue
            seen[key] = raw
            valid.append((fields, rec))
    return valid, errors


def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=120)


def write_artifacts(valid, out_csv, out_json, environment):
    fields_list = [f for f, _ in valid]
    recs = [r for _, r in valid]
    with open(out_csv, "w", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(EXPECTED_HEADER.split(","))
        w.writerows(fields_list)
    payload = {
        "environment": environment,
        "header": EXPECTED_HEADER.split(","),
        "measurements": recs,
    }
    with open(out_json, "w") as fh:
        json.dump(payload, fh, indent=2, ensure_ascii=False)
        fh.write("\n")


def preserve_diagnostics(logcat_text, note):
    os.makedirs(DIAG_DIR, exist_ok=True)
    with open(os.path.join(DIAG_DIR, "collection-failure.logcat.txt"), "w") as fh:
        fh.write(logcat_text[-200000:] if logcat_text else "")
    with open(os.path.join(DIAG_DIR, "collection-failure-note.txt"), "w") as fh:
        fh.write(note + "\n")


def main():
    out_csv = sys.argv[1] if len(sys.argv) > 1 else "benchmark-results.csv"
    environment = sys.argv[2] if len(sys.argv) > 2 else "standard"
    reference_baseline = len(sys.argv) > 3 and sys.argv[3] == "--reference-baseline"
    expected_revision = os.environ.get("EXPECTED_REVISION") or None
    out_json = out_csv.rsplit(".csv", 1)[0] + ".json"

    logcat_text = ""
    try:
        res = adb("logcat", "-d")
        logcat_text = res.stdout or ""
    except Exception as e:
        print(f"warning: logcat capture failed: {e}", file=sys.stderr)

    header, rows = parse_logcat(logcat_text)
    channel = "logcat"

    if not rows:
        # Secondary: file channel — only usable before instrumentation teardown.
        pull = subprocess.run(["adb", "pull", APP_FILES, out_csv + ".raw"],
                              capture_output=True, text=True, timeout=120)
        if pull.returncode == 0 and os.path.isfile(out_csv + ".raw"):
            with open(out_csv + ".raw", newline="") as fh:
                content = fh.read()
            lines = content.splitlines()
            if lines:
                header = lines[0]
                rows = [ln for ln in lines[1:] if ln.strip()]
                channel = "file"
            os.remove(out_csv + ".raw")

    if not rows:
        preserve_diagnostics(logcat_text, "no logcat evidence records and file channel unavailable")
        print("BENCHMARK EVIDENCE FAILURE: no logcat records and no file artifact", file=sys.stderr)
        return 1

    valid, errors = validate_rows(header, rows, expected_revision, expected_environment=environment)
    # Round-9 P1-04: conflicting duplicates and revision-binding violations corrupt the
    # meaning of every remaining record — they are FATAL even when valid rows survive.
    # Silently discarding a conflict and returning success with the residue is prohibited.
    # Round-10 P1-06: malformed evidence records are FATAL — a measurement pipeline that
    # silently drops unparsable rows can convert a failed or absent measurement into an
    # apparently complete artifact. No evidence record may be silently discarded.
    fatal = [e for e in errors if "duplicate measurement" in e or "duplicate memory measurement" in e or "conflicting duplicate" in e or "revision mismatch" in e or "'local' revision" in e or "malformed" in e]
    if fatal:
        preserve_diagnostics(logcat_text, "fatal evidence corruption: " + "; ".join(fatal[:10]))
        print("BENCHMARK EVIDENCE FAILURE: evidence integrity violations are fatal", file=sys.stderr)
        for e in fatal[:10]:
            print(f"  - {e}", file=sys.stderr)
        return 1
    if not valid:
        preserve_diagnostics(logcat_text, "no valid measurement records; errors: " + "; ".join(errors[:20]))
        print("BENCHMARK EVIDENCE FAILURE: no valid measurement records", file=sys.stderr)
        for e in errors[:20]:
            print(f"  - {e}", file=sys.stderr)
        return 1

    write_artifacts(valid, out_csv, out_json, environment)
    print(f"collected {len(valid)} benchmark records via {channel} channel -> {out_csv} + {out_json}")
    if errors:
        print(f"note: {len(errors)} malformed record(s) rejected:", file=sys.stderr)
        for e in errors[:10]:
            print(f"  - {e}", file=sys.stderr)

    mem_header, mem_rows = parse_memory_logcat(logcat_text)
    mem_channel = "logcat"
    if not mem_rows:
        pull = subprocess.run(["adb", "pull", MEM_APP_FILES, out_csv + ".memory.raw"],
                              capture_output=True, text=True, timeout=120)
        if pull.returncode == 0 and os.path.isfile(out_csv + ".memory.raw"):
            with open(out_csv + ".memory.raw", newline="") as fh:
                content = fh.read()
            lines = content.splitlines()
            if lines:
                mem_header = lines[0]
                mem_rows = [ln for ln in lines[1:] if ln.strip()]
                mem_channel = "file"
            os.remove(out_csv + ".memory.raw")
    mem_valid, mem_errors = validate_memory_rows(
        mem_header, mem_rows, expected_revision, environment,
        enforce_streaming_bounds=not reference_baseline
    )
    mem_base = out_csv.rsplit(".csv", 1)[0] + "-memory"
    # Failure evidence is still evidence: publish every structurally parseable memory
    # row before returning failure. Suppressing a failed measurement would make CI
    # artifacts less informative and could hide the magnitude or pattern of a regression.
    # Independent downloaded-artifact validation remains responsible for rejecting it.
    if mem_valid:
        write_memory_artifacts(mem_valid, mem_base + ".csv", mem_base + ".json")
        print(f"collected {len(mem_valid)} backup memory records via {mem_channel} channel -> {mem_base}.csv + {mem_base}.json")
    if mem_errors or not mem_valid:
        preserve_diagnostics(logcat_text, "memory evidence failure: " + "; ".join(mem_errors[:20]))
        print("BENCHMARK EVIDENCE FAILURE: backup memory evidence missing or invalid", file=sys.stderr)
        for e in mem_errors[:20]:
            print(f"  - {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
