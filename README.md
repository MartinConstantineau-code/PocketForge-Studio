# ForgeLocal — Offline Sovereign Mobile App Studio

**ForgeLocal** is a 100% offline, zero-cloud Android studio built with Kotlin and Jetpack Compose that empowers beginners and experienced engineers alike to visually assemble, run, encrypt, and export cross-platform **Flutter (Dart) + SQL (PostgreSQL & SQLite) + Local AI** applications directly from a smartphone.

---

## Core Design Pillars

1. **Neurodivergent-Friendly Calm UX (ADHD & Anxiety Supportive)**
   - **Calm Palette**: Low-arousal, muted nature tones (Soft Sage, Warm Oat Linen, Misty Slate, Deep Pine Dark Mode) designed to reduce visual overstimulation and glare.
   - **Progressive Disclosure (`Guided` vs. `Technical` Mode)**:
     - **Guided Mode (Default)**: Clean, single-focus cards, plain-English labels, one primary action per step, automatic local saving reassurance, and complex internals kept out of sight.
     - **Technical Mode**: One-tap switch in the top bar that unlocks full Flutter/Dart code editing, PostgreSQL/SQLite query consoles, multi-model routing chips, LoRA hyperparameters, Ring-LWE lattice polynomials, and Schnorr ZKP mathematical transcripts.
   - **Focus Comfort**: Optional low-clutter layout with generous whitespace, calm copy (no panic alerts), and minimum `48dp` touch targets everywhere.

2. **100% Offline & Zero Cloud Reliance**
   - No cloud APIs, no telemetry, no sign-in walls.
   - All app projects, local model manifests, RAG vectors, fine-tuning datasets, and secrets persist locally in **Room (SQLite)** and app-private sandboxed storage (`filesDir/workspaces`).
   - File imports/exports use Android's zero-permission **Storage Access Framework (SAF)**.

3. **Built-in PostgreSQL Compatibility + Native SQLite + pgvector**
   - Includes `PostgresCompatEngine`, a built-in on-device SQL dialect engine supporting PostgreSQL syntax (`SERIAL`, `JSONB`, `UUID`, `TIMESTAMPTZ`, `ILIKE`, `NOW()`, `::type` casts, `RETURNING *`, `\dt`, `\d <table>`, and `pgvector` similarity syntax) translated seamlessly onto local encrypted-ready storage.
   - Exports both **PostgreSQL DDL (`db/schema_postgres.sql`)** and **SQLite DDL (`db/schema.sql`)** alongside cross-platform **Flutter/Dart** source files.

4. **Multi-Model Offline AI, RAG, & On-Device LoRA Fine-Tuning**
   - Combine multiple local models in the same build (`Architect`, `Coder`, `Embedding`, `In-Service ML`).
   - Import local `.gguf`, `.tflite`, or `.onnx` files via SAF.
   - Index encrypted local documents into a 128-dimensional L2-normalized local Vector RAG store with exact cosine similarity search.
   - Train and persist encrypted local LoRA adaptation profiles (`.fladapter.json`) on-device with epoch loss visualization.

5. **Post-Quantum Cryptography (PQC) & Zero-Knowledge Proofs (ZKP)**
   - **Hardware-Backed Vault**: `AndroidKeyStore` AES-256-GCM authenticated encryption.
   - **Post-Quantum Engine**: Ring-LWE / ML-KEM-inspired modular polynomial lattice KEM ($\mathbb{Z}_{3329}[x]/(x^{64}+1)$) + AES-256-GCM hybrid envelope + Lamport-SHA256 hash-based artifact signing.
   - **Zero-Knowledge Engine**: Schnorr Non-Interactive Zero-Knowledge Proofs (Fiat-Shamir heuristic over RFC 3526 1536-bit safe prime group) with an independent verifier and tamper-soundness test.

---

## Documentation Index

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — Modular package structure, MVVM state flow, Room schema, and offline engines.
- [`docs/NEURODIVERGENT_UX.md`](docs/NEURODIVERGENT_UX.md) — Calm color system, ADHD/anxiety UX patterns, and Guided vs. Technical progressive disclosure.
- [`docs/POSTGRES_AND_SQL_DIALECTS.md`](docs/POSTGRES_AND_SQL_DIALECTS.md) — Built-in PostgreSQL dialect transpiler, `pgvector` RAG bridge, SQLite sandbox, and Flutter export format.

---

## Running Local Tests

```bash
./gradlew :app:testDebugUnitTest
```
