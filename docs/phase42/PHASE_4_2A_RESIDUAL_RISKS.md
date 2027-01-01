# Phase 4.2A residual-risk register

Status: corrective-review baseline. These risks remain open even if all CI jobs pass. None may be silently closed by compilation success alone.

| ID | Risk | Current mitigation | Residual status | Required future gate |
|---|---|---|---|---|
| R1 | S0 containment is Linux-only | bubblewrap filesystem/network/process-namespace isolation, CPU/memory/file-size limits, termination and cleanup verified | **partially mitigated** | Android sandbox design and runtime evidence before generated-code capability expansion |
| R2 | Process-count/fork-bomb containment is incomplete | CPU, memory and output-file limits enforced | **open** | safe process-count or cgroup mechanism that works on shared CI hosts |
| R3 | Network isolation evidence does not prove Android generated-app isolation | Linux namespace negative connectivity test passes | **open** | platform-specific Android network denial evidence |
| R4 | Emulator performance measurements are environment-sensitive | registered emulator configuration, exact-SHA/schema/repetition validation, repeated memory measurement, median/worst gates, negative controls, pre-registered median thresholds | **partially mitigated** | controlled CI environment conformance plus physical-device baselines in later validation |
| R5 | Physical-device behavior is unverified | emulator API 35 tests and host release-DEX inspection | **open** | physical-device matrix before platform acceptance |
| R6 | Gradle lockfiles lack artifact digests | versions locked; SBOM records provenance and hash limitation | **open** | Gradle verification metadata or equivalent artifact-digest audit |
| R7 | Flutter Android runtime engine artifacts cannot be globally dependency-locked because ABI filtering differs per target | JVM unit-test classpath locking, Flutter SDK pin, pub/Cargo lockfiles | **partially mitigated** | explicit Flutter engine artifact provenance strategy |
| R8 | Reproducibility is same-environment, not cross-machine | bit-for-bit rebuild checks for selected artifacts | **partially mitigated** | cross-machine rebuild matrix and signed-release reproducibility |
| R9 | Web runtime proof is narrow | real Rust/WASM smoke under COOP/COEP local server | **open for production use** | browser persistence, deployment headers, WASM threading and durability validation |
| R10 | Windows evidence is a shell smoke only | CI build/runtime integration required | **partially verified only** | interactive and filesystem/toolchain validation in H-series |
| R11 | Rust and Pigeon lifecycle proofs are bounded probes, not production schedulers | deterministic registry tests, cancellation, timeout/expiration, cleanup and capacity bounds | **accepted limitation** | production scheduling authority requires later domain contracts and human-approved migration gates |
| R12 | Release WebView test surface is reduced but `MutationTestCheckpoints` inert release shim still exists | production bridge lacks `testCheckpointHit`; assembled DEX verified; shim behaviorally inert | **partially mitigated** | deeper separation of instrumentation hooks from production bytecode if independently required |
| R13 | SBOM is provenance inventory, not vulnerability/license compliance | deterministic CycloneDX-shaped inventory including Cargo, pub, npm and Gradle lock inputs | **open** | vulnerability and license policy tooling |
| R14 | Production authority remains Kotlin/SQLCipher by design | no migration, schema or Compose replacement | **intentional limitation** | shadow parity, transactional cutover and explicit human authorization in later milestones |
| R15 | Bouncy Castle is a broad cryptographic dependency introduced for allocation-stable PBKDF2 | exact version lock, SBOM provenance, no global provider registration, independently generated compatibility fixtures, package-size threshold enforced | **partially mitigated** | vulnerability/license policy tooling and optional minimization or replacement with a smaller audited KDF implementation |
