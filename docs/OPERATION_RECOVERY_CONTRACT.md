# Operation Recovery Contract

The durability contract every generated-app mutation follows. Round 4 hardened this
contract so that the recovery mechanism itself survives its own failures.

## Operation identity

- Operation IDs carry 128 bits of randomness plus per-runtime entropy; two runtimes
  in the same millisecond cannot collide.
- An operation ID is bound to exactly one intent. Reusing an ID with a different
  payload is an explicit conflict — never silently coalesced, never overwritten.
- Fingerprints use versioned length-prefixed serialization: delimiter collisions
  (`A|B`+`C` vs `A`+`B|C`) cannot alias distinct operations.

## The durable-pending gate (round 4)

Before any mutation is submitted, its recovery envelope must be persisted in
encrypted storage. The native store returns a structured outcome:

| outcome | meaning | runtime behaviour |
|---|---|---|
| `persisted` | envelope verifiably written | proceed with submission |
| `identical` | same operation already persisted (retry after ambiguous write) | proceed with submission |
| `conflict` | a DIFFERENT operation holds this identity | do not submit; surface conflict; nothing changed |
| `failed` | write verifiably absent | do not submit; honest failure, input preserved, retry offered |
| `unavailable` | persistence layer missing | do not submit |
| `unknown` | write acknowledgement itself lost | do not submit; retry resolves through original identity |

A mutation is NEVER submitted without positive confirmation of recovery evidence.
The store never blind-replaces an existing envelope; exceptions are classified by
re-reading state, and unclassifiable exceptions propagate rather than guess.

## Acknowledgement outcome model (round 4)

Every bridge response is structurally validated. Only well-formed responses
(object with boolean `ok`) are definite:

- definite success → finalize envelope, report saved
- definite rejection → finalize envelope, report rejection with reason
- null / empty / malformed / missing-fields / exception / timeout → UNKNOWN:
  the envelope SURVIVES, the user is told the operation is pending verification,
  and reconciliation settles it. Unknown is never converted to "not saved".

Outcome lookups distinguish three cases: committed / verifiably absent /
lookup-failed. A failed lookup rethrows — absent evidence is never fabricated.

## Reconciliation

On runtime creation (including after process death — see PROCESS_DEATH_RECOVERY.md):
envelopes with committed outcomes finalize without re-execution; envelopes with
verifiably absent outcomes resubmit with their ORIGINAL identity (exactly-once is
guaranteed by the atomic operation log, which survives process death in the same
encrypted database); envelopes whose evidence is unavailable are preserved for the
next pass — never treated as confirmed failures.

## Retention

Envelopes are retained until finalized; finalized operations live in the atomic
operation log for replay protection. Cleanup never removes unfinalized envelopes.
