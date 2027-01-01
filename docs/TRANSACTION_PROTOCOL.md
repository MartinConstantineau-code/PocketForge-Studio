# Transaction Protocol — Strict Validation Contract (round 5)

The generated-app persistence runtime and the native engine communicate through a
strictly validated protocol. Every crossing is validated structurally; nothing is
inferred from presence, shape or positivity.

## Preparation phase

Before any mutation submission, the runtime persists a pending-operation envelope in
encrypted storage. The preparation result must be one of exactly:

| Status | Meaning | Submission? |
|---|---|---|
| `persisted` | envelope durably written | yes |
| `identical` | same envelope already durable | yes |
| `conflict` | same id, different payload | NO — failed as conflict |
| `unknown` | durability uncertain | NO — failed as unconfirmed |
| anything else / missing / malformed | unrecognized | NO — failed as preparation failure |

## Operation acknowledgements

A Boolean `ok` field alone is NEVER sufficient. Per operation:

- **insert**: success requires `ok === true` AND a numeric record `id`.
- **toggle**: success requires `ok === true` AND a string resulting `status`.
- **delete / clear**: success requires `ok === true` AND a numeric `affected` count.
- **rejection**: requires `ok === false` AND a non-empty string error that is not
  `"unknown"` — a rejection without recognized error information is not authoritative
  and must not destroy recovery evidence.
- **protocol versioning**: a `protocolVersion` newer than the runtime understands makes
  the outcome uncertain regardless of other fields.

Anything structurally incomplete, malformed or unrecognized is an UNCERTAIN outcome:
the pending envelope is preserved, evidence is never removed, and reconciliation —
never assumption — decides the final state.

## Outcome lookup and reconciliation

`opOutcome(opId)` must parse to an object with a boolean `committed`. Malformed,
unreadable or missing lookups yield no outcome — and an unreadable lookup must NEVER
trigger automatic resubmission by itself. Reconciliation resubmits only operations
authoritatively known to be uncommitted, with their original operation identity, so
the exactly-once ledger in `_forge_ops` prevents duplication end to end.

## Uncertain-outcome list

Operations whose outcomes cannot be authoritatively determined remain in the pending
list with all evidence intact until reconciliation resolves them. Finalization
(evidence removal) requires positive proof of outcome.
