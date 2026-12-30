# Architecture

PocketForge Studio (internal name: ForgeLocal) is an offline-first Android app that
generates, runs, edits and exports small mobile applications entirely on-device.

## Layers

```
UI (Jetpack Compose)
  StudioScreen / StudioWorkspaceEditor / DataScreen / ModelsAgentsScreen / SecurityVaultScreen
        |
ViewModel (ForgeViewModel) — single state owner, WorkspaceRuntimeState
        |
Repository (ForgeRepository) — coordination, transactions, lifecycle rules
        |
+----------------------+------------------------+-------------------------+
| Local data           | Engines                | Runtime                 |
| ForgeDatabase (Room  | FlutterCodeGenerator   | LiteRtLlmRuntime        |
|  + SQLCipher)        | OfflineRunnableAppGen. | OfflineAiOrchestrator   |
| UserSqlEngine        | OfflinePlayableAppsGen | VectorRagEngine         |
| (per-project sandbox)| IncrementalAiEditor    | KeystoreCryptoEngine    |
| LocalWorkspaceFile-  | AppSpecification       | ByokCloudAiEngine       |
|  Manager             | PortableBackupManager  | (optional, explicit)    |
| EditorDraftStore     |                        |                         |
+----------------------+------------------------+-------------------------+
```

## Key design rules

1. **Offline-first.** Every core feature works with zero network access. Cloud AI
   (BYOK) is strictly opt-in and explicitly authorized per use.
2. **No false success.** Mutations return structured results; the UI reports success
   only after verification. See DATA_INTEGRITY.md.
3. **Generated apps are data.** A project's generated files live in a per-project
   workspace (`filesDir/workspaces/project_<id>`), generator metadata lives outside
   the editable tree (`noBackupFilesDir/generated|snapshots|history`), and the editable
   tree never contains internal metadata.
4. **One specification.** Preview and export are generated from the same blueprint;
   `AppSpecification` is the canonical, versioned, platform-independent form.
5. **Encryption at rest.** The studio database is SQLCipher-encrypted with a
   passphrase wrapped by an AndroidKeyStore AES-256-GCM key. Per-project preview
   databases are encrypted too. See SECURITY_MODEL.md.

## Data flow for generation

prompt → `generateAppEndToEndFromPrompt` → project row + blueprint →
`syncProjectFiles` → `FlutterCodeGenerator.generateFullStackProject` →
`stagedWriteProjectFiles` (staging tree → journaled atomic activation) → workspace.

## Data flow for AI edits

prompt + existing HTML → `IncrementalAiEditor` (sections, token budget, structured
patches) → LiteRT-LM or BYOK → validated patch application or full-document replace →
atomic write with history snapshot → One-Tap Undo available.

## Processes and isolation

- Each project has its own encrypted preview database (`preview_<id>.db`) and its own
  WebView storage origin (`https://project-<id>.invalid`).
- Projects cannot see each other's tables or records.
