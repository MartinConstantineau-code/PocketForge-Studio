#!/usr/bin/env python3
"""Round-7 F-05: permanent collector regression tests using representative
production log fixtures. Run in CI preflight before any emulator job."""
import csv
import io
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import collect_benchmark_evidence as C

HDR = C.EXPECTED_HEADER
REV = "c" * 40


def row(scenario, revision=REV, device="Android SDK built for x86_64", abi="x86_64",
        extra="", export_ms="597", restore_ms="938"):
    return (f"{scenario},1000,2000,1000,5000,6000,1000,{export_ms},{export_ms},{export_ms},{export_ms},1000,2000,1000,5000,6000,1000,{restore_ms},{restore_ms},{restore_ms},{restore_ms},"
            f"12345,1000,{revision},{device},35,{abi},192,standard,pass,pass,{extra}")


def logcat_line(record, marker=C.MARKER_ROW):
    return f"12-31 17:00:00.000  1234  1234 I BenchEvidence: {marker}{record}"


class TestExtraction(unittest.TestCase):
    def test_letter_r_preserved(self):
        # The round-6 defect: [^\r] excluded the letter r, truncating records.
        line = logcat_line(row("100k-records"))
        out = C.extract_record(line, C.MARKER_ROW)
        self.assertEqual(out, row("100k-records"))
        self.assertIn("records", out)

    def test_crlf_and_lf(self):
        for ending in ("\r\n", "\n", "\r"):
            line = logcat_line(row("1k-records")) + ending
            out = C.extract_record(line, C.MARKER_ROW)
            self.assertEqual(out, row("1k-records"))

    def test_unicode_device(self):
        line = logcat_line(row("1k-records", device="émulateur café"))
        out = C.extract_record(line, C.MARKER_ROW)
        self.assertIn("émulateur café", out)

    def test_no_marker(self):
        self.assertIsNone(C.extract_record("ordinary log line", C.MARKER_ROW))

    def test_split_once(self):
        # A field containing the literal marker text must survive intact.
        extra = "note with BENCHCSV| inside"
        line = logcat_line(row("1k-records", extra='"note with BENCHCSV| inside"'))
        out = C.extract_record(line, C.MARKER_ROW)
        self.assertIn("inside", out)


class TestValidation(unittest.TestCase):
    def validate(self, rows, header=HDR, rev=REV):
        return C.validate_rows(header, rows, expected_revision=rev)

    def test_standard_measurements_valid(self):
        rows = [row("1k-records"), row("10k-records"), row("100k-records"), row("100mb-workspace")]
        valid, errors = self.validate(rows)
        self.assertEqual(len(valid), 4)
        self.assertEqual(errors, [])

    def test_missing_header_still_validates_rows(self):
        valid, errors = self.validate([row("1k-records")], header=None)
        self.assertEqual(len(valid), 1)
        self.assertTrue(any("header" in e for e in errors))

    def test_truncated_row_rejected(self):
        valid, errors = self.validate(["1k-records,3,3"])
        self.assertEqual(len(valid), 0)
        self.assertTrue(any("truncated" in e for e in errors))

    def test_empty_output(self):
        valid, errors = self.validate([], header=None)
        self.assertEqual(len(valid), 0)

    def test_unsupported_schema(self):
        valid, errors = self.validate([row("1k-records")], header="a,b,c")
        self.assertTrue(any("unsupported schema" in e for e in errors))

    def test_incorrect_revision_rejected(self):
        valid, errors = self.validate([row("1k-records", revision="outdated999")])
        self.assertEqual(len(valid), 0)
        self.assertTrue(any("revision mismatch" in e for e in errors))

    def test_literal_local_revision_rejected_in_ci(self):
        valid, errors = self.validate([row("1k-records", revision="local")])
        self.assertEqual(len(valid), 0)
        self.assertTrue(any("local" in e for e in errors))

    def test_identical_duplicates_rejected(self):
        valid, errors = self.validate([row("1k-records"), row("1k-records")])
        self.assertEqual(len(valid), 1)
        self.assertTrue(any("duplicate measurement" in e for e in errors), errors)

    def test_conflicting_duplicates_rejected(self):
        valid, errors = self.validate([row("1k-records", export_ms="597"), row("1k-records", export_ms="999")])
        self.assertEqual(len(valid), 1)
        self.assertTrue(any("conflicting duplicate" in e for e in errors))

    def test_missing_abi_rejected(self):
        valid, errors = self.validate([row("1k-records", abi="")])
        self.assertEqual(len(valid), 0)

    def test_invalid_numerical_field_rejected(self):
        bad = row("1k-records").replace(",597,", ",notanumber,")
        valid, errors = self.validate([bad])
        self.assertEqual(len(valid), 0)
        self.assertTrue(any("invalid numerical" in e for e in errors))


    def test_positive_infinity_measurement_rejected(self):
        bad = row("1k-records").replace(",597,", ",Infinity,", 1)
        valid, errors = self.validate([bad])
        self.assertEqual(len(valid), 0)
        self.assertTrue(any("invalid numerical" in e for e in errors), errors)

    def test_comma_containing_quoted_metadata_preserved(self):
        r = row("1k-records", extra='"constrained, 1536MB ram"')
        valid, errors = self.validate([r])
        self.assertEqual(len(valid), 1)
        self.assertEqual(valid[0][1]["extra"], "constrained, 1536MB ram")


