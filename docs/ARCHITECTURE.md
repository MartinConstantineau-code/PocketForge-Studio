# ForgeLocal Architecture Guide

ForgeLocal follows **Clean Architecture + MVVM** with manual constructor injection (`AppContainer`), keeping every engine decoupled, testable on the JVM, and local by default.

---

## Package Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                  # Edge-to-edge host Activity
├── di/
│   └── AppContainer.kt              # Manual DI wiring all offline engines
├── crypto/
│   ├── KeystoreCryptoEngine.kt      # AndroidKeyStore AES-256-GCM + SHA-256
│   ├── PostQuantumEngine.kt         # EXPERIMENTAL toy lattice KEM demo + Lamport-SHA256 demo (not certified crypto)
│   └── ZeroKnowledgeEngine.kt       # Schnorr NIZKP demo (Fiat-Shamir over 1536-bit safe prime)
├── data/
│   ├── local/
│   │   ├── Entities.kt              # Room @Entity definitions (8 tables)
│   │   ├── Daos.kt                  # Reactive Flow<List<T>> DAOs
│   │   ├── ForgeDatabase.kt         # SQLCipher-encrypted Room database singleton
│   │   ├── DatabasePassphraseProvider.kt # Keystore-wrapped random SQLCipher passphrase
│   │   ├── PostgresCompatEngine.kt  # PostgreSQL-inspired dialect transpiler (runs on SQLite) & psql commands
│   │   ├── UserSqlEngine.kt         # Sandboxed user SQL engine (PostgreSQL compat & SQLite native)
│   │   └── LocalWorkspaceFileManager.kt # App-private filesDir + SAF import/export
│   └── repository/
│       └── ForgeRepository.kt       # Single source of truth coordinating all engines
├── engine/
│   ├── AppBlueprintModels.kt        # Declarative visual no-code AppBlueprint & JSON codec
│   ├── FlutterCodeGenerator.kt      # Cross-platform Flutter/Dart + Postgres + SQLite generator
│   ├── VectorRagEngine.kt           # 128-dim feature-hashed lexical embeddings & cosine Top-K search
│   ├── LiteRtLlmRuntime.kt          # Real LiteRT-LM on-device inference, SHA-256-verified downloads
│   └── OfflineAiOrchestrator.kt     # Deterministic pipeline planner, intent classifier, style tuner
└── ui/
    ├── ForgeLocalApp.kt             # Adaptive NavigationBar / NavigationRail + Guided/Technical switch
    ├── theme/
    │   ├── Color.kt                 # Calm Sage, Warm Oat Linen, Misty Slate & Pine Dark tokens
    │   ├── Type.kt                  # DM Serif Display, Plus Jakarta Sans, JetBrains Mono typography
    │   └── Theme.kt                 # ForgeLocalTheme with Calm Light & Calm Dark modes
    ├── components/
    │   └── ForgeComponents.kt       # Soft tactile cards, calm pills, code viewer, loss chart
    ├── viewmodel/
    │   └── ForgeViewModel.kt        # Reactive StateFlows (Studio, AI, Data, Vault, ExperienceMode)
    └── screens/
        ├── StudioScreen.kt          # Calm project hub & guided quick-start templates
        ├── StudioWorkspaceEditor.kt # No-code canvas, live runner, Flutter/SQL editor, source export
        ├── ModelsAgentsScreen.kt    # Multi-model hub, custom pipelines, style lab
        ├── DataRagScreen.kt         # PostgreSQL/SQLite workbench & Vector RAG search
        └── SecurityVaultScreen.kt   # AES Vault, Post-Quantum Lab, Zero-Knowledge Lab
```

---

## State & Data Flow

1. **Unidirectional Data Flow (UDF)**:
   - Room DAOs emit `Flow<List<...>>` -> `ForgeRepository` -> `ForgeViewModel` exposes `StateFlow` -> Composables collect with `collectAsStateWithLifecycle()`.
2. **Thread Safety**:
   - All Room queries, SQLite/PostgreSQL sandbox executions, filesystem writes, and SAF stream I/O execute on `Dispatchers.IO`.
   - CPU-bound cryptographic operations (Ring-LWE lattice polynomial convolution, 1536-bit `BigInteger.modPow` Schnorr proofs, style tuning) run on `Dispatchers.Default`.
3. **Minimal-Permission Privacy**:
   - Only `INTERNET` is requested, used solely for user-initiated model downloads and optional BYOK cloud generation. No storage permissions: all file import/export uses the zero-permission Storage Access Framework.
   - Generated apps run inside a sandboxed WebView with network loads, file access, and content access blocked; each project has its own database and browser origin. The bridge has no access to studio notes. See [upgrade notes](REMEDIATION.md) for legacy data and Flutter export limits.
