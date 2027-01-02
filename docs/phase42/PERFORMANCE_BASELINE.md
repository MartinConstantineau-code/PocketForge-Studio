# Android performance baseline — Phase 4.2A

Machine-readable baseline and pre-registered thresholds: `performance/baseline-android.json`.

## Device class and method

- Emulator class: Android API 35, x86_64, Linux host.
- Startup emulator configuration: 480x800 screen, 240 dpi, 2,560 MiB RAM (the effective API 35 x86_64 emulator floor), 4 cores, API 35 x86_64. Encrypted-storage standard evidence uses an explicit 2048 MiB API 35 x86_64 emulator configuration (validated in the 1800–4096 MB host-visible tolerance range); constrained evidence uses a separate explicit 1536 MiB emulator (validated in the 1400–1700 MB host-visible range). Baseline and candidate are always measured in the same job/environment, separated by an equivalent cold controlled-emulator restart so neither inherits JIT, page-cache or process warm state from the other.
- Build: unsigned debug APK.
- Startup: install, perform one unrecorded priming launch, force-stop, then record only genuine `TotalTime` process-cold starts with `adb shell am start -W`; median and worst across exactly five repetitions. `WaitTime` is never substituted when API 35 reports `LaunchState UNKNOWN`. Startup wall-clock time is compared against the accepted baseline measured before and after the candidate in the same job because shared CI host speed can vary substantially even with a fixed emulator class and can drift over minutes; the pre-registered numerical guardrails are 110% median and 120% worst ratios to the bracketed before/after midpoint baseline. Absolute startup timing values remain published reference measurements, not environment-independent implementation-cost gates. Package size and post-launch PSS retain absolute pre-registered ceilings in addition to same-job ratio checks.
- Memory: `dumpsys meminfo` total PSS after launch.
- Package: byte size and SHA-256 of the exact APK.
- Streaming backup memory: one unrecorded instrumented initialization export, then exactly five repetitions per required row count. The initialization export primes the production exporter and the sampler/GC interaction so first-use runtime or instrumentation initialization is not misattributed to export memory; it is never counted as one of the five measurements. Each repetition pairs one complete duration-only export (no memory sampler) with one complete memory-measured export. The initialization run is part of the canonical measurement matrix and matches the accepted-baseline measurement context. Aggregate evidence is the median repetition; every individual repetition is also published and worst-repetition gates are enforced. Export duration is timed without memory-sampler overhead. Managed occupancy is sampled continuously and independently of GC waits; a separately labelled managed-live sample is recorded only when a requested garbage collection is confirmed to have completed. Native heap and total RSS are sampled independently at one-millisecond intervals because shorter transient native peaks must not depend on scheduler luck. Sampler threads are initialized before the baseline and remain active through post-measurement capture so instrumentation memory is neither attributed to export peaks nor mistaken for negative retention; post-GC retention remains mandatory corroborating evidence. Before each measured operation, benchmark instrumentation explicitly quiesces kernel writeback from prior arrangement or verification I/O, and failure of that quiesce is a test failure; this isolates the measured production operation without excluding any application work. Process-native cleanup from prior repetitions is likewise allowed to settle before the baseline of each of the independent repetitions so asynchronous cleaner or finalizer work is not misattributed to the next operation.
- Full backup/restore workflow baselines: the accepted Phase 4.1 production baseline at merge SHA `4b2c1125e3acce79b852e1a332aebf6195fe8dd4` is re-measured with the same three-complete-cycle v2 protocol before the candidate executes. Every successful workflow row must contain three finite export and restore repetition timings whose aggregate values are exactly the repetition medians. The same filesystem-writeback quiesce applies to workflow export and restore timing measurements so cache flushing from workload creation, deletion, verification or the preceding operation is not misattributed to the measured operation; process-native cleanup is also settled before the baseline of each of the independent repetitions. A committed measurement-only instrumentation overlay is applied to a disposable worktree of the accepted baseline; the production baseline code is otherwise unchanged. Baseline and candidate artifacts are independently validated after download and compared machine-readably in both standard and constrained emulator environments. Because the accepted baseline is an environmental control rather than a candidate acceptance target, its measurement overlay runs with candidate-only memory-budget assertions explicitly disabled while all correctness, schema, repetition, revision, environment and artifact-validation gates remain enforced; candidate runs always use the default strict enforcement.


