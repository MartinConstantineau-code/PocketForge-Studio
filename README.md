# ForgeLocal — Offline-First Mobile App Studio

ForgeLocal is an Android app studio built in Kotlin and Jetpack Compose. It runs HTML previews on the phone and exports source for a Flutter WebView runner and a separate Flutter canvas. Compilation requires a Flutter toolchain. The studio does not build or sign an APK locally.

**Internal alpha.** Read [Upgrade, recovery and verification](docs/REMEDIATION.md) before using an existing workspace. The Data workbench retains old shared SQL tables. New previews use separate project databases.

## Documentation

- [Architecture](docs/ARCHITECTURE.md) · [Data integrity](docs/DATA_INTEGRITY.md) · [Security model](docs/SECURITY_MODEL.md)
- [Backup and recovery](docs/BACKUP_AND_RECOVERY.md) · [Export compatibility](docs/EXPORT_COMPATIBILITY.md) · [Project specification](docs/PROJECT_SPECIFICATION.md)
- [AI runtime](docs/AI_RUNTIME.md) · [Testing](docs/TESTING.md) · [Known limitations](docs/KNOWN_LIMITATIONS.md)
- [Production readiness](docs/PRODUCTION_READINESS.md) · [Roadmap](docs/ROADMAP.md)
- [Phase 4.2A architecture foundations](docs/phase42/ARCHITECTURE.md) · [Phase 4.2A acceptance report](docs/phase42/PHASE_4_2A_ACCEPTANCE_REPORT.md) · [ADR status](docs/phase42/ADR_4_2A_IMPLEMENTATION.md)

---

## Core Design Pillars

1. **Neurodivergent-Friendly Calm UX (ADHD & Anxiety Supportive)**
   - **Calm Palette**: Low-arousal, muted nature tones (Soft Sage, Warm Oat Linen, Misty Slate, Deep Pine Dark Mode) designed to reduce visual overstimulation and glare.
   - **Progressive Disclosure (`Guided` vs. `Technical` Mode)**:
     - **Guided Mode (Default)**: Clean, single-focus cards, plain-English labels, one primary action per step, and complex internals kept out of sight.
     - **Technical Mode**: One-tap switch in the top bar that unlocks Flutter/Dart code editing, SQL query consoles, model management, style-tuning controls, and the experimental cryptography lab.
   - **Focus Comfort**: Low-clutter layout with generous whitespace, calm copy (no panic alerts), confirmation prompts before destructive actions, and minimum `48dp` touch targets.

2. **Offline-First Privacy**
   - No cloud APIs, no telemetry, and no sign-in walls are required for any core feature.
   - Projects, model metadata, RAG documents, fine-tuning samples, and vault secrets persist in a **SQLCipher-encrypted** local database (Room), with the database passphrase itself wrapped by the **AndroidKeyStore** AES-256-GCM key. Vault secret values are additionally field-level encrypted with the same keystore key.
   - Network features include downloading an open-weight `.litertlm` model from Hugging Face (SHA-256 verified against a pinned hash), or enabling your own optional BYOK cloud key. System speech recognition may use a network service and requires separate confirmation.
   - File imports/exports use Android's zero-permission **Storage Access Framework (SAF)**.

3. **PostgreSQL-Inspired SQL Workbench + Native SQLite**
   - `PostgresCompatEngine` is a compatibility layer — not a real PostgreSQL server — that translates common PostgreSQL syntax (`SERIAL`, `JSONB`, `UUID`, `TIMESTAMPTZ`, `ILIKE`, `NOW()`, `::type` casts, `RETURNING *`, `\dt`, `\d <table>`, and vector-column syntax) onto the local SQLite database, so you can learn and test PostgreSQL-flavored SQL offline.
   - Exports both PostgreSQL-flavored DDL (`db/schema_postgres.sql`) and SQLite DDL (`db/schema.sql`) alongside Flutter/Dart source files.

4. **Real On-Device AI (LiteRT-LM) + Instant Offline Fallback**
   - Downloads open-weight `.litertlm` models (Qwen3 0.6B, Gemma 4 E2B) once, verifies their SHA-256 against pinned hashes, then runs them fully offline on GPU or CPU for streaming app generation.
   - Without a model, an instant deterministic offline synthesizer still produces working apps with zero downloads.
   - Optional BYOK (bring-your-own-key) cloud generation is available but off by default; keys are stored encrypted in the vault.
   - Local RAG search uses a deterministic feature-hashing embedding engine — fast lexical retrieval, not neural semantic embeddings.
   - **Style tuning** ("adapters") is an experimental token-affinity tuner that adjusts the offline planner's word preferences. It is *not* neural-network LoRA training.
   - The pipeline planner produces deterministic templates. In the AI Brain model hub, opt into two-model generation for new apps. An active architect makes a draft and a separate active coder can review it locally. AI edits of existing apps are incremental at any document size: relevant sections are selected within a token budget and the model returns validated structured patches instead of full rewrites.

5. **Cryptography: Real Where It Counts, Labeled Where It Is Not**
   - **Real**: SQLCipher database encryption, AndroidKeyStore AES-256-GCM vault encryption, SHA-256 pinned model verification, SHA-256 checksums of the embedded blueprint only.
   - **Experimental learning demos** (in the Security Lab, clearly labeled): a toy Ring-LWE-inspired lattice key exchange (small custom parameters — *not* standardized ML-KEM and *not* safe for real protection), Lamport-style one-time signatures, and Schnorr zero-knowledge proof demos. These are educational and should not be relied on for security.

---

## Documentation Index

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — Modular package structure, MVVM state flow, database schema, and offline engines.
- [`docs/NEURODIVERGENT_UX.md`](docs/NEURODIVERGENT_UX.md) — Calm color system, ADHD/anxiety UX patterns, and Guided vs. Technical progressive disclosure.
- [`docs/POSTGRES_AND_SQL_DIALECTS.md`](docs/POSTGRES_AND_SQL_DIALECTS.md) — PostgreSQL-inspired dialect transpiler, vector RAG bridge, SQLite sandbox, and Flutter export format.

---

## Building

Requirements: Android SDK (platform 37) and a JDK. Debug builds sign automatically with the standard AGP debug keystore — nothing to configure.

```bash
./gradlew :app:assembleDebug
```

Release builds expect a keystore at `my-upload-key.jks` in the repo root (gitignored) or `KEYSTORE_PATH` with `STORE_PASSWORD` / `KEY_PASSWORD` / `KEY_ALIAS` environment variables. Never commit keystore files.

## Running Local Tests

Unit and Robolectric tests must run on a **Java 21** runtime (Robolectric's Android 36 emulation requires it). The build is configured with a Java 21 test toolchain that auto-provisions via the foojay resolver, so this works even when Gradle itself runs on an older JDK:

```bash
./gradlew :app:testDebugUnitTest
```

## Data integrity documentation

Phase 4 hardened the app around a simple rule: never lose or corrupt user data, and never
claim success without proof. See `docs/PHASE_4_AUDIT.md` (root causes),
`docs/PHASE_4_IMPLEMENTATION.md` (corrections), `docs/TEST_MATRIX.md`,
`docs/BACKUP_AND_RECOVERY.md`, `docs/EDITOR_RECOVERY.md`, `docs/PROJECT_DELETION.md`,
`docs/AI_EDITING_INTEGRITY.md` and `docs/EXPORT_PARITY.md`.
