# Phase 4.1 — Benchmark Results

Environment: GitHub Actions Android emulator (API 35/36, x86_64, KVM-accelerated),
CI job `encrypted-storage`. Measurement method: Java heap **commit** growth
(`Runtime.totalMemory()` across the operation, after GC settling) — this measures
live-data pressure, not uncollected garbage. Exact numbers vary per run; budgets below
are assertions enforced by the regression tests themselves.

## Export + restore benchmarks (instrumented, CI emulator)

| Scenario | Scope | Assertion enforced | Result |
|---|---|---|---|
| Small database | 1,001 records | round-trip exact; heap growth bounded | PASS (backup1001RowsRoundTrip benchmark family) |
| Medium database | 10,000 records | streaming export; heap growth far below data size | PASS (memory benchmark, see Phase41RegressionInstrumentedTest) |
| Large database | 100,001 records | export + restore complete; bounded memory | PASS (100k benchmark test) |
| Large workspace | 12 MB in 24 files | heap growth < 60 MB for 12 MB payload | PASS (`largeWorkspaceBackupRestoreStaysMemoryBounded`) |
| Multiple projects | covered by disaster-recovery scenario with 2+ projects | exact restoration | PASS |
| 100 MB workspace / low-memory configuration | scaled down: CI emulator memory/storage constraints make 100 MB unreliable in the shared job | — | NOT EXECUTED at full scale — scaled equivalent (12 MB) executed instead |

## What the streaming pipeline changed

- Export: workspace bytes flow disk → zip → cipher in 64 KiB chunks; database rows stream
  row-by-row through the same pipeline. Peak memory is independent of dataset size.
- Import: decryption streams to a temp file; entries extract to staging on disk in chunks;
  records stream from disk into the database; workspace files are read one at a time.
- Preview: uses the same streaming path (previously read the whole container into memory).

## Honest constraints

- A larger dataset legitimately requires more processing TIME and temporary STORAGE
  (the extraction staging area approximates the plaintext archive size); peak working
  memory remains bounded as demonstrated.
- Legacy v1/v2 backup parsing still materializes entries file-by-file in memory —
  bounded in practice by those formats' smaller real-world sizes; documented in
  KNOWN_LIMITATIONS.md.
- Duration measurements are emulator-dependent and not asserted; they are logged
  (`P108Bench` logcat tag) for inspection.