## Accepted-baseline revalidation protocol

The accepted Phase 4.1 baseline is not compared from stale v1 artifacts. CI performs this ordered protocol on each emulator environment:

1. fetch the exact accepted merge commit `4b2c1125e3acce79b852e1a332aebf6195fe8dd4` into a disposable worktree;
2. verify the SHA-256 of `tools/benchmarking/phase41-measurement-v2-backport.patch` before use;
3. apply that patch only to the disposable baseline worktree. It changes benchmark instrumentation and memory sampling, not production backup behavior;
4. execute the canonical controlled measurement matrix pinned in `tools/performance_matrix_filter.sh`: all ten full backup/restore workflow benchmarks, all three required streaming-memory sizes, the deliberately buffering negative control and the short transient-allocation negative control, using the baseline SHA as evidence revision;
5. clear instrumentation output state, then execute the candidate at the exact reviewed head with the same canonical matrix, in the same order, on the same emulator job and controlled configuration. In the standard job this comparison matrix runs immediately after baseline and before the long full regression suite so unrelated tests cannot change the measurement context. The full regression suite still runs afterward and remains mandatory Phase 4.1 preservation evidence;
6. independently validate both published artifact sets after download, including exact revisions, schema, environment metadata, repetitions, finite values, majority-confirmed GC/sample accounting, CSV/JSON equivalence and host-adb environment metadata recorded independently of the application process. The full-suite candidate artifact and the controlled comparison artifact have separate host-driver metadata files;
7. emit revision-bound `phase41-baseline-candidate-comparison` artifacts with per-metric backup/memory deltas and ratios, plus a same-job startup comparison artifact.

The overlay digest is pinned in `tools/revalidate_phase41_baseline.sh`; a mismatch is a hard failure. `tools/test_performance_matrix_consistency.py` rejects divergence from the canonical matrix or use of full-suite evidence as the comparison input. Standard and constrained artifacts are validated under their own RAM/environment contracts. Constrained numerical thresholds must be explicitly registered before constrained comparison is treated as successful; absence of those thresholds is a failure, not an implicit pass.

## CI enforcement

`flutter-android-smoke` now measures the assembled production debug APK inside the emulator job and validates it with:

```bash
python3 tools/check_performance_regression.py build/phase42-performance-current.json \
  --startup-only --expected-revision "$HEAD_SHA"
```

The encrypted-storage job validates downloaded workflow benchmark artifacts with:

```bash
python3 tools/check_workflow_performance_regression.py \
  downloaded-benchmark-artifact/benchmark-results.csv \
  downloaded-benchmark-artifact/benchmark-results-memory.csv \
  --expected-revision "$HEAD_SHA" --environment standard
```

The validators reject stale, missing, malformed, mismatched, nonfinite or nonnumeric evidence. Successful workflow rows without all three genuine repetition timings, or whose aggregate timing is not the repetition median, are rejected before publication and again after download. They validate the exact 40-character reviewed head SHA, measurement schema version, controlled device/API/ABI/RAM/heap metadata, build configuration, required repetition count, APK digest, monotonic median/worst relationships and agreement with independently host-recorded driver metadata. Streaming-memory regression evidence must contain exactly five repetitions for every duration, peak and retention metric; the aggregate fields must equal the repetition medians. The pre-registered median thresholds remain enforced, and additional worst-repetition and environmental-variance thresholds are enforced without weakening those medians. The initial bootstrap values are no longer acceptance authority: `performance/baseline-android.json` has been re-registered from controlled same-job accepted-baseline evidence before final candidate comparison. Negative-control tests prove stale evidence, malformed evidence, threshold regressions, missing repetitions, aggregate/repetition mismatches, worst-repetition regressions, excessive worst-to-median dispersion, same-job startup median/worst ratio regressions and nonfinite values are rejected.


