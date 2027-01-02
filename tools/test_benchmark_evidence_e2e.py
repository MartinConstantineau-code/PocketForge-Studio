#!/usr/bin/env python3
"""Round-8 P1-04: end-to-end collector+validator regression tests.
Every invalid case must produce a failing exit status from the actual shell validator."""
import os
import subprocess
import sys
import tempfile
import unittest

HDR = "scenario,export_baseline_heap_bytes,export_peak_heap_bytes,export_heap_increase_bytes,export_baseline_rss_bytes,export_peak_rss_bytes,export_rss_increase_bytes,export_ms,export_ms_run_1,export_ms_run_2,export_ms_run_3,restore_baseline_heap_bytes,restore_peak_heap_bytes,restore_heap_increase_bytes,restore_baseline_rss_bytes,restore_peak_rss_bytes,restore_rss_increase_bytes,restore_ms,restore_ms_run_1,restore_ms_run_2,restore_ms_run_3,backup_bytes,record_count,revision,device,api,abi,heap_limit_mb,environment,expected_outcome,actual_outcome,extra"
SCENARIOS = ["1k-records", "10k-records", "100k-records", "100mb-workspace",
             "many-small-files", "ten-project-recovery", "binary-workspace-content",
             "legacy-import", "interrupted-restoration-retry", "insufficient-storage-pressure"]
REV = "c" * 40


def row(sc, revision=REV, extra=""):
    return (f"{sc},1000,2000,1000,5000,6000,1000,597,597,597,597,1000,2000,1000,5000,6000,1000,938,938,938,938,"
            f"12345,1000,{revision},Android SDK built for x86_64,35,x86_64,192,standard,pass,pass,{extra}")



def csv_text(rows, header=HDR):
    return header + "\n" + "\n".join(rows) + "\n"


def validate(path, expected_revision=REV, min_scenarios=7, expected_environment="standard"):
    env = dict(os.environ)
    if expected_revision is not None:
        env["EXPECTED_REVISION"] = expected_revision
    elif "EXPECTED_REVISION" in env:
        del env["EXPECTED_REVISION"]
    if expected_environment is not None:
        env["EXPECTED_ENVIRONMENT"] = expected_environment
    elif "EXPECTED_ENVIRONMENT" in env:
        del env["EXPECTED_ENVIRONMENT"]
    return subprocess.run(
        ["bash", "tools/validate_benchmark_csv.sh", path, str(min_scenarios)],
        capture_output=True, text=True, env=env, cwd=repo_root()
    )


def repo_root():
    return os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def write(tmp, content, name="bench.csv", with_json=True):
    p = os.path.join(tmp, name)
    with open(p, "w", newline="") as fh:
        fh.write(content)
    if with_json:
        import csv as csvmod, io as io_mod, json as json_mod
        rows = list(csvmod.DictReader(io_mod.StringIO(content)))
        payload = {"environment": "standard",
                   "header": HDR.split(","),
                   "measurements": rows}
        with open(p.rsplit(".csv", 1)[0] + ".json", "w") as jf:
            json_mod.dump(payload, jf)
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

    def test_missing_expected_revision_env_fails(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc) for sc in SCENARIOS]))
            r = validate(p, expected_revision=None)
            self.assertNotEqual(r.returncode, 0, "missing EXPECTED_REVISION must fail")

    def test_empty_expected_revision_fails(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc) for sc in SCENARIOS]))
            r = validate(p, expected_revision="")
            self.assertNotEqual(r.returncode, 0, "empty EXPECTED_REVISION must fail")

    def test_substituted_scenario_fails(self):
        with tempfile.TemporaryDirectory() as d:
            rows = [row(sc) for sc in SCENARIOS]
            rows[0] = row("unrelated-substitute")
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0, "substituted scenario must fail mandatory inventory")

    def test_missing_scenario_fails(self):
        with tempfile.TemporaryDirectory() as d:
            rows = [row(sc) for sc in SCENARIOS[:-1]]
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)

    def test_missing_json_companion_fails(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc) for sc in SCENARIOS]), with_json=False)
            r = validate(p)
            self.assertNotEqual(r.returncode, 0, "missing JSON companion must fail equivalence")

    def test_csv_json_disagreement_fails(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc) for sc in SCENARIOS]))
            import json as json_mod
            jp = p.rsplit(".csv", 1)[0] + ".json"
            with open(jp) as jf:
                payload = json_mod.load(jf)
            payload["measurements"][0]["export_ms"] = "99999"  # disagree with CSV
            with open(jp, "w") as jf:
                json_mod.dump(payload, jf)
            r = validate(p)
            self.assertNotEqual(r.returncode, 0, "CSV/JSON numerical disagreement must fail")

    def test_csv_json_missing_measurement_fails(self):
        with tempfile.TemporaryDirectory() as d:
            p = write(d, csv_text([row(sc) for sc in SCENARIOS]))
            import json as json_mod
            jp = p.rsplit(".csv", 1)[0] + ".json"
            with open(jp) as jf:
                payload = json_mod.load(jf)
            payload["measurements"] = payload["measurements"][:-1]  # drop one
            with open(jp, "w") as jf:
                json_mod.dump(payload, jf)
            r = validate(p)
            self.assertNotEqual(r.returncode, 0, "CSV/JSON inventory disagreement must fail")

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
            rows = [row(sc).replace(",cccccccccccccccccccccccccccccccccccccccc,", ",,") for sc in SCENARIOS]
            p = write(d, csv_text(rows))
            r = validate(p)
            self.assertNotEqual(r.returncode, 0)


