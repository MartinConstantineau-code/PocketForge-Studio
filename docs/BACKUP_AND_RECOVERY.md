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

## Complete-mode record fidelity (format v2, Phase 4.1)

Complete backups are **lossless**: full table schemas (columns, types, keys, defaults,
indexes), original row identifiers, exact typed values (NULL vs empty, unicode, blobs)
and every row regardless of count — streaming with bounded memory, snapshotted
consistently in one transaction. A read failure aborts the backup loudly; a failed
query never becomes an apparently valid empty backup. Restoration verifies the row
inventory exactly and rolls back completely on any mismatch. See BACKUP_FORMAT_V2.md.

Backups written by older versions (v1) still restore, honestly labeled: they carried
rows only, without schemas or original ids, so identifiers and creation dates cannot
be recovered for those.

## Restore guarantees

- You preview exactly what a backup contains before committing.
- The restored project reproduces the backed-up blueprint, files and (in complete
  mode) records — verified by re-reading after writing.
- Any checksum mismatch or missing file refuses the whole import.
- Any failure mid-restore rolls back completely: no partially restored project ever
  appears as a successful import.
- The restoration lifecycle is journaled durably: if the app is killed mid-restore,
  the next launch finishes the rollback before anything is shown.
- Restoring never overwrites existing projects; duplicates get distinct names.

## Database migration (pre-encryption installs)

Installations from before database encryption are migrated automatically and
recoverably on first launch: the plaintext original is preserved as a backup file,
the encrypted replacement is validated table-by-table before activation, and an
interrupted migration resumes safely on the next launch. If the migration cannot
complete, the original database is untouched and the error says exactly where it is.

## Streaming pipeline (final corrective round)

Backup export and restore are bounded-memory end to end: workspace files stream
disk→archive in 64 KiB chunks, records stream row-by-row, containers decrypt to staging
rather than memory, entries extract to disk, and restoration streams records from disk.
Extraction staging is temporary working storage — released after every restore/preview
and swept when interrupted. Temporary storage consumption approximates the plaintext
archive size during import; peak working memory stays bounded.
