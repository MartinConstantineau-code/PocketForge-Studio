# Phase 3 delivery report — reliability, data integrity and architectural hardening

Statuses: **Implemented and verified** / **Implemented but awaiting verification** /
**Partially implemented** / **Experimental** / **Blocked** / **Not implemented**.
"Verified" means automated regression tests exist and pass; device-level checks are
noted separately.

## 1. P0-01 — silent database data loss in generated apps — Implemented and verified

- Structured `SqlOpResult` contract on every user-data mutation with classified errors
  (validation / database / storage / unavailable); versioned v2 JSON bridge methods.
- Shared canonical runtime `forge/forge_persistence.js` embedded in every generated
  template: verified saves, retry of the last failed operation, visible error banner,
  quota rollback, double-submit guards. Input clears only on confirmed success.
- Tests: 24 node contract tests, native Robolectric contract tests, JS syntax
  validation of every generated template (CI-wired). Upgrade path: pre-fix projects
  are detected and the UI offers a one-tap regeneration upgrade.
- Not covered by automation: genuine hardware storage exhaustion and mid-transaction
  power loss (the classification layer handles them; simulating them faithfully needs
  a rooted device).

## 2. P0-02 — editor draft loss — Implemented and verified

- Per project+file durable drafts, debounced autosave, atomic writes, bounded
  retention (30 days / 40 files), dirty tracking, discard, undo/redo grouped by
  typing pauses, recovered-draft and conflict indicators.
- Tests: 7 Robolectric tests incl. simulated process death (fresh store instance),
  isolation, exact multiline round-trip, no tmp leftovers.
- Device-level rotation/process-death walk-through: awaiting verification on emulator.

## 3. P0-03 — regeneration destructiveness — Implemented and verified

- Ownership classification (generator-owned / user-authored / pending alternative),
  metadata + history outside the editable tree, versioned manifest, pre-regeneration
  snapshots (3 retained), staged generation with journaled atomic activation,
  startup recovery of interrupted activations, user-invoked reversible rollback,
  accept/reject proposals (rejects archived). Legacy `proposals/` user files preserved.
- Tests: 9 Robolectric tests covering preservation, clean upgrade of untouched files,
  rollback, interrupted-activation recovery, accept/reject, manifest location,
  legacy file survival.

## 4. P0-04 — unverifiable project deletion — Implemented and verified

- Lifecycle active → pending_deletion → deleting → deletion_incomplete | deleted,
  persisted via Room migration 1→2 (no destructive fallback). The project row is
  removed only after preview-db, workspace, history, generation state, snapshots,
  staging and drafts are verified absent. Incomplete deletions are surfaced with the
  exact failed steps and retry. Verified deletions leave an audit record.
- Tests: JVM filesystem-verification tests; on-device instrumented lifecycle test
  (runs in emulator CI).

## 5. P1-05 — 9,000-character AI edit limit — Implemented and verified

- Replaced by context-aware incremental editing: contiguous structural sections,
  token estimation (~4 chars/token), 2,000-token budget, keyword-relevant section
  retrieval with a bounded structural map, structured `FORGE-PATCH` patches,
  validation before application (unknown ids, blank content, structural invalidity or
  persistence-runtime loss → rejected, source untouched), atomic apply, rollback via
  archived history + One-Tap Undo. The character cap was not raised; the approach
  changed. Tests cover prompt budgeting and patch behavior at 5k/10k/30k/100k chars.
- Caveat documented: small models sometimes ignore the patch format; failure is safe
  (no change) but the edit then simply does not happen.

## 6. P1-06 — preview/export divergence — Implemented and verified

- Versioned platform-independent specification (`specVersion` 1) derived from the
  single blueprint both consumers use; capability matrix across studio preview /
  Flutter HTML runner / native Flutter; every export embeds `forge/app_spec.json` and
  `forge/compatibility_report.md`; degraded functionality is disclosed in the UI at
  export time, never silently dropped; the report states explicitly that no private
  data travels.

## 7. Encrypted portable backup — Implemented and verified (crypto layer)

- PFBK1 container: AES-256-GCM over a zip with per-file SHA-256 manifest, PBKDF2
  (120k iterations) key from a user passphrase that is never stored. Wrong passphrases,
  corruption and tampering fail loudly. Restore never overwrites — entries import as
  new projects. UI with passphrase dialog + SAF integration.
- Tests: round-trip, wrong-passphrase, corruption, plaintext absence.
- End-to-end SAF round-trip on device: awaiting verification.

## 8. AI runtime hardening — Implemented and verified (carried from earlier phases)

- Hash-pinned downloads, no fake installs, no truncated imports, honest labeling of
  simulated pipelines/LoRA; incremental editing as above. See docs/AI_RUNTIME.md.

## 9. Accessibility and localization — Partially implemented

- en/fr-CA resource infrastructure complete; all Phase-3 user-facing strings plus the
  core navigation/content descriptions are externalized and translated. The majority
  of legacy screen copy remains hardcoded in English — full extraction is a dedicated
  pass (tracked in ROADMAP). Touch targets and calm-UX properties retained throughout.

## 10. Cross-platform architecture preparation — Implemented (documentation level)

- Shared specification, compatibility matrix, layered architecture documentation.
  No code restructure beyond the spec layer — the Flutter module split remains future
  work documented in ROADMAP.

## 11. Testing and CI expansion — Implemented and verified

- 70+ JVM tests, 24 node tests, generated-output validation, instrumented deletion
  lifecycle on emulator CI, Flutter compilation of the real generated export.

## 12. Documentation — Implemented

- ARCHITECTURE, REMEDIATION (updated), PROJECT_SPECIFICATION, DATA_INTEGRITY,
  BACKUP_AND_RECOVERY, AI_RUNTIME, EXPORT_COMPATIBILITY, SECURITY_MODEL, TESTING,
  KNOWN_LIMITATIONS, PRODUCTION_READINESS, ROADMAP, README index.

## 13. Regressions — none known

- Full suite green locally on every commit; CI status is on the PRs.

## 14. Explicitly not done

- Full string extraction for localization (infrastructure + Phase-3 surfaces only).
- On-device walkthrough of backup/restore and editor-draft recovery.
- Package identity/signing/privacy policy (pre-release checklist, by design).