class TestRound10NegativeSuite(unittest.TestCase):
    """Round-10 P1-07: permanent full-pipeline negative cases. Every case must fail
    with a nonzero exit status — the pipeline may never produce a passing artifact
    from invalid evidence."""

    def validate_rows(self, rows):
        sys.path.insert(0, os.path.join(repo_root(), "tools"))
        import collect_benchmark_evidence as C
        return C.validate_rows(C.EXPECTED_HEADER, rows, expected_revision=REV)

    def test_malformed_row_wrong_column_count_rejected(self):
        valid, errors = self.validate_rows([row("1k-records") + ",extra-garbage-column"])
        self.assertEqual(len(valid), 0)
        self.assertTrue(any("malformed" in e or "column" in e.lower() for e in errors), errors)

    def test_peak_below_baseline_rejected(self):
        r = row("1k-records")
        # heap: baseline 597, peak must be >= baseline — corrupt peak to below baseline
        parts = r.split(",")
        # columns: scenario,exp_base_heap,exp_peak_heap,... — indices 1,2
        parts[2] = str(int(parts[1]) - 100)
        valid, errors = self.validate_rows([",".join(parts)])
        self.assertEqual(len(valid), 0)
        self.assertTrue(errors, "logical-relationship violation must produce errors")

    def test_negative_duration_rejected(self):
        parts = row("1k-records").split(",")
        parts[7] = "-5"  # export_ms negative
        valid, errors = self.validate_rows([",".join(parts)])
        self.assertEqual(len(valid), 0)

    def test_empty_scenario_name_rejected(self):
        parts = row("1k-records").split(",")
        parts[0] = ""
        valid, errors = self.validate_rows([",".join(parts)])
        self.assertEqual(len(valid), 0)

    def test_outcome_values_constrained(self):
        parts = row("1k-records").split(",")
        # actual_outcome must be pass/interrupted/failure:* — arbitrary text rejected
        parts[-2] = "definitely-passed-trust-me"
        valid, errors = self.validate_rows([",".join(parts)])
        # if validator constrains outcomes this must fail; otherwise document the gap
        if len(valid) != 0:
            self.fail("validator accepted arbitrary actual_outcome — round-10 P1-05 requires constrained outcome vocabulary")

    def test_nan_measurement_rejected(self):
        parts = row("1k-records").split(",")
        parts[1] = "NaN"
        valid, errors = self.validate_rows([",".join(parts)])
        self.assertEqual(len(valid), 0)

    def test_empty_required_measurement_rejected(self):
        parts = row("1k-records").split(",")
        parts[1] = ""
        valid, errors = self.validate_rows([",".join(parts)])
        self.assertEqual(len(valid), 0)

    def test_duplicate_identical_rows_rejected_loudly(self):
        r = row("1k-records")
        valid, errors = self.validate_rows([r, r])
        self.assertTrue(any("duplicate measurement" in e for e in errors), errors)
        self.assertTrue(len(valid) <= 1)

    def test_conflicting_duplicate_fatal(self):
        r1 = row("1k-records")
        parts = r1.split(",")
        parts[7] = str(int(parts[7]) + 500)  # conflicting export_ms for same scenario
        for index in (8, 9, 10):
            parts[index] = str(int(parts[index]) + 500)  # keep the substituted row internally consistent
        valid, errors = self.validate_rows([r1, ",".join(parts)])
        self.assertTrue(any("conflicting" in e for e in errors), errors)

    def test_identical_duplicate_memory_rows_rejected_loudly(self):
        sys.path.insert(0, os.path.join(repo_root(), "tools"))
        import collect_benchmark_evidence as C
        names = C.EXPECTED_MEMORY_HEADER.split(",")
        rec = {name: "100" for name in names}
        rec.update({
            "scenario": "streaming-export",
            "row_count": "1001",
            "revision": REV,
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
        })
        raw = ",".join(rec[name] for name in names)
        valid, errors = C.validate_memory_rows(C.EXPECTED_MEMORY_HEADER, [raw, raw], expected_revision=REV, expected_environment="standard")
        self.assertTrue(any("duplicate memory measurement" in e for e in errors), errors)

    def test_revision_mismatch_fatal(self):
        valid, errors = self.validate_rows([row("1k-records", revision="deadbeefdeadbeef")])
        self.assertEqual(len(valid), 0)
        self.assertTrue(any("revision" in e for e in errors), errors)


