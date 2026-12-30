# Complete Backup Format v2 — Lossless Records

## Why v2 exists

Backup format v1 stored application records as rows-only JSON arrays exported through
the preview read path, which was capped at 200 rows and carried no schema, no original
identifiers and no value typing. A project with 201+ records was silently truncated;
restoration renumbered every row. The Phase 4.1 audit confirmed both defects.

## What v2 guarantees

A Complete Backup never silently omits or modifies supported user data, whether the
project contains 1 or 100,001 rows:

- **Schemas preserved exactly**: table DDL, columns, types, primary keys, foreign keys,
  unique constraints, defaults, indexes and `sqlite_sequence` values round-trip.
- **Exact values**: original ids, NULL vs empty string, unicode/emoji, blobs and custom
  fields are preserved byte-for-byte. Numbers keep their SQLite storage class
  (INTEGER vs REAL).
- **No truncation**: rows stream through a paginated cursor with periodic flush;
  memory stays bounded regardless of row count.
- **Consistent snapshot**: the export reads inside a single SQLite transaction, so a
  backup never captures a half-written mutation.
- **Validated inventory**: every backup carries `record_inventory.json` declaring
  per-table row counts; restoration verifies the restored counts match exactly.
- **Explicit failure**: any read failure aborts the whole backup with an error.
  An unsuccessful database query never becomes an apparently valid empty backup.

## Layout inside the encrypted container

```
manifest.json            backupVersion: 2, capabilities: exact_rows, schema_preservation,
                         original_ids, typed_values
<entry>/files/...        workspace files (including proposals/ internal files)
<entry>/records.json     streamed exact dump: per table { ddl, indexes, columns, rows }
<entry>/record_inventory.json   [{ table, rowCount }]
```

## Restoration

- v2 backups restore through a dedicated typed pipeline: tables are recreated from
  their original DDL, rows re-inserted with exact typed binding, indexes recreated,
  then the inventory is verified. Any mismatch rolls the project back completely —
  an incomplete project is never presented as a successful restoration.
- Internal proposal files (`proposals/`) restore through a dedicated channel that
  recreates both the candidate file and its provenance stamp, keeping workspace
  ownership consistent (P1-12).
- v1 legacy backups still restore on a best-effort basis and are honestly labeled:
  original identifiers and creation dates cannot be recovered because the legacy
  format never stored them. They are never silently treated as complete backups.

## Durability of the restoration lifecycle

Every restore records its state transitions in a durable journal before mutating
anything. A restore interrupted mid-flight (process death, crash) is detected on the
next startup and rolled back completely: the partial project never appears in the
project list.
