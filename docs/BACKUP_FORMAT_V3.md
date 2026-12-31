# Backup Format v3

The current production format. v1/v2 backups remain readable (legacy parse path).

## Container

PBKDF2-HMAC-SHA256 passphrase-derived key, AES-256-GCM streaming encryption.
Layout: salt ‖ nonce ‖ ciphertext‖tag. Decryption streams in 64 KiB chunks —
the plaintext is never fully resident.

## Archive structure (ZIP inside the cipher stream)

```
manifest.json                     — written LAST: version, capabilities, entries
project_<i>/meta/project.json     — required: name, description, blueprint, targetStack
project_<i>/workspace/<path>      — workspace files, byte-exact, streamed
project_<i>/db/records.json       — exact rows, streamed row-by-row (format-2 json)
project_<i>/db/inventory.json     — table inventory for post-restore verification
```

Typed categories eliminate identity collisions: a user file named `records.json`,
`manifest.json`, `project.json` or a `records/` directory can never be mistaken
for internal payload — categories and canonical paths are distinct by construction.

## Manifest validation

Every item declares `category`, `archivePath`, `sha256`, `length`, `required`.
Parse verifies: required entries present, no duplicate archive paths, checksums
streamed in chunks, lengths exact, metadata present for every project, declared
project count matches. Any violation is a checksum error — visible, never silent.

## Records format (unchanged from v2)

`{"format":2,"tables":[{name,ddl,indexes,columns,rowCount,rows:[...]}]}` —
exact schemas, original ids, typed values (null distinct from empty string,
blobs base64), no row cap. Streaming write and read; memory independent of
record count.

## Memory bounds

- Export: rows stream database→zip→cipher→file; workspace files copy in 64 KiB chunks.
- Parse: decrypted zip streams to a temp file; entries extract to a staging dir;
  only small metadata materializes.
- Legacy v1/v2: file-by-file materialization with a documented 16 MiB per-entry cap.
- Staging cleanup: `pf-extract-*` and `pf-restore*.zip` swept after one hour,
  never while an operation is active.
