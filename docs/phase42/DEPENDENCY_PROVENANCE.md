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

`tools/check_architecture.py` fails when a required lockfile is missing or a Go dependency appears without an explicit written justification. `tools/generate_sbom.py` emits a deterministic CycloneDX-shaped inventory with ecosystem, name, version, lockfile provenance and hashes where the lockfile format exposes them. The corrective pass expanded SBOM collection to the Flutter Android lockfile, so the JUnit test dependency and the Rust `futures-timer` nonblocking-delay dependency are inventoried rather than omitted. Production backup encryption does **not** use Bouncy Castle. It uses the standard PBKDF2-HMAC-SHA256 construction implemented narrowly over the Android platform HMAC-SHA256 primitive, avoiding a broad cryptographic provider dependency in the production APK. Bouncy Castle artifacts remain visible only where test tooling such as Robolectric resolves them transitively; they are not production runtime dependencies. License inventory/compliance automation remains an explicit unresolved provenance limitation rather than an unnoticed exception.


## Corrective dependency-security review (2027-01-01)

Bouncy Castle `1.81` was reviewed temporarily while it provided the production PBKDF2 implementation. That direct production dependency has now been removed because exact-head CI showed its package-size/startup cost while the narrow standard HMAC construction passed compatibility and memory validation. The prior point-in-time review is historical evidence only. The lockfile may still record Bouncy Castle coordinates in unit-test or internal test-tool configurations because existing test dependencies reference them; those entries are deliberately visible and must not reappear in production compile or runtime classpaths.

### Rust corrective dependency review

On 2027-01-01 the complete locked Rust runtime graph was queried against crates.io metadata and OSV:

| Check | Result after correction |
|---|---|
| crates.io yanked versions | none in the locked runtime graph |
| OSV vulnerabilities | zero vulnerabilities returned for the final locked graph |
| License distribution | permissive licenses throughout; most crates are MIT/Apache-2.0 or equivalent |
| `allo-isolate` license metadata | crates.io reports `non-standard` because the crate uses `license-file`; the packaged license file is Apache License 2.0 |
| Remediation applied | `anyhow` 1.0.106, `tokio` 1.55.1, `backtrace` 0.3.77 and `adler2` 2.0.1 replaced the vulnerable/unmaintained transitive versions reported by OSV |
| Remaining scope limit | this is a point-in-time review of the pinned runtime graph, not continuous vulnerability monitoring or legal compliance certification |

`tools/test_dependency_provenance.py` now rejects regression back to the pre-correction `adler`/`anyhow`/`tokio` graph.

### Scoped supply-chain decisions for Phase 4.2A

1. **Gradle artifact hashes:** accepted as a narrow 4.2A exception. Gradle lockfiles pin versions but do not carry artifact digests. Full Gradle verification metadata is deferred because retrofitting it across the existing Android/Flutter dependency graph requires a separate compatibility audit. This exception must not be represented as release-grade supply-chain verification.
2. **Flutter engine provenance:** accepted as a narrow 4.2A exception. The pinned Flutter SDK version and distribution channel are recorded, while ABI-filtered engine artifacts are not globally locked because doing so makes legitimate per-ABI builds unresolvable. Runtime engine provenance must be resolved before release-security claims.
3. **Mutable toolchain sources:** accepted only for foundation CI. GitHub/distribution package managers and toolchain installers are external mutable services even when versions are pinned. The exact compiler/tool versions are pinned and logged, but independent mirror/artifact digest infrastructure is deferred.
4. **License/vulnerability automation:** partially open. The locked Rust runtime graph received manual point-in-time review as documented above; the removed Bouncy Castle production dependency is historical evidence only. Repository-wide continuous license/vulnerability policy automation remains a later hardening task; the SBOM remains provenance inventory rather than compliance certification.
5. **Reproducibility:** selected controlled-artifact rebuild checks only. No full release-security, cross-machine reproducibility or independently bootstrappable toolchain claim is made for 4.2A.

These are explicit scope decisions, not silent gaps. They do not weaken offline operation, application data protection or the mandatory fail-closed evidence gates.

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
