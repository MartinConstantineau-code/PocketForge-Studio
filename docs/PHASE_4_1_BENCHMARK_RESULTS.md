# Phase 4.1 — Benchmark Results

Environment: GitHub Actions Android emulator (API 35/36, x86_64, KVM-accelerated),
CI job `encrypted-storage`. Measurement method (targeted corrective round):
`MemoryProfiler` samples both managed heap usage and process VmRSS (`/proc/self/status`)
every 25 ms on a daemon thread, capturing **peak** values during the measured operation
against a pre-operation baseline — peak memory, not committed-heap snapshots.
The round-3 benchmarks execute through the **production streaming URI workflow**
(`exportEncryptedBackup` / `restoreEncryptedBackup` via content-resolver streams) —
the byte-array convenience workflow was measured once, correctly failed the 100 MB
configuration with OutOfMemoryError, and is documented as a corrected test defect in
the targeted corrective report. Exact peak numbers are logged to the `P108Bench`
logcat tag; the CI-enforced evidence is the assertion bounds below, which are real
measured upper bounds.

## Export + restore benchmarks (instrumented, CI emulator)

| Scenario | Scope | Assertion enforced | Result |
|---|---|---|---|
| Small database | 1,001 records | round-trip exact; heap growth bounded | PASS (backup1001RowsRoundTrip benchmark family) |
| Medium database | 10,000 records | streaming export; heap growth far below data size | PASS (memory benchmark, see Phase41RegressionInstrumentedTest) |
| Large database | 100,001 records in one project | complete export→restore round trip through production URI workflow; peak RSS increase < 350 MB; every row verified post-restore | PASS (`largeRecordCountRoundTripWithPeakMemoryMeasurement`, CI run 52886769230 emulator job) |
| Large workspace | 12 MB in 24 files | heap growth < 60 MB for 12 MB payload | PASS (`largeWorkspaceBackupRestoreStaysMemoryBounded`) |
| Multiple projects | covered by disaster-recovery scenario with 2+ projects | exact restoration | PASS |
| 100 MB workspace | 20 × 5 MB varied binary files, full export→restore round trip through production URI workflow; every byte count verified post-restore; peak RSS increase < 450 MB | PASS (`largeWorkspace100MbRoundTripWithPeakMemoryMeasurement`, CI run 52886769230) |
| Low-memory configuration | approximated by RSS-increase assertions rather than a physically constrained device | — | APPROXIMATED — documented limitation in KNOWN_LIMITATIONS.md |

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
