# Phase 4.1 Failure Injection Matrix

Every injected failure point and its verified outcome. Tests live in
`Phase41RegressionInstrumentedTest`, `Phase41FinalCorrectiveInstrumentedTest`,
`Phase41TargetedCorrectiveInstrumentedTest` and `WebViewBridgeInstrumentedTest`.

## Restoration lifecycle (journal + cleanup ledger)

| Injection point | Verified outcome |
|---|---|
| before_project_insert | No project visible; no rollback needed |
| after_project_insert | Row rolled back; nothing visible; ledger converges |
| midway_workspace_restoration | Partial files removed; restart converges cleanup |
| midway_database_restoration | Partial db deleted incl. sidecars; converges |
| after_activation | Project STAYS (correctly) — cleanup warning surfaced, never silent |
| during_rollback | Cleanup interrupted mid-rollback; repeated restarts converge |
| cleanup workspace / preview_db / drafts / db_row / journal | Each category independently retried until verified gone |

## Editor persistence

| Injection | Verified outcome |
|---|---|
| Draft write failure during project closure | Navigation aborts; content/dirty/ownership preserved; retry persists |
| Draft write failure during project switch | Both editors preserved; switch aborted |
| Draft write failure during file switch | Outgoing file content preserved |
| Ordinary debounced write failure | Surfaced; content preserved; retry recovers |
| Repeated failures then successful retry | Failure state clears; draft durably persisted |
| Rapid typing then immediate navigation | Latest keystrokes survive in durable draft |

## Operation recovery

| Injection | Verified outcome |
|---|---|
| Ack loss after commit (JS+native) | Honest "pending verification"; recreation reconciles; no duplicate |
| Failure before commit | Safe retry; exactly one record |
| Process death before commit | Envelope resubmitted with original identity |
| Retention pruning with outstanding envelope | Recovery evidence never pruned |

## Migration

| Injection | Verified outcome |
|---|---|
| Marker write failure | Explicit evidence-pending state; startup evidence repair |
| Plaintext deletion failure | Marker survives; cleanup retried; no resurrection |
| Termination during cleanup | Interrupted state distinguishable from intentional deletion |
