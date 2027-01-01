# Export compatibility

Every export embeds `forge/app_spec.json` (the versioned platform-independent
specification) and `forge/compatibility_report.md` (human-readable form of this
matrix). Degraded or unsupported functionality is always disclosed — never silently
dropped.

## Capability matrix

| Capability | Studio preview | Exported Flutter HTML runner | Exported native Flutter sources |
| --- | --- | --- | --- |
| Offline SQL records | full — encrypted per-project native db | emulated — browser storage inside the exported app; records do not travel | degraded — generated sqflite CRUD/restart persistence is verified, but exported app storage is plain unencrypted SQLite |
| Verified persistence runtime (save/retry/error banner) | full | full — ships inside the HTML, works against browser storage | unsupported — it is a WebView-bridge contract |
| On-device RAG agent panel | emulated — backed by the studio vector index | degraded — panel renders with sample content | degraded — same |
| Blueprint checksum badge (experimental) | emulated | emulated | emulated |
| Hero / metrics / notes UI | full | full | full |

## Privacy in exports

No user records, vault secrets, API keys, AI model files, or document contents are
included in any export. The HTML runner explicitly excludes saved records; generated
apps created for export use browser storage local to the exported app only.

## The specification

`specVersion: 1` — blocks, required tables, target platforms, per-block capability
tags. Both preview and export derive from the same blueprint, so what you see in the
studio is structurally what you export; platform differences are the rows of the
matrix above.
