# Operation Recovery Contract

Phase 4.1 targeted corrective round — the durable operation lifecycle spanning the
JavaScript runtime, the Android bridge and native persistence (P0-03).

## Operation states

| State | Meaning |
|---|---|
| Created | User initiated the mutation; identity assigned |
| Durably pending | Envelope persisted in encrypted storage before submission |
| Submitted | Handed to the native bridge |
| Committed | Mutation + outcome recorded atomically in `_forge_ops` |
| Acknowledged | Structured result reached the runtime; envelope finalized |
| Reconciliation required | Acknowledgement lost or runtime destroyed before finalization |
| Failed before commit | Structured negative result — envelope finalized, safe to retry as new |
| Explicit conflict | Operation id reused with different payload — rejected loudly |

## Guarantees

1. **Before submission**, the runtime persists the envelope `(opId, kind, table,
   payload)` into `_forge_pending` inside the project's encrypted database.
2. **A structured response** (ok true OR false) is a definite outcome: the envelope
   is finalized. Only a thrown bridge exception is uncertain.
3. **Uncertainty is honest**: the user sees "We could not confirm whether your
   changes were saved. Your operation is pending verification." — never a false
   "not saved" when the mutation may have committed.
4. **On recreation** (WebView, activity or process), the runtime lists outstanding
   envelopes and reconciles: committed operations finalize without re-executing;
   uncommitted operations resubmit with their ORIGINAL identity, where exactly-once
   replay protection (`_forge_ops` atomically recorded outcomes) prevents duplicates.
5. **Retention safety**: the 10,000-operation replay-ledger pruning NEVER removes
   an outcome referenced by an outstanding pending envelope. After retention expiry
   for finalized operations, replay protection ends — documented boundary.
6. **Intentional duplicates stay possible**: two user submissions get distinct
   operation identities; content equality is never treated as proof of duplication.

## Legacy compatibility

- Pre-v2 fingerprint rows in `_forge_ops` compare under the legacy delimiter format.
- Pre-v3 bridges (no operation ids) report `uncertaintyPossible: true` and heuristic
  dedup requiring reconciliation — exactly-once is never claimed for them.
- Runtimes without the pending-op bridge methods degrade to v3 exactly-once without
  cross-recreation recovery (`capabilities.durableOperationRecovery` reports this).

## Evidence

- `tools/js_tests/persistence.test.js` — the audit's exact reproduced sequence
  (commit → ack lost → recreation → no duplicate) plus pre-commit failure retry,
  never-committed resubmission and intentional-duplicate cases: 86/86 pass.
- `WebViewBridgeInstrumentedTest.pendingOperationReconcilesAcrossWebViewRecreationWithoutDuplication`
  — two genuinely independent Android WebView instances against real encrypted storage.
- `Phase41TargetedCorrectiveInstrumentedTest` — engine-recreation reconciliation,
  retention preservation.
