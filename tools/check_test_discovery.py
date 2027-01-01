#!/usr/bin/env python3
"""Round-10 Stage A: permanent test-discovery protection.

Parses instrumented test-result XML and FAILS when any of these hold:
  - a test class suffered an initialization error (InvalidTestClassError et al.)
  - a test class reported zero executed test methods
  - the total discovered test count fell below the committed baseline inventory
  - any test was skipped without a recorded reason

Usage: check_test_discovery.py <results-dir> <baseline-file>
The baseline file is a committed inventory (one "ClassName.methodName" per line);
it may only shrink through a reviewed commit — CI failing on shrinkage is the point.
"""
import sys, os, glob, xml.etree.ElementTree as ET

def main():
    results_dir, baseline_file = sys.argv[1], sys.argv[2]
    xmls = glob.glob(os.path.join(results_dir, "**", "*.xml"), recursive=True)
    xmls = [x for x in xmls if "TEST-" in os.path.basename(x)]
    if not xmls:
        print("TEST-DISCOVERY FAILURE: no instrumented result XML found in " + results_dir, file=sys.stderr)
        return 2
    discovered = []
    failures = []
    for x in xmls:
        try:
            tree = ET.parse(x)
        except Exception as e:
            failures.append(f"unparsable result XML {x}: {e}")
            continue
        root = tree.getroot()
        classname = root.get("classname") or os.path.basename(x).replace("TEST-", "").replace(".xml", "")
        ntests = int(root.get("tests", "0"))
        if ntests == 0:
            failures.append(f"class {classname} executed ZERO test methods — initialization failure suspected")
        for tc in root.iter("testcase"):
            name = tc.get("classname", classname) + "." + tc.get("name", "?")
            discovered.append(name)
            for err in tc.iter("error"):
                text = (err.get("message") or "") + (err.text or "")
                if "InvalidTestClassError" in text or "initializationError" in tc.get("classname", ""):
                    failures.append(f"test-class initialization failure in {name}: {text[:160]}")
            for sk in tc.iter("skipped"):
                reason = sk.get("message") or ""
                if not reason.strip():
                    failures.append(f"unjustified skip (no recorded reason): {name}")
    baseline = set()
    if os.path.isfile(baseline_file):
        baseline = {l.strip() for l in open(baseline_file) if l.strip() and not l.startswith("#")}
    missing = sorted(baseline - set(discovered))
    if missing:
        failures.append(
            f"test-inventory reduction: {len(missing)} baseline test(s) not discovered: " + "; ".join(missing[:10])
        )
    print(f"test discovery: {len(discovered)} tests discovered, baseline {len(baseline)}")
    if failures:
        print("TEST-DISCOVERY FAILURE:", file=sys.stderr)
        for f in failures[:20]:
            print("  - " + f, file=sys.stderr)
        return 1
    return 0

if __name__ == "__main__":
    sys.exit(main() if len(sys.argv) == 3 else (print("usage: check_test_discovery.py <results-dir> <baseline>", file=sys.stderr), 2)[1])
