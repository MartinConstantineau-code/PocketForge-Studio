# Backup and recovery

## Encrypted portable backup

Studio tab → "Encrypted backup" → Back up. All active projects (structure, blueprints
and files) are written into a single passphrase-encrypted file (`.pfbk`).

Container format:

```
magic "PFBK1" | saltLen(1) | salt(16) | nonceLen(1) | nonce(12) | AES-256-GCM(zip)
```

- Key derivation: PBKDF2-HMAC-SHA256, 120,000 iterations, random 16-byte salt.
- Encryption: AES-256-GCM, random 12-byte nonce. Wrong passphrases and any corruption
  fail loudly (AEAD tag check) — never partial, never silent.
- The zip contains a `manifest.json` with per-file SHA-256 checksums, validated at
  restore time.
- Nothing inside the container is plaintext. The passphrase is never stored anywhere;
  forgetting it makes the backup unrecoverable.

## What is and is not included

Included: project structure, blueprints, generated and user-authored project files.

Excluded by design: vault secrets, BYOK keys, AI model files, user data records
(the contents of app tables), editor drafts, file history. A backup is portable
structure, not a clone of private data.

## Restore behavior

- Every entry is imported as a **new** project. Existing projects are never overwritten.
- Entries with checksum mismatches are skipped and reported.
- A wrong passphrase produces a clear error, not an empty import.

## Other recovery mechanisms

| What | How |
| --- | --- |
| Undo a file save | Editor → "Restore previous saved version" (per-file history, 20 revisions) |
| Undo a regeneration | Files & Build tab → "Undo last regeneration" (snapshot rollback) |
| Undo an AI edit | One-Tap Undo after any AI refinement |
| Interrupted regeneration | Recovered automatically at next app start via the journal |
| Crashed editor with unsaved work | Draft is recovered automatically with a visible indicator |