class TestArtifacts(unittest.TestCase):
    def test_csv_and_json_agree(self):
        rows = [row("1k-records"), row("100mb-workspace")]
        valid, errors = C.validate_rows(HDR, rows, expected_revision=REV)
        with tempfile.TemporaryDirectory() as d:
            out_csv = os.path.join(d, "bench.csv")
            out_json = os.path.join(d, "bench.json")
            C.write_artifacts(valid, out_csv, out_json, "standard")
            import csv as csvmod, json as jsonmod
            with open(out_csv, newline="") as fh:
                csvrows = list(csvmod.reader(fh))
            with open(out_json) as fh:
                payload = jsonmod.load(fh)
            self.assertEqual(csvrows[0], C.EXPECTED_HEADER.split(","))
            self.assertEqual(len(csvrows) - 1, len(payload["measurements"]))
            self.assertEqual(csvrows[1][0], payload["measurements"][0]["scenario"])
            self.assertEqual(payload["environment"], "standard")


class TestParseLogcat(unittest.TestCase):
    def test_full_logcat_parse(self):
        text = "\n".join([
            "12-31 17:00:00.000  1234  1234 I some other log",
            logcat_line(HDR, marker=C.MARKER_HDR),
            logcat_line(row("1k-records")),
            logcat_line(row("10k-records")) + "\r",
        ])
        header, rows = C.parse_logcat(text)
        self.assertEqual(header, HDR)
        self.assertEqual(len(rows), 2)
        self.assertTrue(all("records" in r or "1k" in r for r in rows))