## Registration procedure for new capabilities and hosts

Before a candidate implementation is compared, the owning milestone must register the measurement in the milestone acceptance document and, where machine validation applies, in the machine-readable baseline artifact. Registration must happen before the comparison and must include:

1. metric name, unit, workload, exact input/data class and correctness requirement;
2. host or device class, OS/API/ABI/browser, memory, storage and build configuration;
3. repetition count, aggregation rule, median regression limit, worst-repetition limit and maximum tolerated environmental variance;
4. hard failure conditions independent of averages, including corruption, data loss, deadlock, missing evidence, incorrect revision or inability to cancel;
5. artifact schema version, required companion metadata and whether failure blocks the capability or the entire milestone;
6. the isolated exploratory baseline source when no accepted baseline exists, frozen before a separate candidate implementation is tested.

Threshold changes require recorded justification and explicit founder approval before comparison. Correctness, security, privacy and data-integrity failures cannot be traded away.

For the corrective 4.2A baseline itself, `tools/register_controlled_performance_thresholds.py` is the only registration mechanism. It accepts accepted-baseline artifacts only, validates their exact baseline revision and controlled environment metadata, registers all three streaming-memory rows and all ten workflow scenarios for both standard and constrained environments, and explicitly rejects candidate revisions or uncontrolled startup evidence. Candidate measurements are never inputs. Its positive and negative controls are `tools/test_register_controlled_performance_thresholds.py`.

The final corrective registration used controlled accepted-baseline evidence from CI run `53173683336`. Duration and native-heap median/worst gates use the architecture's 110%/120% accepted-baseline guardrails. Managed occupancy, confirmed-live occupancy, RSS increase and signed/near-zero retention use the pre-existing non-waivable absolute streaming budgets rather than treating GC timing or resident-page noise as precise implementation regressions. Environmental variance is enforced as a worst-to-median dispersion limit on stable duration/native-heap and workflow timing signals; volatile GC/RSS occupancy remains hard-bounded and is reported exactly rather than converted into a ratio that would falsely penalize a faster implementation with unchanged first-run initialization cost. Hosted-runner wall-clock speed is not stable enough for cross-job absolute timing comparisons, so workflow timing repetitions are first normalized by the accepted baseline re-measured in the same controlled emulator job and metric; the unchanged pre-registered numerical median, worst and duration-dispersion thresholds are then applied to those normalized values. The normalization is symmetric and never clamped, so fast hosts make the gate stricter while slow hosts do not inflate millisecond units. Native-heap byte dispersion, memory sizes and retention are never normalized. This preserves the registered acceptance thresholds while preventing shared-host speed variation alone from masquerading as either a candidate regression or improvement. This is a metric-specific registration required by the architecture, not a loosening of any hard streaming, correctness, security or data-integrity bound.

## Mandatory-versus-optional performance gate matrix

| Gate | 4.2A classification | Evidence rule |
|---|---|---|
| exact revision/device/build/schema validation | mandatory now | stale, malformed, missing or mismatched evidence fails CI |
| accepted Android startup/package/PSS baseline | mandatory now | baseline and candidate measured in the same controlled emulator job on every exact head; timing uses pre-registered same-job ratio guardrails while package/PSS retain absolute ceilings |
| accepted streaming backup memory/duration baseline | mandatory now | five repetitions, median consistency, median and worst thresholds in standard controlled environment |
| existing backup/restore workflow baseline | mandatory now | exact-head workflow evidence passes registered thresholds in standard and constrained environments after baseline-only registration; timing repetitions are normalized only against the same-job accepted-baseline control before applying those unchanged thresholds |
| buffering negative control | mandatory now | must remain detectably outside streaming memory behavior |
| Android physical-constrained/reference devices | mandatory before user-ready mobile claims, deferred after 4.2A | emulator evidence is never relabeled physical-device evidence |
| new host/capability budgets | mandatory before the candidate comparison in that later milestone | registered using the procedure above; not retroactively tuned |
| additional exploratory measurements | optional | may inform design but cannot substitute for mandatory gates |

