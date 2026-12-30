# Security model

## Encryption at rest

| Data | Protection |
| --- | --- |
| Studio database (projects, blueprints, pipelines, vault metadata, RAG index) | SQLCipher (AES-256), passphrase wrapped by an AndroidKeyStore AES-256-GCM key |
| Per-project preview databases (`preview_<id>.db`) | SQLCipher with the same Keystore-wrapped passphrase |
| RAG document chunks | Encrypted before indexing; previews are truncated, not full content |
| Vault secrets / BYOK API keys | AES-256-GCM via AndroidKeyStore, per-value nonces |
| Workspace files, drafts, backups | Workspace and drafts rely on Android app-private storage sandboxing; portable backups are passphrase-encrypted (AES-256-GCM) containers |

## Key management

- The database passphrase is random, generated on first launch, wrapped with a
  Keystore key that never leaves the device hardware/TEE, and the wrapped blob is
  stored in private storage.
- Backup passphrases are user-chosen, never stored, and wiped from memory after use.

## Network access

- Offline-first: all core features work with no network. `INTERNET` permission exists
  for model downloads (explicit user action, hash-verified) and optional BYOK cloud AI
  (explicitly authorized per configuration).
- Generated apps run in a locked-down WebView: network, file and content access are
  blocked. The only bridge is the scoped `ForgeLocal` persistence contract.

## Generated-app bridge hardening

- Per-project, per-table scoped database access; SQL is never executed from JS —
  only structured insert/toggle/delete/clear operations on the app's own table.
- Structured v2 result contract: saves are verified and failures are visible.

## Backup exfiltration protection

- Auto Backup rules exclude databases, keystores and secrets.
- Generation state, history and snapshots live in `noBackupFilesDir`.

## Experimental features (honest labeling)

The post-quantum / zero-knowledge lab features are educational experiments — custom,
small-parameter, non-standard constructions. They are labeled "(Lab)" in the UI and
must not be relied on for real confidentiality. Real confidentiality comes from the
Keystore-backed AES/SQLCipher layer above.