class TestRound11ReproducedFailures(unittest.TestCase):
    """Round-11: the four independently reproduced evidence-validation escapes —
    every one must now fail through the complete production evidence pipeline."""

    def full_pipeline(self, rows, environment="standard", json_measurements=None):
        """CSV + JSON companion through validate_benchmark_csv.sh exactly as CI invokes it."""
        d = tempfile.mkdtemp()
        p = write(d, csv_text(rows))
        if json_measurements is not None:
            import json as json_mod
            with open(p.rsplit(".csv", 1)[0] + ".json", "w") as jf:
                json_mod.dump({"environment": "standard", "header": HDR.split(","),
                               "measurements": json_measurements}, jf)
        return validate(p, expected_environment=environment)

    def test_expected_success_with_actual_failure_rejected(self):
        rows = [row(sc) for sc in SCENARIOS]
        # expected pass, actual failure:AssertionError — reproduced escape #1
        parts = rows[0].split(",")
        parts[-2] = "failure:AssertionError"
        rows[0] = ",".join(parts)
        r = self.full_pipeline(rows)
        self.assertNotEqual(r.returncode, 0, "expected-success/actual-failure must be rejected")

    def test_standard_measurement_as_constrained_rejected(self):
        rows = [row(sc) for sc in SCENARIOS]  # tagged 'standard'
        r = self.full_pipeline(rows, environment="constrained")
        self.assertNotEqual(r.returncode, 0, "standard measurements in constrained evidence must be rejected")

    def test_malformed_measurement_alongside_valid_rejected(self):
        rows = [row(sc) for sc in SCENARIOS]
        rows.append("1k-records,notenoughcolumns")  # malformed — wrong width
        r = self.full_pipeline(rows)
        self.assertNotEqual(r.returncode, 0, "a malformed measurement alongside valid records must be fatal")

    def test_identical_duplicate_json_measurement_rejected(self):
        rows = [row(sc) for sc in SCENARIOS]
        import csv as csvmod, io as io_mod
        measurements = list(csvmod.DictReader(io_mod.StringIO(csv_text(rows))))
        measurements.append(dict(measurements[0]))  # identical duplicate
        r = self.full_pipeline(rows, json_measurements=measurements)
        self.assertNotEqual(r.returncode, 0, "duplicate JSON measurement must be rejected before indexing")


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