## Versioned evidence schema

Startup evidence uses `pocketforge.android.performance/v2` with schema version 2. Workflow evidence uses the CSV/JSON schema enforced by `tools/validate_downloaded_artifact.py`, including exact revision, environment, device metadata, repetition fields and validation status. Schema additions must be additive or given a new schema version; consumers must reject unsupported or malformed versions rather than guessing.

## Interpretation rule

Startup timing and RSS on an emulator are host-, emulator-state- and memory-pressure-sensitive. Historical exact-head Phase 4.1 workflow artifacts showed materially different single-run RSS and managed-occupancy values even when code did not change; single-run comparisons were therefore not reliable regression evidence. The corrective methodology uses repeated measurements and median/worst statistics rather than silently widening thresholds. RSS still includes transient resident and reclaimable pages, so it is corroborating evidence rather than a precise live-object measurement; native heap and post-GC retention must be evaluated with it. Therefore:

1. comparisons must use the registered emulator configuration, API, architecture, host state and measurement procedure; startup and workflow timing use the same-job accepted baseline because absolute wall-clock speed is host-dependent, while memory-size and retention budgets remain absolute;
2. artifact size/hash and memory must be reported beside timing;
3. a timing failure requires investigation, not silent threshold adjustment;
4. physical-device acceptance remains a later requirement and is not claimed here.

The established guardrail ratios are preserved where the measured signal is stable enough to represent implementation cost: no more than 10% median regression or 20% worst-repetition regression unless a stricter metric-specific limit applies. Hard streaming memory/retention budgets were not loosened. Absolute v1 timing/occupancy numbers are not falsely carried forward as if they measured the same v2 signal. Instead, the accepted baseline is re-measured under the identical v2 protocol and the guardrails are applied to that revalidated baseline. This is a measurement correction, not permission for implementation regression. Worst-repetition limits are additional, not replacements. When repeated evidence exposed fixed transient-memory churn in the platform PBKDF2 provider, the corrective change now uses a narrow allocation-stable standard PBKDF2-HMAC-SHA256 block construction over the platform HMAC primitive rather than loosening limits or carrying a broad cryptographic dependency; independently generated ASCII and Unicode backup-container fixtures plus historical-platform cross-decryption tests verify compatibility. When repeated candidate evidence later exposed serialization/cursor-copy allocation churn in the streaming row writer, the corrective change serialized supported rows in bounded 50-row SQLite JSON1 pages, streamed those UTF-8 fragments directly, retained exact typed fallback for BLOB/non-finite batches and added typed-value/escape plus page-boundary regression coverage rather than weakening memory gates. Follow-up allocation counting showed that the public SQLCipher cursor API still requires one managed copy of each serialized plaintext page. The final implementation therefore removes avoidable per-chunk ciphertext allocation with a reusable AES-GCM output buffer and deliberately bounds bulk row serialization to 16 MiB/s of plaintext as a memory-over-maximum-throughput export design; this production behavior is not test detection and does not change any acceptance threshold. If CI exposes a systematic environment mismatch, the required correction is to match the registered environment, improve the implementation or document the blocker honestly, not to loosen the acceptance limits. The original single-run Phase 4.1 artifacts are retained as historical provenance only; v2 acceptance uses the revalidated identical-protocol baseline rather than treating those older values as directly comparable.

Historical accepted-baseline artifacts are reference measurements, not candidate acceptance artifacts. Their structural provenance, exact revision, repetitions, schema and environmental consistency are strictly validated so a genuine legacy defect remains visible in comparison evidence. Hard per-run streaming budgets nevertheless remain mandatory for candidate artifacts and candidate instrumented execution; the reference-baseline distinction cannot be used to excuse candidate regressions.
