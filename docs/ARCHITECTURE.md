# ForgeLocal Architecture Guide

ForgeLocal follows **Clean Architecture + MVVM** with manual constructor injection (`AppContainer`), keeping every engine decoupled, testable on the JVM, and strictly offline.

---

## Package Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                  # Edge-to-edge host Activity
├── di/
│   └── AppContainer.kt              # Manual DI wiring all offline engines
├── crypto/
│   ├── KeystoreCryptoEngine.kt      # AndroidKeyStore AES-256-GCM + SHA-256
│   ├── PostQuantumEngine.kt         # Ring-LWE Lattice KEM + Hybrid AES + Lamport-SHA256
│   └── ZeroKnowledgeEngine.kt       # Schnorr NIZKP (Fiat-Shamir over 1536-bit safe prime)
├── data/
│   ├── local/
│   │   ├── Entities.kt              # Room @Entity definitions (8 tables)
│   │   ├── Daos.kt                  # Reactive Flow<List<T>> DAOs
│   │   ├── ForgeDatabase.kt         # Room database singleton
│   │   ├── PostgresCompatEngine.kt  # Built-in PostgreSQL + pgvector dialect transpiler & psql commands
│   │   ├── UserSqlEngine.kt         # Sandboxed user SQL engine (PostgreSQL compat & SQLite native)
│   │   └── LocalWorkspaceFileManager.kt # App-private filesDir + SAF import/export
│   └── repository/
│       └── ForgeRepository.kt       # Single source of truth coordinating all engines
├── engine/
│   ├── AppBlueprintModels.kt        # Declarative visual no-code AppBlueprint & JSON codec
│   ├── FlutterCodeGenerator.kt      # Cross-platform Flutter/Dart + Postgres + SQLite generator
│   ├── VectorRagEngine.kt           # 128-dim L2 feature-hashed embeddings & cosine Top-K search
│   └── OfflineAiOrchestrator.kt     # Multi-model pipeline runner, intent classifier, LoRA trainer
└── ui/
    ├── ForgeLocalApp.kt             # Adaptive NavigationBar / NavigationRail + Guided/Technical switch
    ├── theme/
    │   ├── Color.kt                 # Calm Sage, Warm Oat Linen, Misty Slate & Pine Dark tokens
    │   ├── Type.kt                  # Airy Space Grotesk, Inter, JetBrains Mono typography
    │   └── Theme.kt                 # ForgeLocalTheme with Calm Light & Calm Dark modes
    ├── components/
    │   └── ForgeComponents.kt       # Soft tactile cards, calm pills, code viewer, loss chart
    ├── viewmodel/
    │   └── ForgeViewModel.kt        # Reactive StateFlows (Studio, AI, Data, Vault, ExperienceMode)
    └── screens/
        ├── StudioScreen.kt          # Calm project hub & guided quick-start templates
        ├── StudioWorkspaceEditor.kt # No-code canvas, live runner, Flutter/SQL editor, PQC build
        ├── ModelsAgentsScreen.kt    # Multi-model hub, custom pipelines, LoRA fine-tune lab
        ├── DataRagScreen.kt         # PostgreSQL/SQLite workbench & Vector RAG search
        └── SecurityVaultScreen.kt   # AES Vault, Post-Quantum Lab, Zero-Knowledge Lab
```

---

## State & Data Flow

1. **Unidirectional Data Flow (UDF)**:
   - Room DAOs emit `Flow<List<...>>` -> `ForgeRepository` -> `ForgeViewModel` exposes `StateFlow` -> Composables collect with `collectAsStateWithLifecycle()`.
2. **Thread Safety**:
   - All Room queries, SQLite/PostgreSQL sandbox executions, filesystem writes, and SAF stream I/O execute on `Dispatchers.IO`.
   - CPU-bound cryptographic operations (Ring-LWE lattice polynomial convolution, 1536-bit `BigInteger.modPow` Schnorr proofs, LoRA training epochs) run on `Dispatchers.Default`.
3. **Zero-Permission Privacy & Play Compliance**:
   - No `INTERNET`, `READ_EXTERNAL_STORAGE`, or `MANAGE_EXTERNAL_STORAGE` permissions are requested.
   - No dynamic executable loading (`.dex`/`.jar`/`.so`) occurs at runtime; user apps execute as declarative JSON blueprints over native Compose widgets and export clean Flutter/Dart + SQL source code.
