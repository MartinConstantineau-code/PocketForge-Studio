# Phase 4.2A technology ownership and repository boundaries

## Ownership matrix

| Technology | Owner role in Phase 4.2A | Repository location | Must not do |
|---|---|---|---|
| Flutter/Dart | Experimental shared UI shell, presentation state, typed UI contracts | `apps/studio_flutter/lib` | authoritative persistence, backup logic, permissions, recovery policy |
| Rust | Authoritative domain contracts, validation and resource-admission policy | `core/pocketforge_core` | Android/DOM/cloud/platform APIs, production persistence authority |
| Kotlin | Existing production Android app and native integration bridges | `app`, `apps/studio_flutter/android` | duplicate Rust domain decisions or persistence migration |
| TypeScript | Development tooling, evidence validation, future browser tooling | `tools/devtools` | runtime app requirement, domain authority |
| JavaScript | Existing Phase 4.1 generated-runtime contract tests | `tools/js_tests` | new architecture authority |
| SQLite/SQLCipher | Existing validated production persistence | `app` data layer | destructive schema migration or Rust cutover in 4.2A |
| Go | Absent | none | may only enter with explicit justification |
| WebAssembly | experimental browser/Rust portability validation path | generated `web/pkg` build artifacts, intentionally untracked | broader web/persistence/platform support claims |

`app/` remains at its compatibility location because moving the production Android module would churn every validated build/test path without improving architecture. New cross-platform code uses explicit ownership roots. Moving the Android application under `apps/` is deferred until the Flutter vertical slice exists and the move can be tested as a mechanical migration.

## Implemented 4.2A boundary rules

1. The Rust core is dependency-minimal and platform-independent.
2. Flutter calls Rust only through generated flutter_rust_bridge bindings.
3. Flutter calls Android capabilities only through generated Pigeon bindings; direct ad-hoc platform channels, persistence plugins and privileged plugins are rejected in the experimental shell.
4. Kotlin supplies host capabilities and does not duplicate validation or scheduling policy.
5. TypeScript tooling validates revision-bound evidence and is not required by end users.
6. Production persistence remains the Phase 4.1 Kotlin/SQLCipher implementation.
7. The experimental Flutter shell is not the production application and must not be represented as a replacement.
8. Architecture checks fail if Go appears without a written justification.
9. The production WebView bridge exposes no test-only checkpoint method. Process-death instrumentation adds that method only in Android test bytecode; the release `MutationTestCheckpoints` shim remains behaviorally inert as a fail-safe.

The future monorepo layout for platform adapters, generated runtimes, toolchain plugins, documentation and test harnesses is recorded in `MONOREPO_LAYOUT.md` with documentation-only anchors. Phase 4.2A deliberately avoids speculative runtime frameworks while preserving those ownership boundaries.
