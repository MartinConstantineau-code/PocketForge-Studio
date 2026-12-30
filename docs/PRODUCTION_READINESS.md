# Production readiness

## Ready

- Builds reproducibly from a fresh clone (debug); CI green on every PR.
- Encrypted at rest (studio db, preview dbs, vault, backups) with honest labeling.
- Data integrity: verified saves, durable drafts, non-destructive regeneration,
  verified deletion — each with regression tests.
- Offline-first core; cloud strictly optional and explicit.
- Privacy disclosures accurate: backup exclusions, export contents, lab features.

## Not yet ready for store release

1. **Signing and identity**: release keystore setup, applicationId/namespace are still
   template-ish (`com.example`). Decide the real package name before release.
2. **License and privacy policy files** are not in the repo.
3. **Localization coverage** is partial (en/fr-CA infrastructure + key flows done).
4. **Play-store data-safety form** needs a pass matching SECURITY_MODEL.md.
5. **Dependency updates**: 43 lint warnings are mostly outdated dependencies; schedule
   an update pass with the testing matrix green.
6. **Migration path** if any pre-encryption user data ever existed (none should —
   pre-release).

## Suggested pre-release checklist

- [ ] package name + signing
- [ ] license + privacy policy
- [ ] full string extraction pass for localization
- [ ] emulator end-to-end pass on a real device (backup round-trip, model download)
- [ ] dependency update cycle
