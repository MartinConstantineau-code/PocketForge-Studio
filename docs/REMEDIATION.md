# Upgrade, recovery and verification

**Historical pre-Phase-4.1 upgrade runbook.** Baseline commit
`d356202be6254f60634bd173f53a53b32daac42f`. Portions of this document are superseded:
portable encrypted backups, automatic encrypted-database migration and restoration
lifecycle handling are now covered by the Phase 4.1 implementation and evidence. Use
`docs/KNOWN_LIMITATIONS.md`, `docs/PHASE_4_1_RESIDUAL_RISK_REPORT.md`,
`docs/BACKUP_FORMAT_V3.md` and the current corrective reports as authoritative for present
capabilities. This file is retained for upgrade-runbook context, not as the current
capability matrix.

## Existing installations

- Keep the original device, app data and signing identity. Test upgrades on a copy. Export important sources first and separately preserve records through the existing workbench. The project ZIP excludes database contents, vault values, models, training data and local history.
- Old shared table records remain in Data. A name cannot reliably identify an owner, so there is no automatic copy into a project. Browser storage associated with the former shared origin is not attached to any new preview. Project deletion now removes the project's private database, files and history. Shared legacy tables remain.
- Cloud and device-transfer backups are excluded. The Keystore-backed database key is device-bound. If that key is unavailable, startup reports a storage problem and preserves files. This release provides no portable recovery key. Never clear app storage as a recovery step.
- The studio uses encrypted databases. Source files, model files, history and exported ZIPs are ordinary files. Keep exported copies in trusted storage. Browser storage and the Flutter example's sqflite database do not inherit studio database encryption.
- Model imports move into the runtime directory. Previously registered imports are reconciled when possible. Reimport from the original if its file was missing. The digest of a user file records its identity, without establishing its origin.

## Editing and export

Use Regenerate after editing the canvas. Each generated file is compared with the last generated digest. An edited or unknown file keeps its contents. The generated alternative appears under the reserved proposals/ directory. Copy reviewed changes into the original in the editor. Proposals are excluded from export. Review conflicts before exporting, especially on the first upgrade. Manual saves keep up to 20 prior versions per file. The source editor supports restore and redo. This is per-file recovery. An interrupted multi-file operation can require another regeneration.

The root Flutter project renders the canvas with native Flutter widgets. Tables have stable encoded identifiers. Old exported app databases require explicit migration before replacing an existing installed export. The project-level blueprint is included under forge/. The separate html_runner/ package embeds the exact saved HTML as an asset. It targets mobile WebViews and omits the studio bridge. Features that need the bridge require a browser fallback. No arbitrary HTML-to-native-Dart conversion occurs. Refer to FORGE-EXPORT.txt for packaging. Review any generated JavaScript before use.

The optional two-model path runs only for new projects. Select an installed architect and coder, then enable the option in AI Brain. The first stage saves its draft before review. The second stage can replace a complete draft of up to 9,000 characters. Device memory and context size may limit review. Saving a provider key leaves generation off. Cloud edits require separate approval. Type prompts for fully offline input.

## Verification

1. Run `python3 tools/check_source.py`. This checks XML, backup policy, source contracts and an independent SQLite exercise. It does not execute Kotlin.
2. Use JDK 21 and Android SDK 37. Run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin`. Capture the Room schema generated under app/schemas and check it in after review before a schema change.
3. Run `./gradlew :app:connectedDebugAndroidTest` on a disposable emulator. CI also exports a fixture from Robolectric and builds both Android Flutter targets. iOS remains a separate device check.
4. On an upgrade fixture, edit HTML and Dart, change the canvas, generate twice, restart, restore and redo. Confirm no edited files change silently. Check that the ZIP contains the current HTML and excludes history and proposals. Interrupt an export and verify failure reporting.
5. Create two projects with the same labels, save different entries, and verify reads, edits, deletes and browser storage stay separate. Confirm notes remain private and legacy records remain in Data.
6. Test provider consent, speech cancellation and airplane mode. Interrupt a large import. Test two local models, cancellation, fallback, low storage and process restart. Compare one generated tracker on Android and iOS, including repeated table updates and long multilingual labels. Exercise TalkBack and large text.

## Deferred work

The studio remains Android-only. A portable studio, native on-device compilation, model-weight training, production post-quantum or proof-based authentication, full French localization, a portable encrypted data backup, automatic legacy record migration, and indexed neural retrieval remain separate engineering work. The cryptography lab remains educational. The generated model router is a placeholder. No dependency advisory or release-signing certification is implied.
