# Phase 4 test matrix

| Finding | Test | Where | Type |
|---|---|---|---|
| RB1 editor isolation | editorSessionsAreIsolatedAcrossProjects | instrumented | emulator CI |
| RB1 | legitimateEmptyFilesRemainSupported | instrumented | emulator CI |
| RB1/drafts | collision-resistant names, legacy migration, ownership, interrupted write | EditorDraftStoreTest | unit |
| RB2 restore | backupRestorePreservesBlueprintAndFiles | instrumented | emulator CI |
| RB2 | wrongPassphraseNeverProducesPartialRestore | instrumented | emulator CI |
| RB2 | checksum/missing-file/tamper/duplicate-name cases | PortableBackupTest | unit |
| Drafts | type+switch flush, save-failure honesty | ForgeViewModel logic + draft tests | unit/emulator |
| Persistence states | malformed JSON, throwing getter, no-overwrite, blocked mutations, explicit reset, recovery | persistence.test.js (node, 49 checks) | CI node |
| Retry dedupe | uncertain-outcome add, toggle no-double-flip, remove retry, input clearing | persistence.test.js + PersistenceContractTest | CI node/unit |
| AI integrity | valid patch/rewrite accepted; persistence-dropping rewrite/patch rejected; duplicate ids; truncation; storage rebinding | IncrementalAiEditorTest | unit |
| Legacy files | legacy .forge- export inclusion, orphan relocation, unknown-provenance archival, repeated regen cycles | StagedRegenerationTest | unit |
| Deletion | verified lifecycle, idempotent retry, resume | VerifiedDeletionTest | unit |
| Migration | plaintext → encrypted with rows intact, backup preserved, idempotent | preEncryptionDatabaseMigratesWithDataIntact | instrumented |
| Flutter parity | sqflite CRUD/restart/multi-table/error surfacing | persistence_test.dart (ffi) | CI flutter |
| Encryption | headers unreadable, per-project isolation | encrypted-storage suite | emulator CI |

Skipped tests are never represented as successful: the emulator suite runs on a real
Android 15 emulator in CI; the flutter ffi tests run on the CI host.
