# PocketForge Studio experimental Flutter shell

This is the Phase 4.2A foundation shell used to prove Flutter/Rust and Flutter/Android integration boundaries. It is **not** the production PocketForge Studio application and does not replace the validated Kotlin/Compose app.

Implemented proofs:

- flutter_rust_bridge typed validation, schema errors, scheduling and cooperative cancellation.
- Pigeon Android capability lookup, cancellation state and typed unsupported-capability errors.
- Linux and Android runtime integration tests.
- Web Rust/WASM build path with cross-origin-isolated smoke infrastructure.

See `../../docs/phase42/ARCHITECTURE.md` and `../../docs/phase42/PHASE_4_2A_ACCEPTANCE_REPORT.md`.
