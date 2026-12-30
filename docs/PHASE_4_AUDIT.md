# Phase 4 audit — data integrity, recovery and production hardening

Phase 4 addressed eight findings from an independent follow-up code review, including
two release blockers involving potential user data loss.

## The eight findings and their root causes

### Release blocker 1 — editor project isolation
Root cause: `openProject`/`closeProject` left stale editor state behind, asynchronous
loads had no session ownership, and there was no binding between the visible editor
content and the project it belonged to. Rapid navigation or delayed async operations
could show, save or overwrite content belonging to another project.

### Release blocker 2 — backup restoration lost blueprints
Root cause: restoration re-ran `createProject`, which always builds a *fresh* blueprint
and scaffold files. The backed-up `blueprintJson` was never inserted, so the visual
editor showed an empty/incorrect canvas after restore, and scaffold files overwrote
what should have been exactly the backed-up files. Records were never backed up at all.

### Finding 3 — draft durability
Root cause: the ~800 ms debounce could be cancelled by file/project switching before
reaching storage; the draft filename encoding collided (`lib/main.dart` vs
`lib_main.dart` sanitized identically); a failed manual save claimed edits were
preserved without verifying the draft write.

### Finding 4 — persistence failure treated as empty database
Root cause: `loadRecords()` in `forge_persistence.js` caught every failure the same
way and fell back to `records = []`. A transient read failure or malformed JSON was
indistinguishable from an empty database, and the next persist overwrote real data.

### Finding 5 — AI editing integrity
Root cause: structured patches received partial validation while complete HTML
responses bypassed all validation. A truncated or contract-breaking full-document
rewrite could replace a working application.

### Finding 6 — legacy file preservation
Root cause: internal temp files (`.forge-*.part`) were written inside the editable
workspace, which forced name-prefix exclusions in listings, backup and export — and
any user file happening to match was silently excluded. Proposals could be deleted
without establishing generated provenance.

### Finding 7 — deletion verification gaps
Root cause: writes were not blocked for projects pending deletion, so delayed editor
or workspace operations could recreate deleted content; interrupted deletions were
not resumed at startup.

### Finding 8 — retry and duplicate prevention
Root cause: a retry of an uncertain-outcome operation could duplicate records or
flip toggles twice, and a successful retry left the input populated so the same
entry could be submitted again.

## Reproduction instructions

Each regression test is written to fail against the pre-fix behavior:

- RB1: `ExampleInstrumentedTest.editorSessionsAreIsolatedAcrossProjects` — open two
  projects sharing the relative path `lib/main.dart` and switch rapidly.
- RB2: `backupRestorePreservesBlueprintAndFiles` — back up, restore, compare the
  restored blueprint JSON byte-for-byte.
- Finding 4/8: `tools/js_tests/persistence.test.js` — node, 49 checks.
- Finding 5: `IncrementalAiEditorTest` — full rewrite dropping persistence must be rejected.
- Finding 6: `StagedRegenerationTest` — legacy `.forge-` user files in export,
  unknown-provenance proposals archived.
- Migration: `preEncryptionDatabaseMigratesWithDataIntact` — plaintext SQLite upgraded
  with rows intact.

See docs/TEST_MATRIX.md for the full matrix.
