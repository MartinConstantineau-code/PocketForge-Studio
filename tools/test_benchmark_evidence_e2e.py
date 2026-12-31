#!/usr/bin/env python3
"""Round-8 P1-04: end-to-end collector+validator regression tests.
Every invalid case must produce a failing exit status from the actual shell validator."""
import os
import subprocess
import sys
import tempfile
import unittest

HDR = ("scenario,export_peak_heap_mb,export_peak_rss_mb,export_ms,restore_peak_heap_mb,"
       "restore_peak_rss_mb,restore_ms,revision,device,api,abi,heap_limit_mb,extra")
SCENARIOS = ["1k-records", "10k-records", "100k-records", "100mb-workspace",
             "many-small-files", "ten-project-recovery", "binary-workspace-content"]
REV = "abc123def456"


def row(sc, revision=REV, extra=""):
    return f"{sc},3,3,597,3,3,938,{revision},emu64,35,arm64-v8a,512,{extra}"


def csv_text(rows, header=HDR):
    return header + "\n" + "\n".join(rows) + "\n"


def validate(path, expected_revision=REV, min_scenarios=7):
    env = dict(os.environ)
    if expected_revision is not None:
        env["EXPECTED_REVISION"] = expected_revision
    elif "EXPECTED_REVISION" in env:
        del env["EXPECTED_REVISION"]
    return subprocess.run(
        ["bash", "tools/validate_benchmark_csv.sh", path, str(min_scenarios)],
        capture_output=True, text=True, env=env, cwd=repo_root()
    )


def repo_root():
    return os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def write(tmp, content, name="bench.csv"):
    p = os.path.join(tmp, name)
    with open(p, "w", newline="") as fh:
        fh.write(content)
    return p


class TestValidatorEndToEnd(unittest.TestCase):
    def test_valid_exact_revision_passes(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc) for sc in SCENARIOS]))
            r = validate(p)
            self.assertEqual(r.returncode, 0, r.stderr)

    def test_local_revision_fails_in_ci(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc, revision="local") for sc in SCENARIOS]))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_incorrect_sha_fails(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc, revision="wrongsha999") for sc in SCENARIOS]))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_mixed_revisions_fail(self):
        with tempfile.TemporaryDirectory() as d:
            rows = [row(sc) for sc in SCENARIOS]
            rows[2] = row("100k-records", revision="stale000")
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_conflicting_duplicate_scenarios_fail(self):
        with tempfile.TemporaryDirectory() as d:
            rows = [row(sc) for sc in SCENARIOS] + [row("1k-records", extra="dup")]
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_truncated_csv_fails(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc) for sc in SCENARIOS])[:200])
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_quoted_comma_metadata_valid(self):
        with tempfile.TemporaryDirectory() as d:
            rows = [row(sc, extra='"constrained, 1536MB"') for sc in SCENARIOS]
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertEqual(r.returncode, 0, r.stderr)

    def test_crlf_input(self):
        with tempfile.TemporaryDirectory() as d:
            content = csv_text([row(sc) for sc in SCENARIOS]).replace("\n", "\r\n")
            p = write(d, content)
            r = validate(p)
            # csv module handles CRLF; validation must not fail on line endings
            self.assertEqual(r.returncode, 0, r.stderr)

    def test_missing_scenario_fails(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc) for sc in SCENARIOS[:5]]))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_interpolation_placeholder_fails(self):
        with tempfile.TemporaryDirectory() as d:
            rows = [row(sc, extra="backupBytes=${backupFile.length()}") for sc in SCENARIOS]
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_invalid_numeric_fails(self):
        with tempfile.TemporaryDirectory() as d:
            rows = [row(sc) for sc in SCENARIOS]
            rows[0] = rows[0].replace(",597,", ",notanum,")
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_missing_revision_fails(self):
        with tempfile.TemporaryDirectory() as d:
            rows = [row(sc).replace(",abc123def456,", ",,") for sc in SCENARIOS]
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)


class TestCollectorUnits(unittest.TestCase):
    def test_collector_rejects_local_in_ci(self):
        sys.path.insert(0, os.path.join(repo_root(), "tools"))
        import collect_benchmark_evidence as C
        valid, errors = C.validate_rows(
            C.EXPECTED_HEADER, [row("1k-records", revision="local")], expected_revision=REV
        )
        self.assertEqual(len(valid), 0)


if __name__ == "__main__":
    unittest.main(verbosity=1)
