# Dependency provenance — Phase 4.2A

## Locked ecosystems

| Ecosystem | Lockfile | Source of packages | Hash visibility in generated SBOM |
|---|---|---|---|
| Gradle/Maven production | `app/gradle.lockfile`, `settings-gradle.lockfile` | `google()`, `mavenCentral()`, Gradle Plugin Portal for settings plugins | versions pinned; artifact hashes not present in Gradle lockfile |
| Gradle/Maven Flutter unit tests | `apps/studio_flutter/android/app/gradle.lockfile` | `google()`, `mavenCentral()` and Flutter engine artifacts | versions pinned for JVM unit-test classpaths; runtime Flutter engine artifacts are ABI-filtered and therefore not globally locked |
| Rust core | `core/pocketforge_core/Cargo.lock` | crates.io | crate checksums where present |
| Rust bridge | `apps/studio_flutter/rust/Cargo.lock` | crates.io | crate checksums where present |
| Dart/Flutter | `apps/studio_flutter/pubspec.lock` | pub.dev and Flutter SDK packages | pub SHA-256 hashes where present |
| Node development tooling | `tools/devtools/package-lock.json` | npm registry | npm integrity hashes |

`tools/check_architecture.py` fails when a required lockfile is missing or a Go dependency appears without an explicit written justification. `tools/generate_sbom.py` emits a deterministic CycloneDX-shaped inventory with ecosystem, name, version, lockfile provenance and hashes where the lockfile format exposes them. The corrective pass expanded SBOM collection to the Flutter Android lockfile, so the JUnit test dependency and the Rust `futures-timer` nonblocking-delay dependency are inventoried rather than omitted. Production backup encryption uses `org.bouncycastle:bcprov-jdk18on:1.81` for its allocation-stable, vetted PKCS5S2 PBKDF2-HMAC-SHA256 implementation; the dependency is version-locked in `app/gradle.lockfile` and included in the SBOM. Upstream source identity is the Legion of the Bouncy Castle project (`https://www.bouncycastle.org/`) through the pinned Maven coordinate. The broader Bouncy Castle provider is not registered globally and does not replace Android platform cryptography. License inventory/compliance automation remains an explicit unresolved provenance limitation rather than an unnoticed exception.


## CI toolchain pins

The Phase 4.2A workflow pins Flutter `3.50.3` stable, Java `21`, Node `24.22.3`, stable Rust `1.100.0`, web/WASM nightly Rust `nightly-2026-12-31` (`1.103.0-nightly`, exact snapshot channel) and `flutter_rust_bridge_codegen` `2.13.0`. CI regenerates FRB and Pigeon bindings with those pins and fails on any unexpected generated diff. Ubuntu foundation jobs install the distribution `bubblewrap` package for S0 containment; its upstream version is visible in CI logs but is not yet pinned as strictly as compiler toolchains. These pins reduce toolchain drift but do not by themselves prove cross-machine bit-for-bit reproducibility.

## Checked-in launcher binaries

Gradle wrapper JARs are checked in so CI does not need an unmanaged system Gradle installation:

| File | SHA-256 |
|---|---|
| `gradle/wrapper/gradle-wrapper.jar` | `b3a875ddc1f044746e1b1a55f645584505f4a10438c1afea9f15e92a7c42ec13` |
| `apps/studio_flutter/android/gradle/wrapper/gradle-wrapper.jar` | `16caeaf66d57a0d1d2087fef6a97efa62de8da69afa5b908f40db35afc4342da` |

Wrapper distribution URLs are pinned in their corresponding `gradle-wrapper.properties` files.

## Provenance limitations accepted for 4.2A

1. Gradle lockfiles pin versions but do not carry artifact digests. Full Gradle dependency verification metadata is deferred because generating and maintaining it across the existing Android dependency graph requires a separate compatibility audit. The Flutter Android lockfile is deliberately scoped to JVM unit-test configurations because the Flutter tool filters native engine dependencies per target ABI; locking those runtime configurations makes legitimate per-ABI builds unresolvable.
2. License inventory is not yet generated; the SBOM is provenance evidence, not license-compliance evidence.
3. `flutter_rust_bridge_codegen` is pinned to 2.13.0 in CI and generated files carry that version. Local developer installations can differ, but generated output must be regenerated consistently before review.
4. Cargokit support files are vendored by the flutter_rust_bridge integration template and are treated as build infrastructure, not application domain logic.
