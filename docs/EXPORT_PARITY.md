# Export parity — what works where

## The three runtime surfaces

| Capability | Android HTML runtime | Exported Flutter app | Exported HTML runner |
|---|---|---|---|
| Record insert | yes (verified, structured results) | yes (sqflite) | yes (localStorage) |
| Record toggle/update | yes | yes | yes |
| Record delete / clear completed | yes | yes | yes |
| Persistence across restarts | yes (encrypted SQLite) | yes (sqflite file) | yes (localStorage) |
| Multiple table bindings | yes (per-project isolated) | yes | yes |
| Save failure honesty | explicit states + retry banner | exceptions surface | same runtime as Android |
| AI chat inside exported app | no (routing stub only) | no (routing stub only) | no |

## Verification evidence

- The generated sqflite persistence layer is executed against real SQLite in CI via
  `sqflite_common_ffi`: insert, query, update, delete, clearCompleted, restart
  persistence, multi-table isolation and error surfacing
  (`tools/flutter_tests/persistence_test.dart`).
- The HTML runtime contract is verified by 49 node regression tests
  (`tools/js_tests/persistence.test.js`).
- Generated Flutter projects are compiled and analyzed in CI on every change.

## Honest limitations

- The exported Flutter persistence layer is plain (unencrypted) SQLite — the encrypted
  SQLCipher store is a ForgeLocal-studio feature, not part of the export.
- The `MultiModelRouter` in exports is a routing configuration stub: no neural
  inference runtime is bundled.
- PostgreSQL compatibility is a SQLite-backed dialect adapter, not real PostgreSQL.
