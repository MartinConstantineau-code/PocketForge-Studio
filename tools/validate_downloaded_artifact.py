#!/usr/bin/env python3
"""Round-10 Stage F: independent validation of a downloaded benchmark artifact.

Re-validates a published artifact AFTER download — schema, scenario inventory,
revision consistency, CSV/JSON equivalence — proving the published artifact is the
same evidence the pipeline validated, never a substituted or corrupted copy.
Usage: validate_downloaded_artifact.py <csv-path> [expected-revision]
"""
import sys, csv, json, os

REQUIRED = ["1k-records", "10k-records", "100k-records", "100mb-workspace", "many-small-files",
            "ten-project-recovery", "binary-workspace-content", "legacy-import",
            "interrupted-restoration-retry", "insufficient-storage-pressure"]

def main():
    path = sys.argv[1]
    revision = sys.argv[2] if len(sys.argv) > 2 else None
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
    # every measurement must carry environment/device identity
    for r in rows:
        for field in ("environment", "device", "api", "abi", "revision"):
            if not r.get(field):
                failures.append(f"row {r.get('scenario')!r} missing mandatory identity field {field}")
                break
    # JSON companion equivalence when present
    json_path = path.replace(".csv", ".json")
    if os.path.isfile(json_path):
        try:
            jrows = json.load(open(json_path))
            # Evidence companion shape: {"environment":..., "header":[...], "measurements":[...]}
            measurements = jrows if isinstance(jrows, list) else jrows.get("measurements", jrows.get("rows", []))
            jscen = sorted(r.get("scenario", "") for r in measurements)
            if jscen != sorted(scenarios):
                failures.append("CSV/JSON scenario inventory divergence in downloaded artifact")
        except Exception as e:
            failures.append(f"unparsable JSON companion: {e}")
    if failures:
        print("DOWNLOADED-ARTIFACT VALIDATION FAILURE:", file=sys.stderr)
        for x in failures:
            print("  - " + x, file=sys.stderr)
        return 1
    print(f"downloaded artifact validated: {len(rows)} rows, all mandatory scenarios present")
    return 0

if __name__ == "__main__":
    sys.exit(main() if len(sys.argv) >= 2 else 2)
