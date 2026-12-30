# Phase 3 baseline reproduction notes

Baseline: `5e6983c` (main after PR #2). Reproduced findings by code inspection against the six audit items; runtime reproductions are covered by the regression tests added in this branch.

## P0-01 — silent data loss during database operations: CONFIRMED
- `OfflineRunnableAppGenerator.kt` `addRecord()` calls `window.ForgeLocal.addRecord(...)` and ignores the returned Long entirely — a `-1` failure is indistinguishable from success, then unconditionally shows `Saved offline` and callers unconditionally clear the form inputs (`input.value = ""` in every submit handler).
- `toggleRecord`/`deleteRecord`/`clearDone` likewise ignore Boolean/Int results and report success regardless.
- The `localStorage` fallback path calls `localStorage.setItem` with no try/catch: quota exhaustion or disabled storage throws after the in-memory copy was already mutated, so the UI shows data that was never persisted.
- `UserSqlEngine.insertAppRecordSync` swallows all exceptions into `-1` with no error classification.

## P0-02 — editor drafts lost: CONFIRMED
- `StudioWorkspaceEditor` file editing state is held in Compose `remember` state only; switching files, navigating tabs or activity recreation discards unsaved edits with no draft persistence.

## P0-03 — regeneration destructiveness: PARTIALLY MITIGATED, DEFECTS REMAIN
- PR #2 writes conflicting alternatives into `proposals/` inside the editable workspace — but a user-owned file or directory already named `proposals/` collides with the reservation, and generator metadata/digests live inside the editable tree. Regeneration is also non-atomic: interrupted runs can leave mixed old/new file sets.

## P0-04 — deletion not verifiable: CONFIRMED
- `ForgeViewModel.deleteProject` removes metadata and best-effort deletes files without verifying each resource (private preview DBs, browser storage, drafts, caches); failure leaves orphans while the UI reports success.

## P1-05 — 9,000-char AI editing restriction: CONFIRMED
- `ForgeViewModel`/`OfflineAiOrchestrator` cap AI-driven edits at 9,000 characters, while built-in templates measure 6.7k–31k chars (budget tracker ~30.9k), making several self-generated apps uneditable by AI.

## P1-06 — preview/export divergence: CONFIRMED
- The Android preview runs the generated HTML/JS runtime; the native Flutter export re-implements behaviour in Dart from the blueprint. Behaviour can diverge; there is no shared behavioural specification or compatibility matrix.
