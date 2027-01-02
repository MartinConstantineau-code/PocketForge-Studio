# Phase 4.2A architecture foundations

```mermaid
flowchart LR
  subgraph Production[Production Android application - unchanged authority]
    Compose[Kotlin Compose UI]
    KPersist[Kotlin SQLCipher persistence\nbackup / restore / recovery\nstandard PBKDF2-HMAC-SHA256 KDF]
    WebView[Encapsulated generated-app WebView\ntest-only bridge method absent in release]
    Compose --> KPersist
    Compose --> WebView
  end

  subgraph Foundation[Experimental foundation - no production cutover]
    Flutter[Flutter shell\napps/studio_flutter]
    FRB[flutter_rust_bridge generated bindings]
    Pigeon[Pigeon generated Android capability bindings]
    RustCore[Rust domain core\nvalidation + scheduler contracts]
    AndroidHost[Kotlin Android host capabilities]
    Flutter --> FRB --> RustCore
    Flutter --> Pigeon --> AndroidHost
  end

  subgraph Tooling[Verification and development tooling]
    TS[TypeScript evidence validator]
    Py[Python architecture / SBOM / performance / S0 tools]
    CI[Exact-revision CI evidence]
    TS --> CI
    Py --> CI
  end

  RustCore -. no persistence migration in 4.2A .-> KPersist
```

The ownership layout for future platform adapters, generated runtimes, toolchain plugins and harnesses is recorded in `MONOREPO_LAYOUT.md`, with documentation-only anchor directories and no speculative runtime frameworks.

## What is real in 4.2A

- The Rust core contains typed project validation, schema-version rejection, resource admission decisions and unit tests.
- The Flutter shell performs real Rust calls on Linux and Android: typed validation, typed errors, scheduler decisions, deterministic lifecycle management, cancellation, timeout and cleanup.
- The Android host implements typed Pigeon capabilities, bounded operation completion/cancellation/expiration/cleanup and explicit unsupported-capability errors.
- Linux and Android runtime integration tests pass against actual generated bindings.
- A cross-origin-isolated web smoke test renders proof produced by the Rust/WASM validation path. Broader Web support, persistence, deployment behavior and full lifecycle/error matrices remain unaccepted.
- The production WebView JavaScript bridge no longer exposes the test-only checkpoint method; instrumentation adds that method only in Android test bytecode and the assembled release APK DEX is verified.

## What is not real in 4.2A

- Rust does not own production persistence, backup, recovery or cryptography.
- Flutter does not replace the Compose production application.
- The Pigeon bridge is a foundation probe, not a full Android capability platform.
- Windows shell runtime smoke is only a narrow foundation probe, not validated platform support.
- S0 containment verifies a narrow Linux disposable-workload boundary; it is not Android generated-app sandboxing and not permission to run expanded agent capabilities.