def mem_row(scenario, rows, peak_increase, revision=REV):
    estimate = int(rows) * 70
    baseline = 1000000
    peak = baseline + int(peak_increase)
    rec = {
        "scenario": scenario,
        "row_count": rows,
        "backup_bytes": "12345",
        "uncompressed_estimate_bytes": str(estimate),
        "baseline_managed_heap_bytes": str(baseline),
        "peak_managed_heap_bytes": str(peak),
        "peak_managed_heap_increase_bytes": str(peak_increase),
        "post_managed_heap_bytes": str(baseline),
        "managed_heap_retained_bytes": "0",
        "peak_managed_live_heap_bytes": str(baseline + int(peak_increase) // 2),
        "peak_managed_live_heap_increase_bytes": str(int(peak_increase) // 2),
        "baseline_native_heap_bytes": "2000000",
        "peak_native_heap_bytes": "2100000",
        "peak_native_heap_increase_bytes": "100000",
        "post_native_heap_bytes": "2000000",
        "native_heap_retained_bytes": "0",
        "baseline_rss_bytes": "200000000",
        "peak_rss_bytes": "201000000",
        "peak_rss_increase_bytes": "1000000",
        "post_rss_bytes": "200000000",
        "rss_retained_bytes": "0",
        "duration_ms": "100",
        "revision": revision,
        "device": "Android SDK built for x86_64",
        "api": "35",
        "abi": "x86_64",
        "heap_limit_mb": "192",
        "ram_total_mb": "2048",
        "environment": "standard",
        "repetitions": "5",
        "occupancy_sample_count": "10",
        "native_rss_sample_count": "10",
        "gc_samples_requested": "4",
        "gc_samples_confirmed": "4",
        "post_gc_confirmed": "true",
        "measurement_protocol": "pocketforge-memory/v2",
        "warmup_methodology": "prime-export-memory-measured-then-five-duration-only-plus-memory-measured-pairs",
    }
    for metric in C.MEMORY_REPETITION_METRICS:
        for repetition in range(1, 6):
            rec[f"{metric}_run_{repetition}"] = rec[metric]
    out = io.StringIO()
    csv.writer(out).writerow([rec[name] for name in C.EXPECTED_MEMORY_HEADER.split(",")])
    return out.getvalue().strip("\r\n")



def replace_memory_field(raw, field, value):
    parsed = next(csv.reader(io.StringIO(raw)))
    parsed[C.EXPECTED_MEMORY_HEADER.split(",").index(field)] = value
    out = io.StringIO()
    csv.writer(out).writerow(parsed)
    return out.getvalue().strip("\r\n")

def complete_memory_rows():
    return [
        mem_row("streaming-export", "1001", 100000),
        mem_row("streaming-export", "10000", 120000),
        mem_row("streaming-export", "100001", 150000),
        mem_row("buffering-negative-control", "100001", 20000000),
    ]


class TestMemoryValidation(unittest.TestCase):
    def validate_memory(self, rows, header=C.EXPECTED_MEMORY_HEADER, rev=REV):
        return C.validate_memory_rows(header, rows, expected_revision=rev)

    def test_complete_memory_matrix_valid(self):
        valid, errors = self.validate_memory(complete_memory_rows())
        self.assertEqual(len(valid), 4)
        self.assertEqual(errors, [])

    def test_missing_largest_memory_measurement_rejected(self):
        rows = [r for r in complete_memory_rows() if not r.startswith("streaming-export,100001,")]
        valid, errors = self.validate_memory(rows)
        self.assertTrue(any("100001" in e for e in errors))

    def test_negative_control_below_budget_rejected(self):
        rows = complete_memory_rows()
        rows[-1] = mem_row("buffering-negative-control", "100001", 100000)
        valid, errors = self.validate_memory(rows)
        self.assertTrue(any("sensitivity" in e or "negative control" in e for e in errors), errors)

    def test_memory_revision_mismatch_rejected(self):
        rows = complete_memory_rows()
        rows[0] = mem_row("streaming-export", "1001", 100000, revision="stale999")
        valid, errors = self.validate_memory(rows)
        self.assertTrue(any("revision mismatch" in e for e in errors), errors)


    def test_memory_negative_infinity_retention_rejected(self):
        rows = complete_memory_rows()
        rows[0] = replace_memory_field(rows[0], "managed_heap_retained_bytes_run_3", "-Infinity")
        valid, errors = self.validate_memory(rows)
        self.assertTrue(any("invalid numerical" in e or "nonfinite" in e for e in errors), errors)

    def test_memory_positive_infinity_measurement_rejected(self):
        rows = complete_memory_rows()
        rows[0] = replace_memory_field(rows[0], "duration_ms", "Infinity")
        valid, errors = self.validate_memory(rows)
        self.assertTrue(any("invalid numerical" in e or "nonfinite" in e for e in errors), errors)

    def test_memory_peak_below_baseline_rejected(self):
        bad = mem_row("streaming-export", "1001", 100000).split(",")
        bad[5] = "900000"  # peak below baseline while increase claims otherwise
        rows = complete_memory_rows()
        rows[0] = ",".join(bad)
        valid, errors = self.validate_memory(rows)
        self.assertTrue(any("logical memory violation" in e for e in errors), errors)


if __name__ == "__main__":
    unittest.main(verbosity=1)
