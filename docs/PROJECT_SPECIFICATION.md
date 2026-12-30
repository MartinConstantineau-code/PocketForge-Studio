# Project specification format

Projects carry a **blueprint** (editing-time model, stored in the project row) and
every export embeds the derived **application specification** (`forge/app_spec.json`).

## specVersion 1

```json
{
  "specVersion": 1,
  "generator": "PocketForge Studio",
  "app": { "title": "...", "subtitle": "...", "accentTheme": "...", "projectId": 1 },
  "targetPlatforms": ["Android", "iOS (Flutter)", "Desktop (Flutter)"],
  "blocks": [
    {
      "id": "b1", "type": "SQL_FORM", "title": "...", "subtitle": "...",
      "boundTable": "items_entries", "boundCollection": "architecture",
      "capability": "offline_sql_records"
    }
  ],
  "requiredTables": ["items_entries"]
}
```

Rules:

- The spec contains structure only — never user records, secrets, model files or
  document contents.
- Both the in-studio preview and the export derive from the same blueprint; the spec
  makes the shared contract explicit and versioned.
- `capability` tags map into the compatibility matrix (EXPORT_COMPATIBILITY.md), which
  is how per-platform degradation is computed and disclosed.
- Versioning: additive block types may reuse specVersion 1; breaking format changes
  increment it and must document migration.
