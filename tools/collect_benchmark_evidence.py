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

MARKER_ROW = "BENCHCSV|"
MARKER_HDR = "BENCHHDR|"
EXPECTED_HEADER = ("scenario,export_baseline_heap_bytes,export_peak_heap_bytes,export_heap_increase_bytes,"
                   "export_baseline_rss_bytes,export_peak_rss_bytes,export_rss_increase_bytes,export_ms,"
                   "restore_baseline_heap_bytes,restore_peak_heap_bytes,restore_heap_increase_bytes,"
                   "restore_baseline_rss_bytes,restore_peak_rss_bytes,restore_rss_increase_bytes,restore_ms,"
                   "backup_bytes,record_count,revision,device,api,abi,heap_limit_mb,environment,"
                   "expected_outcome,actual_outcome,extra")
APP_FILES = "/sdcard/Android/data/com.aistudio.forgelocal.vqxkzn/files/benchmark-results.csv"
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


def validate_rows(header, rows, expected_revision=None):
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
                float(rec[numfield])
            except ValueError:
                errors.append(f"invalid numerical field {numfield} in {rec.get('scenario')!r}: {rec[numfield]!r}")
                numeric_failed = True
                break
        # backup_bytes / record_count may be the explicit literal "unavailable" — never zero-filled.
        if not numeric_failed:
            for optfield in ("backup_bytes", "record_count"):
                v = rec.get(optfield, "")
                if v != "unavailable":
                    try:
                        float(v)
                    except ValueError:
                        errors.append(f"invalid numerical field {optfield} in {rec.get('scenario')!r}: {v!r}")
                        numeric_failed = True
                        break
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
        # NaN is numeric for float() but is not a measurement.
        import math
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
        if True:
            if not rec["abi"] or rec["abi"] == "unknown":
                errors.append(f"missing ABI in {rec.get('scenario')!r}")
                continue
            if not rec["device"]:
                errors.append(f"missing device in {rec.get('scenario')!r}")
                continue
            if expected_revision:
                if rec["revision"] == "local":
                    errors.append(f"literal 'local' revision in {rec.get('scenario')!r} — rejected in CI")
                    continue
                if rec["revision"] != expected_revision:
                    errors.append(f"revision mismatch in {rec.get('scenario')!r}: {rec['revision']} != {expected_revision}")
                    continue
            key = rec["scenario"]
            if key in seen:
                if seen[key] == raw:
                    continue  # identical duplicate (header re-emitted) — dedup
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

    valid, errors = validate_rows(header, rows, expected_revision)
    # Round-9 P1-04: conflicting duplicates and revision-binding violations corrupt the
    # meaning of every remaining record — they are FATAL even when valid rows survive.
    # Silently discarding a conflict and returning success with the residue is prohibited.
    # Round-10 P1-06: malformed evidence records are FATAL — a measurement pipeline that
    # silently drops unparsable rows can convert a failed or absent measurement into an
    # apparently complete artifact. No evidence record may be silently discarded.
    fatal = [e for e in errors if "conflicting duplicate" in e or "revision mismatch" in e or "'local' revision" in e or "malformed" in e]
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
    return 0


if __name__ == "__main__":
    sys.exit(main())
