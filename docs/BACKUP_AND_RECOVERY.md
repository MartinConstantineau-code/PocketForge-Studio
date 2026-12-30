# Backup and recovery

## What a portable backup is

A single passphrase-protected file (`.pfbk`) containing project structure — blueprint,
files, metadata — and optionally application records (complete mode). Encryption is
AES-256-GCM with a key derived from your passphrase. Wrong passphrases and corruption
fail loudly; no partial data is ever produced.

## What is deliberately NOT included

- Vault secrets, API keys and provider credentials — never exported.
- AI model files (multi-GB; re-downloadable).
- Records typed into apps are only included in complete mode, never in the default
  structure-only backup.

## Restore guarantees

- You preview exactly what a backup contains before committing.
- The restored project reproduces the backed-up blueprint, files and (in complete
  mode) records — verified by re-reading after writing.
- Any checksum mismatch or missing file refuses the whole import.
- Any failure mid-restore rolls back completely: no partially restored project ever
  appears as a successful import.
- Restoring never overwrites existing projects; duplicates get distinct names.

## Database migration (pre-encryption installs)

Installations from before database encryption are migrated automatically and
recoverably on first launch: the plaintext original is preserved as a backup file,
the encrypted replacement is validated table-by-table before activation, and an
interrupted migration resumes safely on the next launch. If the migration cannot
complete, the original database is untouched and the error says exactly where it is.
