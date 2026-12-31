# Workspace Ownership and Proposal Model

Phase 4.1 targeted corrective round (P1-06).

## Ownership classes

| Class | Meaning | Regeneration behavior |
|---|---|---|
| GENERATED | Written by the generation pipeline, unmodified | May be updated in place |
| GENERATED_MODIFIED | Generated, then hand-edited | Never overwritten — alternatives become proposals |
| USER_AUTHORED | Written by the user | Never overwritten |
| LEGACY_UNKNOWN | Origin unknowable (pre-ownership files, backup-restored) | Never overwritten, never displaced, never deleted |
| PENDING_PROPOSAL | A generated alternative awaiting review | May be replaced by a newer proposal |

Unknown defaults to preservation in every path.

## Proposal intent model

Every generated proposal durably records its **intended destination** independently
of its storage filename in `generated/<project>/proposal-intents.json`:

- Primary storage: `proposals/<original-path>`.
- When that location is occupied by unknown or user content, the proposal is written
  to a non-colliding suffixed location `proposals/<original-path>.generated-N` —
  the occupant is never archived-and-overwritten.
- **Acceptance** resolves the destination from the intent metadata first, then the
  `.generated-N` naming convention — an accepted proposal always lands at its
  original intended path, never at a filename containing the collision suffix.
  The replaced live file is archived first; nothing is silently lost.
- **Rejection** archives the proposal (never deletes content outright) and never
  touches unrelated files.
- Backup-restored proposals are recreated with provenance stamps and classified
  LEGACY_UNKNOWN, since their true origin is unknowable.

## Binary content

Workspace files are arbitrary user bytes. Backup streams them byte-exact;
restoration uses a byte-exact channel with chunked verification. Text transcoding
is never applied to workspace content in the backup pipeline.
