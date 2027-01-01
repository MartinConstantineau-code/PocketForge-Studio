# Phase 4.1 Residual Risk Report

**Status:** exact-head corrective CI evidence is attached to PR #7. This report does not declare Phase 4.1 accepted. The PR body is the authoritative final evidence index because a commit cannot embed the hash of a future commit containing that evidence.

## Corrected high-priority risks

| Risk | Corrective evidence | Residual risk |
|---|---|---|
| Backup memory benchmark could hide linear peak-memory growth by measuring only post-GC retention | During-export managed-occupancy, native-heap and RSS peaks are sampled; post-GC retention is separately reported; 1,001/10,000/100,001 rows are mandatory; artifact validation enforces absolute input-independent budgets plus native/RSS scaling guards. | Managed heap remains an occupancy upper bound because GC timing is runtime-dependent. Native heap and RSS are the primary bounded-streaming proof. Emulator evidence is not physical low-end-device evidence. |
| SQLCipher export cursor memory growth | Diagnostics showed the prior long-lived cursor path growing native memory with result-set size. Export now uses 100-row rowid-keyset pagination and a bounded 32 KiB plaintext writer buffer, keeping cursor windows and compression/encryption write churn bounded without weakening the memory budgets. | Tables declared `WITHOUT ROWID`, or unusual tables shadowing every SQLite rowid alias, retain the compatibility scan. Those edge paths need broader fixture coverage. |
| Deliberately buffering implementations could pass a weak streaming test | A 100,001-row negative control intentionally materializes the complete records document before writing. In exact-head CI it produced roughly 21.5-21.8 MiB managed-occupancy growth versus roughly 4.4-4.6 MiB for streaming at 100,001 rows and fails the streaming budget. Collector and downloaded-artifact validation require this sensitivity proof. | Negative control proves detection for the tested regression class, not every possible memory regression. |
| Mid-restoration process death | Host orchestration now force-stops the app at seven restoration lifecycle boundaries, verifies process-ID change, runs production recovery in a new process and checks rollback/activation, journal convergence and retryability. Exact-head emulator CI passes all seven. | Emulator process death is representative but not identical to every OEM power/thermal kill path. |
| Concurrent mutation acknowledgement/reconciliation defects | A 12-scenario two-WebView structural matrix exposed missing delete affected-row acknowledgements, missing zero affected-row acknowledgements and missing-row outcomes incorrectly classified as unknown. Production corrections are implemented and exact-head emulator CI is green. | WebView/main-thread serialization limits true simultaneous JavaScript completion by platform construction. Broader UI-level chaos testing remains outside this matrix. |
| Benchmark artifact substitution or truncation | Standard and constrained artifacts are uploaded, downloaded and independently revalidated for scenario inventory, exact revision, CSV/JSON equivalence, memory rows, negative-control sensitivity and scaling. | Validation is only as strong as the final CI run retaining these steps; evidence must be checked on the exact final SHA. The workflow checks out and binds measurements to the reviewed pull-request head rather than GitHub's ephemeral merge SHA. |

## Open verification limitations that remain acceptance risks

| Area | Honest residual status |
|---|---|
| Legacy binary backup matrix | Core all-byte-values v2→v3 pathway verified; misleading extensions, nested binary proposals, large binaries and mixed multi-entry matrices remain incomplete. |
| Migration backup protection | Production validate-checkpoint-stage-validate-replace sequence implemented; all 11 enumerated regression scenarios are not individually automated. |
| Database identity | Positive and negative schema-identity fixtures exist; the full 15-fixture matrix remains incomplete, although several wrong-key/corrupt/truncated candidates are covered elsewhere. |
| AI persistence | Mutation persistence is covered; the complete 15-step export/delete/restore/reopen AI-modified workflow remains incomplete. |
| Proposal lifecycle | Direct acceptance/rejection assertions exist; binary, colliding and suffixed proposal matrices remain incomplete. |
| Workspace save failure | Genuine I/O failure injection exists; the full newer-revision/navigation/closure/overlap/process-termination matrix remains incomplete. |
| Recovery UI | English/French resource resolution is verified; full production-startup pixel-level verification is not implemented. |
| Constrained memory | CI uses a genuine 1,536MB emulator configuration, but this is still not a physical low-end device. |
| Browser-like/generated runtime behavior | Runtime evidence is Android WebView-specific; no cross-browser or cross-platform durability claim is made. |
| Measurement schema | Schema-v2 plus round-10 outcome evidence exists; the full schema-v3 field list remains incomplete. |

## Acceptance recommendation

Do not accept Phase 4.1 solely because local tests pass. Require the final PR head to have:

1. green `encrypted-storage` emulator CI on the exact final SHA;
2. both standard and constrained benchmark artifacts passing download validation;
3. memory rows for all three required sizes plus the 100,001-row negative control;
4. successful host-orchestrated restoration process-death execution;
5. the expanded instrumented-test inventory discovered without initialization failures or unexplained skips;
6. this residual-risk list reviewed and either accepted explicitly or assigned to further corrective work.
