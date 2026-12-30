# Project deletion lifecycle

## States

active → pending_deletion → deleting → deleted | deletion_incomplete

## Guarantees

- The project row is only removed after every cleanup step is verified: preview
  database, workspace files, file history, generation state, snapshots, staging
  areas and editor drafts.
- If any step cannot be verified, the project is honestly marked
  `deletion_incomplete` with the failed steps recorded, and cleanup can be retried.
- Writes of any kind are refused for projects pending deletion — delayed editor
  drafts, workspace writes and AI operations cannot recreate deleted content.
- Deletion retries are idempotent: every verification step checks for absence, so
  re-running deletion of a partially cleaned project converges.
- Deletions interrupted by process death resume automatically at startup.
- Deletion is destructive and permanent — the confirmation dialog states this
  plainly. File history archives are part of what gets deleted.
