#!/usr/bin/env python3
"""Round-7 F-05: permanent collector regression tests using representative
production log fixtures. Run in CI preflight before any emulator job."""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import collect_benchmark_evidence as C

HDR = C.EXPECTED_HEADER
REV = "abc123def456"


def row(scenario, revision=REV, device="sdk_gphone64_arm64", abi="arm64-v8a",
        extra="", export_ms="597", restore_ms="938"):
    return (f"{scenario},1000,2000,1000,5000,6000,1000,{export_ms},1000,2000,1000,5000,6000,1000,{restore_ms},"
            f"12345,1000,{revision},{device},35,{abi},512,standard,pass,pass,{extra}")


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

    def test_identical_duplicates_deduped(self):
        valid, errors = self.validate([row("1k-records"), row("1k-records")])
        self.assertEqual(len(valid), 1)
        self.assertEqual(errors, [])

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
    # Managed baseline 1,000,000 and peak baseline+increase; native/RSS values small
    # but logically consistent. Uncompressed estimate 70 bytes/row as in the benchmark.
    estimate = int(rows) * 70
    baseline = 1000000
    peak = baseline + int(peak_increase)
    duration_runs = ",".join(["100"] * 5)
    heap_runs = ",".join([str(peak_increase)] * 5)
    rss_runs = ",".join(["1000000"] * 5)
    return (f"{scenario},{rows},12345,{estimate},{baseline},{peak},{peak_increase},{baseline},0,"
            f"2000000,2100000,100000,2000000,0,"
            f"200000000,201000000,1000000,200000000,0,100,"
            f"{revision},emu64,35,x86_64,512,standard,5,{duration_runs},{heap_runs},{rss_runs}")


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

    def test_memory_peak_below_baseline_rejected(self):
        bad = mem_row("streaming-export", "1001", 100000).split(",")
        bad[5] = "900000"  # peak below baseline while increase claims otherwise
        rows = complete_memory_rows()
        rows[0] = ",".join(bad)
        valid, errors = self.validate_memory(rows)
        self.assertTrue(any("logical memory violation" in e for e in errors), errors)


if __name__ == "__main__":
    unittest.main(verbosity=1)
