# PocketForge Studio — Revised Phase 4.2 Architecture and Modernization Plan

**Repository:** `MartinConstantineau-code/PocketForge-Studio`  
**Accepted evidence baseline:** PR #7 final reviewed head `bf8aa6d1cd6ddc17466de78648e2178bdca62813`, exact-head CI run `53070922167`, merged on `main` as `4b2c1125e3acce79b852e1a332aebf6195fe8dd4`  
**Main baseline:** `4b2c1125e3acce79b852e1a332aebf6195fe8dd4`  
**Status:** consolidated Revision 3.0 architecture baseline  
**Implementation state:** Phase 4.2A implementation authorized and in progress; later milestones remain unauthorized  
**Supersedes:** the first Phase 4.2 architecture-analysis draft

---

## 1. Executive conclusion

The proposed Flutter/Rust-centered architecture is sound in principle and is approved as the direction for Phase 4.2, subject to the mandatory amendments in this revision.

PocketForge Studio should become a local-first, mobile-first development platform whose authoritative decisions live in one Rust core, whose user experience is implemented in Flutter, and whose platform-specific capabilities are narrow replaceable adapters. It should not become a collection of parallel implementations in Kotlin, Dart, TypeScript, Rust and Go.

The central architectural rule is:

> Rust decides. Flutter presents. Platform adapters execute narrowly scoped capabilities. Generated applications and agents receive only explicit least-privilege capabilities.

The most important product constraint is equally clear:

> Entirely offline smartphone-based full-stack development is a valid long-term objective, but it is not currently a verified capability. Android compilation, installation, background execution, native process execution and distribution policies impose hard constraints that must be tested before being promised.

Phase 4.1 is now the accepted production baseline. PR #7 final reviewed head `bf8aa6d1cd6ddc17466de78648e2178bdca62813` passed exact-head CI run `53070922167` and was merged on `main` as `4b2c1125e3acce79b852e1a332aebf6195fe8dd4`. Phase 4.2A is therefore authorized to establish architecture foundations only; subsequent milestones still require their own evidence and review.

The prior gate concern was correct: post-GC retained memory alone could not prove bounded peak memory during export. The accepted baseline now includes during-export managed-occupancy/native/RSS peaks, post-GC retention, 1,001/10,000/100,001-row evidence, input-independent budgets, scaling validation and a deliberately buffering negative control, validated by exact-head CI in both standard and constrained environments.

---

## 2. Scope and non-goals for this revision

### In scope

- refresh against the latest PR #7 commit and CI evidence;
- consolidate the approved technology architecture;
- assess offline smartphone-based full-stack development feasibility;
- define provider-independent AI and autonomous-agent architecture;
- elevate WebView and cryptographic concerns;
- define independently reviewable milestones `4.2A` through `4.2H`;
- identify risks, hidden dependencies, solo-developer complexity and rollback procedures;
- distinguish implemented, verified, proposed, experimental and unsupported capabilities.

### Out of scope

- merging PR #7 or declaring Phase 4.1 accepted without explicit approval;
- treating Phase 4.1 as accepted;
- implementing any Phase 4.2 milestone;
- claiming Android compilation, packaging, installation or background execution before device evidence exists;
- implementing post-quantum cryptography, zero-knowledge proofs or on-device training in this planning phase.

---

## 3. Accepted Phase 4.1 gate assessment

| Item | Accepted final state | Architectural consequence |
|---|---|---|
| PR state | Merged | Phase 4.1 is the preserved production baseline for 4.2A. |
| Final reviewed head | `bf8aa6d1cd6ddc17466de78648e2178bdca62813` | Runtime and benchmark evidence must be attributed to this exact head, not an ephemeral merge commit. |
| Merge commit on `main` | `4b2c1125e3acce79b852e1a332aebf6195fe8dd4` | Phase 4.2A branches from this accepted baseline. |
| Final exact-head CI | Run `53070922167`, completed successfully | 110/110 instrumented tests, standard/constrained benchmark artifacts, memory rows and process-death matrices validated. |
| Human acceptance/merge | Completed before Phase 4.2A authorization | Passing CI alone was not treated as sufficient. |

Historical analysis snapshots in earlier drafts referenced moving PR heads such as `a3fc4ea`, `cb913ea`, `29948a4`, `d267c56`, `5fcbaff` and `2e58a77`. Those are superseded evidence snapshots, not the accepted baseline.

### Backup-memory methodology status

The methodological defect was corrected and is part of the accepted baseline:

- during-export peaks and post-GC retention are both measured;
- managed heap is accurately labeled an occupancy upper bound, while native heap and RSS provide corroborating evidence;
- row counts 1,001, 10,000 and 100,001 are mandatory;
- input-independent budgets plus native/RSS scaling guards reject linear growth;
- a 100,001-row deliberately buffering negative control must exceed the streaming budget;
- memory CSV/JSON artifacts are revision-bound and independently validated after download in both standard and constrained environments;
- diagnostics exposed real native-memory growth in the prior SQLCipher cursor export path, corrected through rowid-keyset pagination and bounded write buffering without loosening budgets;
- measurements and CI checkout are explicitly bound to the reviewed pull-request head rather than GitHub's ephemeral merge SHA.

**Acceptance implication:** final exact-head emulator/artifact evidence validates the corrected methodology at `bf8aa6d1cd6ddc17466de78648e2178bdca62813`. The correction remains a substantive correctness change and is part of the preserved baseline rather than a routine test fix.

---

## 4. Capability classification vocabulary

Every document, UI statement and milestone must use these classifications consistently.

| Classification | Meaning |
|---|---|
| **Implemented** | Code exists and is reachable, but evidence may be incomplete. |
| **Verified** | Behavior is implemented and demonstrated by current tests or reproducible runtime evidence on the stated platform and revision. |
| **Implemented—unverified** | Code exists but the evidence is missing, stale, contradictory or not on the final revision. |
| **Proposed** | Architecture or interface is planned but no production implementation exists. |
| **Experimental** | Code or research exists for learning/prototyping only; no production security or compatibility claim is made. |
| **Unsupported** | The platform/OS/toolchain does not currently support the capability, or PocketForge has no credible evidence path yet. |
| **Blocked** | A valid capability cannot proceed because an upstream acceptance, policy, hardware or dependency gate is unresolved. |

Compilation alone must never move a capability to **Verified**.

---

## 5. Current implementation truth

### 5.1 Implemented and materially verified on Android

These capabilities have meaningful implementation and instrumented or CI evidence in the accepted Phase 4.1 baseline:

- Android Studio application in Kotlin/Jetpack Compose;
- encrypted Room/SQLCipher Studio database;
- per-project encrypted SQLite sandbox databases;
- structured generated-app persistence bridge v1/v2/v3;
- durable pending operations and exactly-once semantics;
- encrypted portable backup format v3 using PBKDF2-HMAC-SHA256 and AES-256-GCM streaming encryption;
- restoration journal, inventory validation and recovery pathways;
- generated HTML application execution inside an offline Android WebView sandbox;
- LiteRT-LM model download, verification, cancellation, GPU fallback and inference;
- deterministic local fallback/generation pipelines;
- Flutter and HTML source export;
- English/French localization exists but remains partial;
- accessibility work exists but remains incomplete.

These are accepted Phase 4.1 baseline capabilities, subject to the residual limitations explicitly classified below.

### 5.2 Implemented but unverified, partial or contradictory

- WAL snapshot consistency, recoverable backup replacement and destruction-authorization corrections are verified in the accepted baseline;
- integration coverage remains bounded as a residual risk because some enumerated interruption, localization, multi-instance and fault-injection cases lack dedicated fixtures;
- constrained-memory evidence, which uses a genuine 1,536MB emulator configuration but is not identical to a physically constrained low-end device;
- generated-app encryption, because exported Flutter SQLite persistence is documented as plaintext;
- model orchestration claims, because deterministic orchestration does not actually execute every model named in a pipeline trace;
- migration interruption and database-identity matrices, which remain broader than the individually automated fixture set;
- French localization and accessibility coverage.

### 5.3 Experimental only

- the custom post-quantum/Ring-LWE-inspired implementation;
- zero-knowledge proof demonstrations;
- LoRA/fine-tuning concepts and deterministic simulated training behavior;
- multi-model routing stubs in generated exports.

These must never be presented as production protection or production AI training.

### 5.4 Proposed but not implemented

- Rust authoritative domain core;
- Flutter Studio shell;
- unified cross-platform Studio UI;
- TypeScript browser integration layer;
- WebAssembly runtime integration;
- provider-independent AI engine abstraction;
- coding-agent permission and rollback system;
- pluggable development toolchains;
- Linux, Windows and Web Studio applications.

### 5.5 Unsupported today

- running PocketForge Studio on Linux, Windows or Web;
- building or signing an APK inside the current PocketForge Studio app;
- compiling Flutter applications on an Android phone through the official Flutter SDK host toolchain;
- silent installation of generated APKs;
- native-equivalent durable browser storage;
- unrestricted background backend execution on Android;
- unrestricted generated-application access to host files, network, processes or hardware.

---

## 6. Approved technology architecture

| Technology | Authority | Required boundary |
|---|---|---|
| **Flutter/Dart** | Unified cross-platform Studio UI, visual builder, editors, navigation, accessibility, localization and presentation state | No authoritative business rules, transaction semantics, backup logic, permission decisions or AI policy in Dart. |
| **Rust** | Authoritative domain logic, orchestration, permissions, security policy, persistence coordination, resource management, recovery planning, AI/toolchain orchestration and audit model | No direct dependence on Android, Flutter widgets, browser DOM or cloud services. |
| **Kotlin** | Native Android integrations: Keystore, SAF, filesystem, WebView host, lifecycle, background execution, permissions, hardware capability probes and PackageInstaller interaction | No duplicate domain core. Kotlin is an adapter, not a second authority. |
| **TypeScript/JavaScript** | Browser integrations, generated web applications, WebView runtime glue, editor tooling and development tooling | No competing persistence or permission model; browser constraints must be explicit. |
| **Go** | Optional standalone tooling only where independently justified | Not a mandatory runtime, service or duplicate orchestrator. |
| **SQLite/SQL** | Authoritative structured local persistence | Large binaries, source trees, models and artifacts remain scoped files with indexed metadata. |
| **WebAssembly** | Portable sandboxed execution and browser-compatible Rust/components where verified | Not evidence of native-equivalent storage, process or hardware access. |
| **Native AI engines** | Established inference/computation engines integrated behind Rust contracts | No raw engine APIs exposed directly to UI, agents or generated applications. |

### Binding decision

| Boundary | Decision | Justification |
|---|---|---|
| Flutter ↔ Rust | **flutter_rust_bridge v2 primary** | Supports Android, iOS, Windows, macOS, Linux and Web; supports async Rust and generated type-safe Dart glue. Web requires explicit WASM/COOP/COEP validation. |
| Flutter ↔ Android platform capabilities | **Pigeon primary** | Typed, generated platform-channel contracts reduce handwritten channel errors and keep Android capability endpoints explicit. |
| Kotlin ↔ Rust direct binding | **Avoid by default; UniFFI only where demonstrably necessary** | UniFFI is production-used and strong for Kotlin/Swift/Python, but adding it alongside FRB creates another binding layer. The preferred migration avoids direct Kotlin/Rust production coupling. |
| Handwritten JNI | Avoid except for a narrow proven necessity | High memory/ownership risk and poor maintainability for a solo developer. |
| Raw platform channels | Avoid for new contracts | Untyped stringly coupled interfaces undermine contract enforcement. |

### Important architectural refinement

The preferred migration path does **not** require the existing Compose app to call Rust directly. Instead:

1. Phase 4.1 Kotlin persistence remains authoritative until parity is proven.
2. Rust contracts are tested through FRB-driven harnesses and golden fixtures.
3. The Flutter shell becomes the first Rust consumer.
4. Android capability requests are mediated through explicit host-capability callbacks and Pigeon endpoints.
5. Direct Kotlin↔Rust production coupling is introduced only if a concrete transition requirement cannot be satisfied without it.

This avoids the otherwise easy mistake of adopting FRB, UniFFI, JNI and Pigeon simultaneously without a demonstrated need.

---

## 7. Target dependency architecture

```text
┌──────────────────────────────────────────────────────────────────┐
│ Flutter/Dart unified Studio UI                                   │
│ visual builder, editors, navigation, accessibility, localization │
└───────────────┬──────────────────────────────────────────────────┘
                │ flutter_rust_bridge typed API
                ▼
┌──────────────────────────────────────────────────────────────────┐
│ Rust authoritative core                                          │
│ domain model, project ownership, permissions, operation ledger,  │
│ recovery planning, resource scheduler, model/toolchain registry, │
│ backup coordination, crypto agility, audit events, canonical     │
│ versioned project/interface schemas                              │
└───────┬───────────────┬───────────────┬───────────────┬──────────┘
        │               │               │               │
        ▼               ▼               ▼               ▼
  StoragePort     FilesystemPort   SecureKeyPort    ProcessPort
        │               │               │               │
        └───────────────┴───────┬───────┴───────────────┘
                                │ typed host-capability requests
                                ▼
          ┌─────────────────────┴─────────────────────┐
          │ Platform capability adapters              │
          │ Kotlin Android | desktop native | web TS  │
          └─────────────────────┬─────────────────────┘
                                │
              ┌─────────────────┼─────────────────┐
              ▼                 ▼                 ▼
       SQLite/SQLCipher   scoped filesystem   sandboxed runtimes
       operation ledger   project workspaces  WebView/WASM/processes
```

Additional contracts plug into the same core rather than bypassing it:

- `AiEnginePort` for model lifecycle and inference;
- `AgentPort` for permissions, approvals, execution checkpoints and recovery;
- `RagPort` for ingestion, embedding and namespaced vector indexes;
- `ToolchainPort` for dependency resolution, builds, tests, debugging and packaging;
- `RuntimePort` for generated application execution;
- `TrainingPort` for future fine-tuning interfaces only.

---

## 8. Offline smartphone full-stack feasibility assessment

This is the most important new strategic analysis in the revision.

### 8.1 Evidence-based platform constraints

| Constraint | Evidence | Consequence |
|---|---|---|
| Android apps targeting API 29+ cannot directly `execve()` files in the writable app home directory | [Android 10 behavior changes](https://developer.android.com/about/versions/10/behavior-changes-10#execute-permission) | Downloaded compilers/toolchains cannot simply be extracted to app storage and executed. Toolchain binaries must be packaged, handled through allowed native-library mechanisms, interpreted, or use another verified workaround. |
| Play-distributed apps may not download executable code such as dex/JAR/.so from outside Google Play; interpreted VM code is treated differently but still policy-constrained | [Google Play Device and Network Abuse policy](https://support.google.com/googleplay/android-developer/answer/16559646) | A Play-store version cannot become a general unrestricted compiler downloader. Interpreted/WebView/WASM execution is more plausible than arbitrary native toolchains. |
| `REQUEST_INSTALL_PACKAGES` is restricted and must be central to app functionality | [Google Play permission policy](https://support.google.com/googleplay/android-developer/answer/12085295) | Installation support is possible in principle for an app-store/development-tool product, but requires declaration, review and user consent. |
| Package installation commonly requires user action unless the caller is device owner or affiliated profile owner | [PackageInstaller documentation](https://developer.android.com/reference/android/content/pm/PackageInstaller) | Silent install is not a legitimate target. The correct UX is user-confirmed install/update. |
| Background services are restricted; foreground services require user-visible notification and have launch restrictions | [Android background execution limits](https://developer.android.com/about/versions/oreo/background) | Long builds or backend execution cannot be assumed to continue silently in the background. |
| Flutter installation documentation targets Windows, macOS and Linux host environments, not Android as a build host | [Flutter installation documentation](https://docs.flutter.dev/install) | Compiling Flutter apps on-device is not an officially supported host configuration. Any Android-host Flutter compilation claim is experimental. |
| Android SDK command-line tools are distributed for Windows, macOS and Linux hosts | [Android Studio/SDK downloads](https://developer.android.com/studio) | Android-on-Android builds need architecture-compatible tool substitutions or custom packaging; this is not a normal supported toolchain path. |
| OPFS is quota-limited, origin-private, worker-oriented and deleted when site storage is cleared | [MDN OPFS](https://developer.mozilla.org/en-US/docs/Web/API/File_System_API/Origin_private_file_system), [MDN storage quotas](https://developer.mozilla.org/en-US/docs/Web/API/Storage_API/Storage_quotas_and_eviction_criteria) | Browser persistence cannot be represented as native-equivalent durable storage. |

### 8.2 Capability-by-capability feasibility on Android phones

| Full-stack capability | Current evidence-based classification | Practical path |
|---|---|---|
| Visual no-code editing | **Implemented/verified on Android for current feature scope** | Preserve and migrate incrementally to Flutter. |
| HTML/CSS/JavaScript app authoring | **Implemented/verified within current generated-app scope** | Keep interpreted/template path; it is the most realistic offline mobile development path. |
| Generated HTML execution | **Verified in Android WebView for tested scope** | Retain encapsulated WebView initially; add stricter quotas and bridge controls. |
| SQLite-backed local data | **Implemented/verified through per-project SQLCipher sandboxes** | Preserve existing behavior; shadow in Rust later. |
| Local backend execution | **Proposed** | Prefer embedded in-process runtimes or sandboxed interpreters. Localhost servers may be feasible in limited cases but need lifecycle/network testing. |
| Dependency management for interpreted/web apps | **Proposed/feasible** | Lockfiles, vendored dependency bundles, hash verification and offline cache are realistic. |
| General npm/pip/cargo-style dependency management | **Experimental** | Possible in constrained form, but network-off reproducibility, storage cost, native extensions and execution policy are difficult. |
| Kotlin/Java compilation on device | **Experimental** | Compiler execution may be possible in constrained environments, but memory, time, JDK packaging and Android build-tool architecture are severe obstacles. |
| Flutter compilation on device | **Unsupported by official host toolchain** | Treat as research only. Do not promise. Alternatives: precompiled shells, template composition, HTML/WASM runtime, desktop companion, optional user-provided build device. |
| Android APK resource compilation | **Experimental** | Architecture-compatible `aapt2` and build-tool substitutions are required. Community evidence suggests it can sometimes be done in Termux-like environments, but that is not proof PocketForge can support it reliably or policy-compliantly. |
| APK packaging | **Experimental** | ZIP/package construction is not the hard part; correct resources, dex, native libraries, manifests and signing are. Requires spike evidence. |
| APK signing | **Proposed/feasible in isolation** | Signing algorithms can be implemented with standard libraries, but key custody and user consent UX must be designed carefully. |
| APK installation | **Proposed with mandatory user confirmation** | PackageInstaller can initiate install/update; silent install is not available to ordinary apps. Play distribution imposes additional permission scrutiny. |
| Sandboxed execution of generated apps | **Partially verified for WebView/HTML; proposed otherwise** | WebView and WASM/interpreters are credible. Arbitrary native subprocess execution is constrained. |
| Debugging generated apps | **Proposed** | In-runtime logging, structured errors, snapshots and deterministic replay are realistic. Low-level JDWP/ADB debugging is not generally available to ordinary unrooted apps. |
| Background builds/backend execution | **Constrained/proposed** | Foreground-service UX may support user-visible long-running work, but cancellation, process death, thermal and battery behavior must be tested. |
| Entirely offline full-stack app creation | **Long-term feasible only for constrained architectures** | The first credible target is offline HTML/WASM/SQLite/local-service-style apps, not arbitrary Flutter/Kotlin native compilation. |

### 8.3 Recommended mobile-first product strategy

Do not equate “full-stack” with “compile every native toolchain on the phone”. Define credible tiers:

1. **Tier 1 — offline interactive apps:** HTML/CSS/JavaScript/WebAssembly plus SQLite-backed local persistence and sandboxed runtime.
2. **Tier 2 — offline local-service applications:** application logic packaged as an interpreted/WASM/in-process backend with explicit local ports and lifecycle limits.
3. **Tier 3 — generated source projects:** export standard Flutter/Kotlin/TypeScript/etc. source and manifests for compilation on suitable desktop environments.
4. **Tier 4 — on-device native compilation:** experimental milestone only after `4.2B` proves exactly which toolchains, languages, devices and distribution models can support it.

This sequencing preserves the ultimate objective without promising impossible universal smartphone compilation.

---

## 8A. Android distribution strategy

PocketForge must maintain one codebase with two explicitly configured Android distribution variants. Google Play eligibility is **not assumed**.

| Concern | Google Play configuration | Independent/direct distribution configuration |
|---|---|---|
| Executable/toolchain downloads | Must comply strictly with Play policy: no downloading executable code such as dex/JAR/native `.so` files from outside Play. Interpreted, bundled or policy-compliant components require case-by-case review. | May offer explicitly signed, hash-verified optional toolchain bundles when lawful and technically feasible, with clear provenance and user consent. |
| Package installation | `REQUEST_INSTALL_PACKAGES` is restricted and must be central to declared functionality; approval is uncertain. Installation generally requires user confirmation. | Same Android permission mechanics apply, but independent distribution avoids Play eligibility review. Silent installation remains unsupported. |
| Native compilation | Highest-risk capability. Android `exec` restrictions and Play policy may make arbitrary native toolchains impractical or prohibited. | More flexible policy-wise, but Android `exec`, architecture compatibility, storage, signing and consent constraints still apply. |
| Generated-app execution | Prefer bundled runtimes, WebView/WASM/interpreters and precompiled components distributed with the application. | Same technical sandboxing; optional downloadable components must be signed, verified, versioned and revocable. |
| Feature parity | Capability matrix may legitimately differ from direct distribution. | May expose additional experimental toolchain features only after device evidence exists. |
| Update/provenance model | Play-managed updates plus in-app asset verification where allowed. | Signed releases, reproducible checksums, update verification and rollback documentation are mandatory. |

**Architectural rule:** capability detection is runtime- and distribution-aware. The same codebase must not compile in hidden feature differences; differences are declared in explicit build configuration and surfaced honestly in the capability matrix.

**Required evidence in `4.2B`:** a side-by-side verified matrix for the two configurations covering editing, interpreted execution, backend execution, dependency installation, native compilation, packaging, signing, installation, debugging and updates. Unsupported cells must remain unsupported rather than being hidden by build flags.

**Current primary policy/platform sources to re-check at implementation time:**

- Google Play [Device and Network Abuse policy](https://support.google.com/googleplay/android-developer/answer/16559646?hl=en): Play apps may not self-update outside Play or download executable code such as dex/JAR/`.so` files from outside Play; interpreted code in a VM/interpreter with indirect Android-API access is treated differently.
- Google Play [`REQUEST_INSTALL_PACKAGES` policy](https://support.google.com/googleplay/android-developer/answer/12085295?hl=en): the permission is restricted to apps whose core functionality includes sending/receiving packages and enabling user-initiated package installation, with a declaration requirement.
- Android Developers [dynamic code loading risk guidance](https://developer.android.com/privacy-and-security/risks/dynamic-code-loading): dynamically loaded code is high risk, remote dynamic code often violates Play policy and trusted integrity controls are required where unavoidable.
- AOSP SELinux policy history around app-home `exec`/`execute_no_trans` shows writable app-data executable invocation is intentionally restricted for modern target API levels. Exact behavior must therefore be device-verified rather than inferred from older Termux-style tutorials.

These sources are architectural inputs, not legal advice. Policy must be rechecked against the live documentation during `4.2B` because store enforcement and Android platform behavior change over time.

---

## 8B. Mandatory offline full-stack reference application

`4.2B` must include a small reference application built entirely inside PocketForge Studio. It is a feasibility gate, not a demo claim.

The reference application must demonstrate, after initial asset/toolchain installation and while the device is in airplane mode:

1. visual creation through the no-code/low-code editor;
2. a modification made through a local AI/agent workflow with explicit approval;
3. embedded backend/business logic executing locally;
4. SQLite persistence across restart;
5. sandboxed execution with scoped capabilities;
6. restart and interrupted-operation recovery;
7. encrypted export and reimport;
8. no network access requirement during execution.

The reference application should initially use the most credible offline path — interpreted HTML/JavaScript plus the existing SQLite sandbox or a verified WASM/interpreter runtime — rather than pretending native compilation is already solved.

Native compilation, packaging and signing are investigated **separately** in `4.2B`. They are optional experimental evidence unless a reproducible device matrix proves them. The absence of native compilation does not invalidate the reference application if the executed application path is honestly classified and sandboxed.

## 9. AI and autonomous-agent architecture

### 9.1 Provider-independent model contracts

`AiEnginePort` must cover:

- model discovery and cataloguing;
- installation source and provenance;
- cryptographic hash/signature verification where available;
- license and acceptable-use metadata;
- resource requirements and hardware capability requirements;
- load/unload lifecycle;
- inference, streaming and cancellation;
- seamless model switching without requiring simultaneous loading;
- update and removal;
- engine health and deterministic fallback disclosure;
- crash recovery and partial-download cleanup.

LiteRT-LM remains the first production adapter. llama.cpp, ONNX Runtime, WebGPU and platform-native ML frameworks are candidate optional adapters only after compatibility, package-size, license, security and performance evidence.

### 9.2 Multi-model orchestration

Multi-model orchestration must be resource-aware:

- a workflow declares stages and acceptable model capabilities;
- Rust schedules stage execution;
- models may be loaded and unloaded between stages;
- memory/thermal/battery pressure can downgrade or halt execution;
- deterministic fallback is labeled as deterministic, not as neural inference;
- provenance records identify which model/engine/version actually produced each artifact;
- acceptance requires at least one workflow genuinely executing two distinct local models; router stubs, deterministic simulations or merely selectable model metadata do not satisfy multi-model execution.

### 9.3 Agent permission model

Agents must never grant themselves additional privileges. Permission grants should be explicit, scoped, revocable and auditable.

Proposed approval levels:

| Level | Meaning | Examples |
|---|---|---|
| `observe` | Read-only inspection within project scope | list files, inspect diagnostics, read project spec |
| `propose` | Produce plans/diffs without applying them | generated patch preview, migration plan |
| `apply_low_risk` | Apply reversible project-local changes after approval | edit source files, update non-secret config |
| `execute` | Run constrained commands/tools inside approved sandbox | tests, formatter, local build command |
| `external` | Access network, credentials or cross-project resources | install dependency, call cloud model, export outside device |

Each level requires independent grant and visible revocation. Higher levels do not implicitly include unrelated capabilities.

### 9.4 Agent execution safety

Required mechanisms:

- snapshots before mutation;
- change previews/diffs;
- approval checkpoints;
- cancellation propagation;
- rollback operations;
- crash-recovery journals;
- tool-level resource budgets;
- timeout and output limits;
- audit log containing operation/permission metadata, content-source classifications, tool calls, approvals, snapshot references and outcomes — not raw prompts or content by default;
- explicit separation between trusted system instructions, user instructions, model output and retrieved content.

### 9.4A Agent privacy and audit-data minimization

Agent auditability must not become covert content collection. The default audit record is **metadata-only**: timestamps, operation identity, permission scope, tool/action names, resource consumption, approval state, snapshot/checkpoint references, cancellation state and outcome classification. Raw prompts, file contents, generated diffs, retrieved documents and model responses are not written by default.

Required controls:

- optional encrypted diagnostics for users who explicitly choose detailed troubleshooting;
- configurable retention periods and deletion of expired diagnostic/audit material;
- deterministic secret-redaction fixtures covering API keys, passwords, tokens, private keys and credential-file shapes before any optional content capture;
- expiring permission grants rather than permanent ambient authority;
- visible revocation that prevents future use of a grant;
- cancellation propagation to active inference, tool execution, indexing, downloads and builds at the earliest safe checkpoint, with bounded checkpoint/rollback behavior explicit and tested when immediate interruption is impossible;
- project-scoped audit storage so one project's agent history cannot become another project's context;
- export controls that make clear whether diagnostics are included or excluded.

Privacy acceptance evidence must include redaction failure tests, expiry/revocation tests, cancellation tests and retention-deletion tests. “Encrypted diagnostics” must identify the encryption mechanism and key ownership rather than using encryption as a vague reassurance.

### 9.5 RAG and vector databases

RAG contracts must support:

- ingestion and content provenance;
- chunking strategy versioning;
- embedding model identity;
- dimensions, normalization and preprocessing version;
- per-project vector namespaces;
- deletion of source documents and derived vectors;
- rebuild lineage;
- incompatible-index detection;
- lexical fallback where neural embeddings are unavailable.

The current deterministic feature-hash implementation can remain as an honest baseline adapter, but it must not be represented as neural embeddings. The measurable retrieval, deletion, isolation, rebuild and incompatible-vector acceptance gates are defined in `4.2E`; this section defines the contract shape, not a pass by itself.

### 9.6 Future on-device fine-tuning

`TrainingPort` should define datasets, adapters, checkpoints, hardware capabilities, thermal constraints, cancellation, evaluation, rollback and provenance. Full training-engine implementation remains outside Phase 4.2 unless explicitly approved later.

**Fine-tuning readiness acceptance means only:**

1. versioned dataset/adapter/checkpoint interfaces and ownership rules exist;
2. hardware capability, memory, thermal and cancellation probes are routed through the central scheduler contract;
3. rollback/evaluation/provenance fields are present in the contract and fixture schema;
4. UI/docs label neural fine-tuning unsupported or experimental unless a real engine passes end-to-end evidence;
5. no fake training metrics, adapter files or model-quality claims are produced.

Readiness does **not** require or claim working neural fine-tuning in Phase 4.2.

---

## 10. Security architecture

### 10.1 WebView isolation is high priority

The current generated-app WebView has important positive controls: JavaScript is enabled only because required, network/file/content access is blocked, external navigation is denied, and per-project `.invalid` origins isolate storage. Nevertheless the bridge is powerful.

Required improvements before expansion:

0. **Ordering invariant:** isolation, schema validation, quotas, permission enforcement, audit privacy and rollback/recovery must exist before any expanded generated-code or agent capability is exposed. This applies equally to experimental labs, developer flags and reference workflows; an experiment may reduce scope but may not bypass isolation.

1. remove production test hooks such as checkpoint-testing bridge methods;
2. replace broad implicit authority with explicit schema/capability grants;
3. impose project storage, row-count, payload-size and operation-rate quotas;
4. validate every operation envelope server-side in the host bridge;
5. enforce origin/frame restrictions and consider message-channel bridging where appropriate;
6. add CSP metadata to generated HTML;
7. test renderer death, bridge replay, malformed envelopes, iframe injection and navigation attempts;
8. disclose exactly which capabilities generated apps possess.

Android’s own security documentation warns that JavaScript bridges can be exposed to all frames and that message-channel endpoints need origin validation. This concern is architectural, not cosmetic.

### 10.2 Generated-code and dependency threats

Controls:

- schema allowlists and structured operations rather than arbitrary SQL/bridge invocation;
- no shell interpolation for generated commands;
- offline-first dependency cache with hashes and lockfiles;
- network access disabled by default and explicitly granted per operation;
- dependency provenance and license inventory;
- per-project filesystem roots and typed export namespaces;
- resource quotas and cancellation;
- renderer/process crash recovery.

### 10.3 Cryptographic agility

Cryptographic agility must mean algorithm negotiation, key-version migration and rollback-aware formats. It must not mean inventing cryptography.

Required plan:

1. remove or correct misleading post-quantum production claims;
2. define algorithm identifiers and key-format versions;
3. use vetted implementations only;
4. evaluate standardized ML-KEM/FIPS 203 implementations such as RustCrypto `ml-kem` when a concrete migration need exists;
5. prefer hybrid classical/post-quantum designs only after expert review;
6. retain authenticated encryption and key-rotation tests;
7. label zero-knowledge proof work experimental until a real use case, audited library and threat model exist.

**PQC/ZKP readiness acceptance means only:**

- algorithm/key/ciphertext formats carry versioned identifiers and migration metadata;
- production secret protection uses currently vetted classical algorithms until a standardized PQC implementation is independently verified;
- experimental ML-KEM work, if present, is isolated, clearly labeled and tested against official vectors without being represented as deployed protection;
- ZKP readiness consists of a documented extension point and threat-model placeholder only; no identity, privacy or proof claim is made;
- compatibility tests prove algorithm-version negotiation fails closed for unknown/unsupported versions;
- UI and export documentation cannot display “post-quantum” or “zero-knowledge protected” unless the exact implementation, library, parameters and verification evidence are linked.

Readiness is interface and migration preparedness, not implementation or protection.

### 10.4 Credentials and cloud inference

- cloud inference remains optional and disabled by default;
- credentials never enter ordinary project backups;
- network payloads are disclosed before sending;
- secret redaction is tested;
- vault export, if ever implemented, is separate encrypted export with independent confirmation;
- keys are zeroized where technically possible and hardware backing is honestly disclosed.

---

## 11. Persistence and data integrity strategy

### 11.1 Preservation rule

Existing Kotlin SQLCipher persistence remains the production authority until Rust parity is independently demonstrated.

Rust does not replace validated persistence merely for architectural uniformity. It first receives contracts, golden fixtures and shadow implementations. A cutover requires equivalent or better evidence.

### 11.2 Data ownership map

| Data class | Owner | Portability posture |
|---|---|---|
| Project metadata | SQLite authoritative store | portable in project backup |
| Project source/workspace files | scoped filesystem | portable with deterministic paths and conflict handling |
| User application records | per-project SQLite databases | portable only when user selects records inclusion |
| Editor drafts/ownership | existing validated store | must survive migration exactly |
| Operation/pending-operation ledger | SQLite | exactly-once semantics must be preserved byte-semantically |
| Model metadata/provenance | SQLite registry | portable metadata; binaries separately exportable or re-downloadable |
| Model binaries | scoped filesystem | explicit export/import due size and licensing |
| RAG source documents | project-owned files/records | portable if user chooses and owns them |
| Vector indexes | derived local data | generally rebuildable; export only with complete compatibility metadata |
| Credentials | encrypted vault | excluded from ordinary backups; separate explicit export only if approved |
| Fine-tuning datasets/adapters/checkpoints | scoped files plus metadata registry | explicit versioned bundles |
| Build artifacts/caches | scoped filesystem | normally rebuildable and excluded |
| Recovery journals | local operational state | not portable user data; safely reconstructable/discardable |

### 11.3 SQLite position

SQLite remains the authoritative structured local database. No contrary evidence exists. Large binary artifacts do not belong in relational rows merely because SQLite can store blobs; use scoped files plus metadata.

### 11.4 Browser persistence

Browser persistence is not native-equivalent:

- OPFS is origin-private and optimized for worker use;
- synchronous access is worker-only;
- quotas apply;
- best-effort data can be evicted under storage pressure;
- clearing site data deletes OPFS;
- persistent storage is requestable but not guaranteed.

Therefore Web must support explicit export prompts, storage-pressure detection and honest durability labels. SQLCipher availability in browser/WASM must not be assumed; if unavailable or unverified, application-level encryption or another verified scheme must be designed separately.

---

## 12. Platform capability matrices

Android, Linux, Windows and Web are the Phase 4.2 acceptance targets. iOS and macOS are **not** implementation commitments in this phase, but the adapter/port boundaries, Flutter UI and Rust core must avoid design choices that would make later iOS/macOS adoption impossible.

### 12.1 Current verified matrix

| Capability | Android | Linux | Windows | Web |
|---|---|---|---|---|
| Run PocketForge Studio | **Verified in emulator CI for Android app** | Unsupported | Unsupported | Unsupported |
| Develop applications inside Studio | **Implemented and partially verified for current no-code/source workflows** | Unavailable because Studio absent | Unavailable because Studio absent | Unavailable because Studio absent |
| Develop applications for Android/Linux/Windows/Web targets | Partially implemented through project/export templates; target-specific verification incomplete | Unavailable | Unavailable | Unavailable |
| Compile generated web/WASM artifacts locally | Unsupported inside Studio; generated HTML is interpreted rather than compiled | Unsupported because Studio absent | Unsupported because Studio absent | Unsupported |
| Compile generated native/mobile artifacts locally | Unsupported inside Studio | Unsupported because Studio absent | Unsupported because Studio absent | Unsupported |
| Execute generated web/HTML applications | **Verified for tested WebView scope** | Not verified | Not verified | Unofficial/localStorage only; not a supported target |
| Execute generated native Flutter applications | Generated source compiles in external CI; on-device generated Flutter runtime not verified | Not verified | Not verified | Not verified |
| Export source and portable project data | Implemented/verified for tested export paths; format completeness continues in Phase 4.1/4.2 evidence | Unavailable | Unavailable | Unavailable |
| Export installable/deployment artifacts | Unsupported as an automated Studio capability | Unsupported | Unsupported | Unsupported |
| Deploy/install generated applications | Unsupported; no silent APK install capability | Not applicable | Not applicable | Not applicable |
| Offline operation | Implemented for core local workflows | Not applicable | Not applicable | Not verified |

### 12.2 Target matrix after Phase 4.2H

| Capability | Android | Linux | Windows | Web |
|---|---|---|---|---|
| Run PocketForge Studio | Target: verified Flutter shell preserving Android behavior | Target: verified desktop build | Target: verified desktop build | Target: verified browser build within browser constraints |
| Develop applications inside Studio | Target: verified visual/no-code and source workflows | Target: verified | Target: verified | Target: verified for browser-safe workflows |
| Compile generated web/WASM artifacts locally | Target where verified; interpreted/WASM-first | Target where toolchains installed | Target where toolchains installed | Target through browser-compatible build/export service model; no native process assumption |
| Compile generated native/mobile artifacts locally | Experimental; only after `4.2B` physical evidence | Target where toolchains installed and licensed | Target where toolchains installed and licensed | Unsupported for native toolchains unless a user-provided external builder is explicitly configured |
| Execute generated web/WASM applications | Target: sandboxed WebView/WASM/interpreters verified | Target: sandboxed web/WASM runtime | Target: sandboxed web/WASM runtime | Target: browser sandbox only |
| Execute generated native applications | Restricted/experimental; requires explicit OS/policy evidence | Target: scoped native execution with quotas | Target: scoped native execution with quotas | Unsupported |
| Export source and portable project bundle | Target: verified | Target: verified | Target: verified | Target: verified download/export with OPFS/durability disclosure |
| Export installable/deployment artifacts | Target: artifact generation only where compilation evidence exists | Target: platform packages where toolchains verified | Target: platform packages where toolchains verified | Target: downloadable web bundle; native packages unsupported |
| Deploy/install generated applications | APK install only through user-consent/system installer where policy permits | Target: user-managed local execution/installer | Target: user-managed local execution/installer | Target: static hosting/PWA export where browser supports it |
| Develop applications *for* Android/Linux/Windows/Web targets | Target matrix must distinguish target platform from host capability | same | same | same |
| Offline operation | Target: core workflows verified with zero unexpected network use | Target: verified | Target: verified | Target: verified after initial asset caching, subject to browser eviction/durability limits |

“Develop for a target” and “compile/deploy for that target” are separate rows intentionally: editing an Android application on Linux is not evidence that Linux can compile or install an Android artifact. Rows must remain **Unsupported** until runtime evidence exists. Deployment to stores or external hosting is a distribution/export capability, not silent proof of local compilation.

### 12.3 Target host-by-artifact matrix after Phase 4.2H

Legend: **T** = intended verified target if evidence passes; **E** = experimental/restricted and acceptable only with explicit evidence; **U** = unsupported; **X** = export/transfer only rather than local deployment. These are acceptance targets, not current claims.

| Studio host | Android artifact | Linux artifact | Windows artifact | Web artifact |
|---|---|---|---|---|
| Android | develop T; compile E; execute generated web T / native E; deploy E with user consent | develop T; compile U; execute U; deploy X | develop T; compile U; execute U; deploy X | develop T; package HTML/WASM T; execute T in sandbox; deploy static export T |
| Linux | develop T; compile T when Android SDK/toolchain is installed; execute T on emulator/device; deploy X/device install workflow | develop T; compile T; execute T in sandbox; deploy T | develop T; compile E cross-platform only if proven; execute E; deploy X | develop T; compile/package T; execute T in browser/runtime sandbox; deploy static export T |
| Windows | develop T; compile T when Android SDK/toolchain is installed; execute T on emulator/device; deploy X/device install workflow | develop T; compile E cross-platform only if proven; execute E; deploy X | develop T; compile T; execute T in sandbox; deploy T | develop T; compile/package T; execute T in browser/runtime sandbox; deploy static export T |
| Web | develop within browser constraints T; compile U locally; execute U natively; deploy X/source export only | develop within browser constraints T; compile U locally; execute U natively; deploy X/source export only | develop within browser constraints T; compile U locally; execute U natively; deploy X/source export only | develop T; package browser bundle T where tooling supports it; execute T in browser sandbox; deploy download/static export T |

H.1–H.5 acceptance must convert every **T/E/U/X** cell into verified, experimental or unsupported evidence. A cell marked **T** here is a requirement candidate, not permission to claim support before measurement.

---

## 13. Hidden dependencies, architectural gaps and unnecessary complexity

### 13.1 Hidden dependencies

1. **FRB web deployment** requires WASM build tooling and cross-origin isolation headers; static hosting must support COOP/COEP.
2. **Pigeon does not connect Kotlin directly to Rust**; it connects Flutter to platform code. Host-capability orchestration needs careful async callback design.
3. **UniFFI plus FRB can become double binding complexity** if adopted without a demonstrated direct Kotlin/Rust need.
4. **sqflite platform support is not uniform** across every desktop target; desktop Flutter SQLite may require a different adapter such as FFI-based SQLite.
5. **SQLCipher availability differs by platform**; Android SQLCipher evidence does not imply browser/WASM support.
6. **LiteRT-LM is mobile-centric**; desktop/web AI execution may need llama.cpp, ONNX Runtime, WebGPU or platform-native adapters.
7. **WebView is Android-specific**; Linux/Windows/Web generated-app runtimes require separate implementations or a portable web-runtime layer.
8. **Generated dependency manifests can hide supply-chain risk** even when no network is used during editing.
9. **Signing keys introduce long-term custody responsibilities**; losing or leaking keys affects update trust.
10. **Android background work depends on OEM behavior**, battery optimization and foreground-service policy, not merely API-level documentation.

### 13.2 Architectural gaps

- no canonical project format versioned independently of UI implementation;
- no complete portability bundle covering models, RAG, adapters and credentials policy;
- no central resource scheduler across inference/build/indexing/training;
- no agent permission model;
- no toolchain provenance model;
- no unified error taxonomy across FFI boundaries;
- no architecture tests preventing UI→database or generator→entity coupling;
- no reproducible startup/UI/package-size baseline;
- no cross-platform generated-app runtime contract.

### 13.3 Unnecessary-complexity risks for a solo developer

| Risk | Why it is dangerous | Control |
|---|---|---|
| Adopting FRB + UniFFI + JNI + handwritten channels simultaneously | Four binding systems multiply maintenance and debugging | FRB primary; Pigeon for platform capabilities; UniFFI only when proven necessary |
| Porting all Compose UI before validating Rust contracts | Large risky rewrite | Flutter vertical slice behind internal flag |
| Rewriting persistence early | Threatens validated data integrity | Shadow-first migration and independent parity evidence |
| Supporting too many toolchains immediately | Explodes CI and security surface | One credible mobile runtime tier plus one desktop toolchain first |
| Adding Go services | Another runtime and deployment burden | No Go unless standalone tool justification is documented |
| Implementing training/PQC/ZKP now | Distracts from core migration and invites false claims | Interfaces and experiment labels only |
| Supporting every platform in one milestone | High failure risk | Independent platform gates in `4.2H` |
| Turning contracts/scheduling into framework infrastructure | High solo-maintenance burden | Plain versioned data contracts, small validators and an in-process scheduler; no service mesh or schema framework |

---

## 14. Milestone roadmap

### Dependency overview

```text
Phase 4.1 formal acceptance
            │
            ▼
4.2A Architecture foundations, security hygiene and CI
            ├─────────────────────────────┐
            ▼                             ▼
4.2B.1 Android toolchain/distribution     4.2C Rust domain contracts,
feasibility spike                         schemas and parity fixtures
            │                             │
            │                             ├───────────────┬────────────────┐
            │                             ▼               ▼                ▼
            │                        4.2D Flutter      4.2E AI engine,   4.2G Persistence
            │                        vertical slice    RAG, vectors,     shadow verification
            │                             │            switching and     (after C; may run
            │                             │            multi-model        in parallel)
            │                             │            execution
            │                             │               │
            │                             │               ▼
            │                             │          4.2F Agent permissions,
            │                             │          privacy and execution
            │                             │          isolation
            │                             │               │
            └───────────────┐             └───────┬───────┘                │
                            ▼                     ▼                        │
                            4.2B.2 Offline reference-application           │
                            implementation and final B acceptance          │
                                            │                              │
                                            └───────────────┬──────────────┘
                                                            ▼
                                            4.2H Cross-platform validation
                                            and final acceptance
```

The alphabet is a work-breakdown label, not a strict completion order. `4.2B.1` feasibility research starts after `4.2A` and may run in parallel. The mandated offline reference application cannot honestly be completed there because it requires visual creation (`4.2D`), real local AI execution (`4.2E`) and approved/sandboxed agent modification (`4.2F`). Therefore `4.2B.2` final reference-application acceptance is explicitly downstream of `4.2D`–`4.2F`. `4.2G` depends on Phase 4.1 acceptance and `4.2C`; it may run in parallel with `4.2D`–`4.2B.2` once contracts exist, but `4.2H` requires every preceding milestone including complete `4.2B` and `4.2G`.

**Security-before-capability rule:** no expanded agent or generated-code capability — including an experimental or developer-flagged workflow — may be exposed to users until the applicable `4.2F` isolation, permission, audit, quota and recovery gates pass. A feature flag may hide work in progress; it must never substitute for isolation.

---

### 4.2A — Architecture foundations and CI

**Purpose:** create the durable repository and decision skeleton without changing user behavior.

**Dependencies:** formal Phase 4.1 acceptance.

**Deliverables:**

- monorepo layout for apps, core, platform adapters, generated runtimes, toolchain plugins, docs and test harnesses;
- Rust core crate with no production authority yet;
- FRB proof-of-life across Android, Linux, Windows and Web builds;
- Pigeon proof-of-life for Android capability endpoints;
- explicit decision not to use UniFFI unless a documented direct Kotlin/Rust need emerges;
- architecture decision records for binding, persistence, runtime, AI, toolchain, crypto and platform boundaries;
- dependency ownership map and architecture lint/test rules;
- documentation reconciliation for stale Phase 4.1 contradictions;
- immediate security hygiene: production WebView test checkpoint hooks removed or verifiably excluded from release builds;
- dependency provenance, lockfile/hash/license/SBOM inventory rules;
- reproducible-build comparison harness and nondeterminism inventory;
- offline network-isolation test harness conventions;
- reproducible benchmark harness skeleton.

**Acceptance criteria:**

- exact base SHA and Phase 4.1 merge SHA recorded;
- no user-facing behavior change;
- architecture checks fail when UI imports database/entity internals or when Dart/Kotlin duplicates prohibited domain modules;
- release APK contains no production test checkpoint bridge hook;
- FRB/Pigeon proof-of-life is executed, not merely compiled;
- Web proof includes required COOP/COEP/WASM deployment notes or is marked unsupported;
- dependency inventory has pinned provenance or explicitly documented exceptions;
- the reproducible-build harness either demonstrates identical/normalized output for the selected baseline artifact or records concrete nondeterminism as an unresolved release-confidence limitation;
- offline network-isolation harness can distinguish predeclared network use from unexpected connections;
- no mandatory Node.js service, Go service or cloud dependency introduced.

**Tests:**

- build tests on Android, Linux, Windows and Web CI where feasible;
- FFI smoke tests with cancellation and malformed input;
- dependency-boundary tests;
- documentation consistency checks.

**Benchmarks:**

- baseline package size, cold startup and memory recorded before integration;
- binding call overhead measured with simple synchronous and async round trips.

**Rollback:**

- the new architecture is additive and can be removed without touching accepted data formats;
- no schema migration occurs in this milestone.

---

### 4.2B — Offline Android toolchain feasibility and reference application

**Purpose:** determine what smartphone-based offline development can actually mean before promising it, then prove the supported meaning with one real reference application.

**Dependencies:**

- `4.2B.1` toolchain/distribution feasibility depends only on `4.2A` and may run in parallel;
- `4.2B.2` reference-application implementation depends on `4.2B.1` feasibility evidence, `4.2D` for visual creation, `4.2E` for genuine local AI execution and `4.2F` for approval, permission and sandbox boundaries;
- `4.2B` is not complete until both B.1 and B.2 are complete.
- B.2 may use the accepted Kotlin/SQLCipher production persistence authority through a narrow capability adapter; it does **not** require or imply Rust persistence cutover. `4.2G` independently evaluates any future authority transfer.

**B.1 feasibility deliverables:**

- device matrix covering representative physical RAM/storage/API/chipset tiers;
- measured feasibility report for interpreted HTML/WASM execution, local backend execution, dependency resolution, packaging, signing and installation;
- explicit analysis of Android `execve` restrictions, Play policy, foreground-service limits, PackageInstaller consent and OEM battery behavior;
- prototype evidence for at most one carefully chosen compilation path, if any;
- practical alternative architectures when native compilation is not credible.

**B.2 reference-application deliverables:**

- the mandatory offline full-stack reference application described in §8B;
- visual creation through the target Studio workflow;
- a local AI/agent modification with preview and explicit approval;
- embedded backend logic, SQLite persistence, sandboxed execution and restart recovery;
- export/reimport evidence;
- airplane-mode operation after initial asset installation, with network-isolation evidence;
- separate native compilation, packaging and signing investigation results.

**Acceptance criteria:**

- every capability is classified Implemented/Verified/Proposed/Experimental/Unsupported;
- no support claim is based on compilation alone;
- at least one physical Android device result is recorded for the reference application and each critical OS-restriction experiment; emulator results may supplement but cannot replace that physical evidence;
- distribution-policy constraints are documented separately for Play distribution and direct distribution;
- the report identifies minimum hardware/storage requirements rather than implying universal phone support;
- the reference application passes visual creation, local AI modification approval, embedded logic, SQLite persistence, sandbox execution, restart recovery, export/reimport and airplane-mode checks;
- network-isolation validation records zero unexpected outbound connections during the supported offline workflow;
- compilation, packaging and signing outcomes are reported separately and are not silently substituted for the interpreted reference path;
- expanded agent/generated-code capabilities remain disabled or inert until the applicable `4.2F` security gates pass.

**Tests:**

- process termination and thermal/battery-pressure tests;
- storage-pressure tests;
- package install user-consent flow tests;
- offline reproducibility tests;
- airplane-mode plus monitored-network isolation tests;
- physical-device regression tests on at least one constrained and one reference device where available;
- policy compliance review.

**Benchmarks:**

- build/package duration per project size;
- peak memory/RSS;
- temporary storage;
- battery/thermal impact;
- success rate across interruption/cancellation.

**Rollback:**

- research prototypes are isolated behind developer flags and are not product commitments;
- unsupported outcomes result in explicit matrix rows, not hidden workarounds.

---

### 4.2C — Rust domain contracts and parity

**Purpose:** move authoritative domain semantics into Rust contracts without changing production persistence authority.

**Dependencies:** `4.2A`.

**Deliverables:**

- canonical `project-format/v1` defining project identity, ownership, versioning, required tables/files, generated artifacts, portability rules and migration metadata independently of UI implementation;
- `AppSpecification` v2 schema with versioning and forward-compatible extension rules;
- `portable-bundle/v1` manifest defining exactly what travels in export/reimport, what is excluded, integrity hashes, ownership metadata and credential separation;
- machine-readable generated interface schemas for host bridges, capability grants, AI engine manifests, RAG/vector-index manifests, toolchain manifests, operation envelopes and error envelopes;
- ownership model for projects, records, files, models, vectors, credentials, artifacts and caches;
- operation/pending-operation envelope contract matching the Phase 4.1 exactly-once semantics;
- permission envelopes for agents, generated apps and toolchains;
- `ResourceSchedulerPort` contract for workload classes, estimates, priority, cancellation, admission and platform resource signals;
- unified error taxonomy across FFI boundaries;
- golden fixtures generated from accepted Kotlin behavior;
- compatibility rules for additive fields, breaking version increments, unknown-field handling, downgrade refusal and migration provenance;
- Rust contract implementation with no production cutover.

Schema canonicalization must remain simple: versioned JSON/data contracts plus small Rust validators and golden fixtures. Do not introduce a schema framework, code-generation ecosystem or service mesh merely to satisfy versioning.

**Acceptance criteria:**

- zero mismatches on golden contract corpus;
- exact serialization/deserialization compatibility for selected fixtures;
- every canonical schema carries an explicit integer or semantic version, producer, minimum reader and migration/compatibility rule;
- malformed input, unknown versions and duplicate operations fail closed;
- unknown additive fields preserve or reject data according to documented schema rules, never silently corrupt it;
- no panics cross FFI;
- all business decisions trace to Rust unit/contract tests, not Dart/Kotlin copies;
- project-format, portable-bundle and generated-interface fixtures round-trip across at least two platform implementations before being called portable.

**Tests:**

- property/fuzz tests for specs and operation envelopes;
- schema-version golden tests, unknown-field tests and malformed-version tests;
- compatibility tests using real exported project fixtures;
- cross-platform export/reimport fixture exchange;
- mutation tests for ownership and permission rules;
- FFI cancellation/crash tests.

**Benchmarks:**

- validation and serialization overhead versus Kotlin baseline;
- memory per large project spec and operation batch.

**Rollback:**

- Kotlin remains authoritative;
- Rust artifacts can be removed without user-data impact.

---

### 4.2D — Flutter functional vertical slice

**Purpose:** prove the Flutter/Rust backbone with a real but narrow user workflow, including the minimum visual creation/editing surface needed by the offline reference application.

**Dependencies:** `4.2A`, `4.2C`.

**Deliverables:**

- internal Flutter shell behind a feature flag;
- project list/detail surface driven by Rust through FRB;
- minimal visual block creation/editing workflow sufficient to create the reference application honestly rather than bypassing the visual builder;
- one low-risk write or workflow path selected for parity;
- Android capability adapter using Pigeon;
- English/French strings for the vertical slice;
- accessibility baseline for navigation, focus, semantics and contrast.

**Acceptance criteria:**

- no domain logic duplicated in Dart;
- Flutter shell behavior matches the Kotlin behavior for the selected workflow;
- the minimal visual creation path can actually produce the reference-application starting blueprint without direct database or file manipulation;
- Compose remains released default until broader parity;
- vertical slice survives process death/restart in tested scope;
- localization and accessibility are not regressed in the slice.

**Tests:**

- Flutter widget/integration tests;
- FRB round-trip and cancellation tests;
- Android instrumented tests;
- screenshot/accessibility checks;
- golden parity tests against existing repository fixtures.

**Benchmarks:**

- cold startup delta versus existing Android app;
- frame/render interaction latency;
- memory and package-size delta.

**Rollback:**

- feature flag off returns to existing Compose app;
- no irreversible migration in this milestone.

---

### 4.2E — AI engine abstraction

**Purpose:** decouple model management and inference from Android-specific implementation without reducing current LiteRT capability.

**Dependencies:** `4.2C`.

**Deliverables:**

- `AiEnginePort` contract and versioned model metadata;
- LiteRT-LM adapter preserving verified download, hash validation, cancellation, streaming and GPU/CPU fallback behavior;
- model provenance registry including hash, license, source, engine, format and resource requirements;
- deterministic fallback disclosure contract;
- resource-aware model loading/switching implementation;
- `RagPort` implementation contract covering ingestion, chunking, embedding identity, namespaced vector indexing, retrieval, deletion and rebuild;
- vector-index manifest and isolation implementation;
- `ResourceSchedulerPort` implementation for AI/RAG/indexing workloads;
- genuine multi-model orchestration workflow using at least two distinct local models.

**Acceptance criteria:**

- existing LiteRT workflows pass parity tests;
- fallback output is visibly labeled deterministic rather than model-generated;
- unsupported engines are absent or experimental, never implied;
- cancellation propagates across FFI and platform layers;
- model install failure leaves no corrupt partially registered model.

**Tests:**

- download interruption/corruption/hash mismatch;
- load/unload/reload and switching;
- cancellation during streaming;
- memory-pressure behavior;
- provenance tampering.

**Benchmarks:**

- time to first token where applicable;
- tokens/sec or engine-appropriate throughput;
- peak memory/RSS;
- load/unload latency;
- battery/thermal impact on sustained inference.

**Rollback:**

- existing Kotlin LiteRT runtime remains authoritative until parity passes;
- engine abstraction can ship disabled without changing user behavior.

#### Measurable AI, RAG, vector and scheduling gates for `4.2E`

These are mandatory `4.2E` completion gates, not optional future aspirations. Exact latency/throughput numbers are pre-registered from the device-class baselines in `4.2A`; correctness and isolation gates below are already numerical.

| Capability | Required deliverable | Required tests | Measurable acceptance gate |
|---|---|---|---|
| Local RAG | `RagPort` covering ingestion, provenance, chunking, embedding identity, indexing, retrieval, deletion and rebuild | golden corpus ingestion/retrieval, malformed/corrupt content, deletion, rebuild interruption, provenance tampering | at least a 100-document/1,000-chunk representative fixture; golden top-5 recall at or above the pre-registered threshold (minimum 90% on the fixture); 100% of deleted source identifiers absent from derived chunks/vectors after deletion; rebuild either completes atomically or restores the prior usable index |
| Vector database isolation | versioned vector-index manifest binding project, embedding model, dimension, normalization/preprocessing version and storage backend | cross-project probes, model/dimension mismatch, duplicate ingestion, export/reimport or rebuild comparison | 100% rejection of incompatible vector-space mixing; zero cross-project retrieval hits in negative probes; every vector row/object traceable to exactly one project namespace and embedding schema version |
| Central resource scheduling | `ResourceSchedulerPort` contract in `4.2C`; Rust-owned implementation for inference/RAG/indexing in `4.2E`; build/toolchain and backup adapters integrated as those real capabilities appear, with final cross-workload validation in H.5 | concurrent inference/index/resource-worker stress, cancellation, low-memory pressure, thermal/battery signal absence, starvation/deadline tests; H.5 repeats with real build/toolchain workloads where supported | configured heavy-work concurrency is never exceeded in stress runs; 100% of cancellable jobs reach terminal cancelled/completed/failed state with no leaked worker after cancellation; no deadlock or unbounded queue growth in the stress matrix; user-visible editing and data-integrity work have documented priority and are never starved in the tested schedule; scheduler tests may use controlled resource-consuming workers for pressure but cannot claim build/toolchain support until real toolchain workloads pass |
| Model switching | real load/unload/reload/switch implementation across at least two locally installed models with provenance | switch during idle and active generation, cancellation during switch, memory-pressure failure, corrupt/incomplete model | 100% of routed outputs carry the actual executing model identity; no response is attributed to an unloaded or fallback model; post-switch retained memory stays within the pre-registered tolerance for the device class; failed switch leaves previous or explicit no-model state, never a hidden partial model |
| Genuine multi-model execution | orchestration of at least two distinct real local models in a multi-step workflow, serialized or resource-permitting concurrent | chained inference, role separation, cancellation, resource contention, provenance and fallback-label tests | at least one end-to-end workflow executes two distinct real models locally and records both genuine inference identities; simultaneous loading is optional and resource-gated, but sequential execution must still be genuine; deterministic/router stubs are visibly labeled and cannot satisfy this gate |

If the physical device cannot support two useful models concurrently, the correct outcome is a documented resource limit with serialized orchestration — not a simulation of parallel execution.

---

### 4.2F — Agent permissions and execution isolation

**Purpose:** establish the safety and execution boundary for future autonomous coding agents.

**Dependencies:** `4.2E` for AI execution abstraction; benefits from `4.2B` feasibility results.

**Deliverables:**

- `AgentPort` with approval levels, revocable grants and scoped capabilities;
- snapshots, diffs/change previews, approval checkpoints, cancellation, rollback and recovery journals;
- audit-event schema classifying instruction/source/output involvement by metadata type while excluding raw system instructions, user instructions, retrieved content and model output by default;
- privacy controls: metadata-only auditing by default, optional encrypted diagnostic payloads, configurable retention, deterministic secret redaction, expiring grants, revocation and cancellation of active operations;
- generated-app/tool execution isolation policy;
- WebView hardening milestone: schema/capability allowlists, quotas, origin/frame validation, CSP and renderer-recovery design. Production test hooks should already have been removed in `4.2A`; this milestone proves the deeper isolation model.

#### Audit privacy and project-isolation contract

| Audit/diagnostic data class | Default behavior | Opt-in diagnostic behavior | Isolation/retention rule |
|---|---|---|---|
| Operation identity, timestamps, actor type, permission scope, action/tool names, approval state, cancellation/revocation state, outcome classification and resource consumption | recorded as metadata | recorded as metadata | project-scoped; retention-configurable; deletion removes only the selected project scope |
| Prompts, file contents, generated diffs, retrieved documents, model responses and secrets | not written | may be written only inside explicitly enabled encrypted diagnostic bundles after user disclosure | encrypted at rest, key ownership documented, secret redaction applied before capture, retention-limited, export inclusion explicit |
| Security/approval events needed for accountability | metadata recorded even when diagnostics are off | same metadata plus optional encrypted detail | cannot be disabled silently; retention floor/ceiling documented |
| Cross-project context or agent history | forbidden | forbidden unless the user explicitly exports/imports it as data | one project's audit/context must never become another project's retrieval context |

Redaction must be deterministic and fixture-tested before diagnostics can be enabled. Encryption claims must name the algorithm/key owner; “encrypted” alone is not evidence. Cancellation and revocation events are themselves metadata and must survive diagnostic deletion requests so users can verify that revocation happened.

**Acceptance criteria:**

- agents cannot mutate their own grants;
- revocation stops future actions, cancellation interrupts active operations at the earliest safe checkpoint, and both are reflected in audit logs; if immediate interruption is impossible, the bounded checkpoint/rollback behavior is explicit and tested rather than silently uncancellable;
- audit logs contain metadata only by default, remain project-isolated and pass automated secret-redaction fixtures;
- encrypted diagnostics are opt-in, retention-limited, export-explicit and accompanied by key-ownership disclosure;
- every mutation has a rollback path or is explicitly marked non-rollback with user confirmation;
- crash recovery cannot apply partial unapproved changes as if approved;
- production release build contains no test checkpoint bridge hooks;
- WebView malicious-input suite passes.

**Tests:**

- prompt-injection fixtures;
- privilege-escalation attempts;
- audit content-exclusion, redaction-failure, retention-expiry/deletion and cross-project leakage fixtures;
- approval/cancellation race tests;
- crash during checkpoint/commit;
- malformed bridge envelopes and replay;
- filesystem traversal/archive extraction fixtures;
- resource-exhaustion tests.

**Benchmarks:**

- audit/logging overhead;
- snapshot/rollback time and storage;
- runtime memory under constrained quotas.

**Rollback:**

- agent system ships disabled by default;
- existing non-agent workflows remain unchanged;
- permission database/versioned grants can be reset without deleting project data;
- if any isolation gate fails, expanded capabilities are absent or inert rather than merely hidden behind an experimental label.

---

### 4.2G — Persistence shadow verification

**Purpose:** prove whether Rust can coordinate persistence with equivalent or better reliability before any authoritative cutover.

**Dependencies:** formal Phase 4.1 acceptance, `4.2C`.

**Deliverables:**

- Rust shadow implementation of migration coordination, operation ledger validation, backup manifest planning and restore planning;
- a durable writer-authority state machine proving single-writer enforcement: exactly one production writer authority is active at any time, shadow writers are non-authoritative and feature/cutover state survives restart;
- transactional cutover design with a durable pre-cutover checkpoint, explicit cutover transaction or compensating transaction where a single transaction cannot span all stores, post-cutover validation and crash-consistent rollback;
- backward-compatibility readers for accepted backups v1/v2/v3, current live projects, operation envelopes and migration metadata;
- byte-level and semantic comparison against accepted Kotlin behavior;
- corruption, interruption, WAL, process-death and concurrency matrices;
- data-compatibility evidence for backups v1/v2/v3 and current project fixtures;
- explicit human-authorization record design: production authority may transfer to Rust only after a named human approval references the exact go/no-go evidence and SHA;
- explicit go/no-go report for production cutover.

**Acceptance criteria:**

- zero unexplained divergence on golden and adversarial fixtures;
- single-writer invariant holds in 100% of concurrency/restart/cutover chaos tests; dual-authoritative writes are impossible rather than merely unlikely;
- interrupted operation recovery matches or improves existing behavior;
- crash-injection before, during and after cutover converges either to the old authority with intact data or the new authority with validated data — never an ambiguous split-brain state;
- rollback restores Kotlin authority without destructive downgrade and preserves data written before the failed cutover according to the compatibility contract;
- old backups/projects remain readable after cutover and rollback;
- production authority transfer requires explicit human authorization recorded with SHA/evidence; tests must prove no automatic cutover occurs from CI success alone;
- memory measurement method captures both during-operation peak and post-operation retention;
- no weakening of existing assertions;
- rollback path demonstrated by test, not prose.

**Tests:**

- WAL commit and checkpoint interruption;
- process death before/during/after restore inventory validation;
- corrupted backup and tampered ciphertext;
- duplicate/replayed operation acknowledgement loss;
- concurrent writers/readers;
- storage-full and filesystem-error injection;
- migration downgrade/forward-compatibility review;
- single-writer fencing under process death, clock/order anomalies and concurrent startup;
- transactional cutover/rollback crash matrix at every durable state transition;
- backward-compatibility reads before and after rollback.

**Benchmarks:**

- backup/restore duration;
- peak RSS/PSS/live heap during operation;
- retained memory after operation;
- temporary storage amplification;
- database size and compaction behavior.

**Rollback:**

- Kotlin remains production authority unless the go/no-go report approves cutover;
- feature flag or reversible routing returns to Kotlin path;
- no destructive schema downgrade is required.

---

### 4.2H — Cross-platform implementation, regression and final acceptance

`4.2H` is subdivided so platform support is earned independently instead of being implied by compilation.

#### H.1 — Android integration and acceptance

**Purpose:** complete the Android migration path first because it is the existing verified product platform.

**Deliverables:** Android Flutter shell integration, Pigeon capability adapters, Kotlin adapter minimization, Android lifecycle/background/permission evidence, distribution-aware capability matrix and Android regression suite.

**Acceptance:** existing projects/backups/drafts survive; offline operation passes with zero unexpected network use for supported offline workflows; constrained/reference physical-device evidence exists for user-ready mobile claims; Play and independent-distribution matrices are separately verified; accessibility and English/French localization are preserved; exact Android CI evidence is linked to the final SHA.

#### H.2 — Linux implementation and validation

**Purpose:** implement and validate the Linux desktop host using the same Rust core and Flutter UI.

**Deliverables:** Linux build, filesystem/process/secure-storage adapters, SQLite behavior validation, local AI/toolchain capability matrix and offline workflow tests.

**Acceptance:** Linux capabilities are independently verified; unsupported toolchains or engine acceleration remain explicit; project exchange with Android fixtures passes both directions.

#### H.3 — Windows implementation and validation

**Purpose:** implement and validate the Windows desktop host without assuming Linux behavior.

**Deliverables:** Windows build, path/filesystem/process/secure-storage adapters, antivirus/permission constraint notes, SQLite validation and offline workflow tests.

**Acceptance:** Windows-specific path, locking, process and security behavior is tested; project exchange passes; unsupported capabilities remain explicit.

#### H.4 — Web implementation and validation

**Purpose:** implement the browser version only within honest browser constraints.

**Deliverables:** Flutter web build, Rust/WASM proof where feasible, OPFS persistence adapter, browser runtime isolation, storage-quota/eviction behavior, COOP/COEP/deployment notes and browser capability matrix.

**Acceptance:** browser persistence is labeled browser-scoped and eviction-prone where applicable; export is prominent; no native-equivalent process, filesystem, background or durable-storage claim is made; offline behavior after initial asset caching is tested where supported.

#### H.5 — Cross-platform regression and final acceptance

**Purpose:** validate the integrated architecture and produce final acceptance evidence.

**Deliverables:** final verified platform capability matrix, architecture comparison, full regression/performance report, security/data-compatibility assessment, final threat-model review, exact final SHA/CI evidence, rollback instructions, known limitations and acceptance checklist.

**Acceptance:** existing projects, records, drafts, backups, proposals, localization and editor behavior are preserved; architectural boundaries are verified; no unsupported capability is simulated; no mandatory cloud/runtime dependency exists; browser and distribution differences are explicit; dependency provenance/SBOM and reproducible-build evidence are complete or unresolved nondeterminism is an explicit blocker; final CI evidence corresponds exactly to the final SHA.

**Tests across H.1–H.5:** platform end-to-end tests, migration/rollback, FFI/native/WASM, security regression, offline operation, cancellation/interruption/process death, accessibility/localization and cross-platform fixture exchange.

**Rollback:** each platform can ship independently behind explicit capability flags. Unsupported rows remain unsupported rather than forcing a false universal claim.

---

## 15. Benchmark framework

Benchmarks must be reproducible, revision-linked and established **before** implementation comparisons. Hard numbers are mandatory acceptance inputs; relative regression language alone is insufficient.

### Device classes

| Class | Definition | Purpose |
|---|---|---|
| Android constrained physical | physical device with 2–4 GB RAM, limited free storage and recorded API/ABI/chipset | Minimum credible mobile experience; absence blocks user-ready mobile acceptance. |
| Android reference physical | current mid-range physical device with roughly 6–8 GB RAM and recorded API/ABI/chipset | Primary smartphone development target. |
| Android emulator constrained | 1,536–3,072 MB emulator with recorded API/ABI | Fast CI regression only; supplements but does not replace physical evidence. |
| Desktop reference | Linux/Windows CI machine with recorded CPU/RAM/OS | Cross-platform regression and development comparison. |
| Browser reference | recorded browser/version/OS with OPFS enabled | Web-only measurements; never generalized to native. |

Physical-device evidence is required before a mobile capability is described as user-ready. Emulator-only evidence must be labeled emulator evidence. If suitable physical hardware is unavailable, the affected milestone remains incomplete rather than substituting emulator evidence silently.

### Validation infrastructure requirements

`4.2A` must establish these controls before implementation comparisons:

- **Dependency provenance:** lockfiles, hashes, versions, licenses, source/repository identity and SBOM inventory for application dependencies, models and toolchain packages. Unpinned or unattributed dependency additions fail CI unless explicitly approved as a documented exception.
- **Reproducible builds:** two clean builds from the same SHA and dependency lock state must produce byte-identical artifacts, or the build system must document and eliminate/normalize every nondeterministic input. “Usually similar” is not reproducible. Any remaining nondeterminism is a named unresolved limitation blocking release-confidence claims.
- **Offline network isolation:** supported offline workflows are tested in airplane mode and, where platform tooling permits, behind a network monitor/firewall/proxy that records attempted connections. Acceptance requires zero unexpected outbound connections after initial assets are installed; necessary connections must be predeclared, user-visible and disabled in offline mode.
- **Physical-device validation:** the offline reference application and critical Android restriction experiments require at least one constrained physical device and one reference physical device unless the user explicitly accepts a narrower hardware matrix as a limitation.
- **Measurement integrity:** benchmark artifacts carry SHA, device class, OS/API/ABI, memory, storage, repetition count, environment and artifact validation status. Artifact substitution, stale SHA evidence or missing companion metadata is failure.

### Required methodology

- exact commit SHA, build type, device/browser, OS/API, ABI, RAM, storage free, thermal/charging state where available and test revision recorded;
- at least three repetitions for timing measurements; median and spread reported;
- memory measurements report during-operation peak and post-operation retained values, with managed/native/RSS or platform equivalents where feasible;
- negative-control implementations prove that benchmarks can detect regressions;
- artifact CSV/JSON output is machine-validated and linked to CI run and SHA;
- benchmarks fail when required evidence is missing, stale, mismatched to the SHA or outside tolerance;
- no threshold may be loosened after implementation merely because it fails.

### Baseline and acceptance thresholds

Before migration comparisons, `4.2A` must measure the accepted Android baseline and write numerical thresholds into the milestone acceptance document. Unless a stricter metric-specific threshold is registered, the default regression guardrail is **no more than 10% median regression and no more than 20% worst-repetition regression** versus the accepted baseline; larger regressions fail unless the user explicitly approves a documented trade-off before the comparison. Initial defaults below are planning bounds, not final acceptance numbers:

| Area | Required measurements | Initial acceptance posture |
|---|---|---|
| Startup | cold/warm startup and time to interactive project list | no more than +10% median regression; no regression >20% in any required repetition without explicit approval |
| Memory | peak RSS/PSS/live heap during operation and retained memory after GC | streaming operations must not scale linearly with payload; both peak and retention reported; missing peak evidence is failure |
| Backup/restore | duration, temporary storage, throughput, memory | no worse than accepted Kotlin baseline beyond a pre-registered numerical tolerance |
| Inference | load time, first-token latency, throughput, cancellation latency, memory | LiteRT parity within pre-registered tolerance; cancellation bounded numerically |
| Toolchain execution | duration, peak memory, temporary storage, cancellation latency | feasibility thresholds established per device class before feature acceptance |
| UI | frame latency, editor interaction latency, navigation restoration | no user-visible regression in vertical slice; numerical jank/latency budget defined before comparison |
| Package size | APK/app bundle/binary/download size | size budget and per-component ownership defined in `4.2A`; overruns fail or require approval |
| Storage pressure | behavior near quota/full storage | fail closed with recoverable state and no silent corruption |
| Concurrency | inference plus indexing plus build/edit operations | central scheduler prevents uncontrolled resource exhaustion; no deadlock or starvation |
| Recovery | time to detect and recover interrupted operation | no worse than accepted baseline beyond pre-registered tolerance |

### Pre-registered regression tolerances and failure conditions

Each measured baseline must be converted into numerical acceptance thresholds before the migration is compared against it. The threshold document must state, per device class:

- metric definition and unit;
- number of repetitions and aggregation rule;
- tolerated median regression;
- tolerated worst-repetition regression;
- maximum variance/flakiness permitted before the environment is considered invalid;
- hard failure conditions independent of averages, such as corruption, data loss, deadlock, missing evidence, incorrect revision or inability to cancel;
- whether the failure blocks only the affected capability or the entire milestone.

A result is failure when evidence is missing, stale, from the wrong SHA/device class, internally inconsistent, manipulated after the fact, outside its pre-registered tolerance or accompanied by correctness failure. One fast average cannot compensate for a hard correctness failure; one passing run cannot hide unexplained high variance.

`4.2A` is incomplete until these placeholders are replaced by measured numbers. A benchmark failure is a milestone failure unless the user explicitly approves a documented trade-off.

---

## 16. Risk register

| Risk | Likelihood | Impact | Mitigation | Gate |
|---|---|---|---|---|
| Phase 4.1 memory-test correction weakens evidence | Medium | Critical | Independent review of methodology; measure during-operation peak and post-operation retention | Before acceptance |
| Android `exec`/policy constraints make full on-device compilation impractical | High | High | `4.2B` feasibility first; prioritize interpreted/WASM/precompiled architectures | `4.2B` |
| Binding architecture becomes too complex | Medium | High | FRB primary, Pigeon for Android capabilities, avoid UniFFI unless necessary | `4.2A` |
| Solo-maintainer scope explodes | High | Critical | Small independently reviewable milestones; no speculative engines/toolchains | every milestone |
| Rust migration threatens validated persistence | Medium | Critical | Shadow-first; zero unexplained divergence; feature-gated rollback | `4.2G` |
| WebView bridge over-authorizes generated apps | Medium | Critical | High-priority hardening in `4.2F`; remove test hooks; quotas and schema allowlists | `4.2F` |
| False cryptographic claims persist | Medium | Critical | Correct UI/docs before production claims; vetted ML-KEM only when needed | `4.2A/4.2H` |
| Browser persistence is overpromised | High | High | OPFS-specific durability labels, export prompts, browser recovery tests | `4.2H` |
| AI supply chain compromises models/dependencies | Medium | Critical | Provenance, hashes, lockfiles, license inventory, optional network permissions | `4.2E/F` |
| Prompt injection escalates agent privileges | Medium | Critical | Agents cannot mutate grants; approval checkpoints; audit; scoped tools | `4.2F` |
| Large models/toolchains exceed phone storage/thermal limits | High | High | Device-class matrix, resource budgets, streaming downloads, explicit requirements | `4.2B/E` |
| Flutter vertical slice regresses UX/accessibility/localization | Medium | High | Narrow flag-gated slice, parity tests, localization/accessibility acceptance | `4.2D` |
| CI becomes too slow/expensive | Medium | Medium | Layered CI: fast contract tests plus scheduled matrix/device jobs | `4.2A/H` |
| Documentation drifts from implementation | High | Medium | Docs consistency checks and superseded-decision markers in every milestone | every milestone |
| Generated export dependencies differ across desktop targets | Medium | Medium | Explicit generated-app target matrix; sqflite/FFI alternatives tested per platform | `4.2H` |
| Package signing creates irreversible key-custody mistakes | Medium | High | Key custody design, user education, backup/rotation plan before support | `4.2B` |
| Google Play rejection constrains toolchain/download capabilities | Medium | High | Dual distribution configurations; no Play eligibility assumption; interpreted/precompiled paths first | `4.2B` |
| Agent audit logs leak secrets or sensitive content | Medium | Critical | Metadata-only default, redaction fixtures, encrypted opt-in diagnostics, retention and revocation controls | `4.2F` |
| Platform expansion is claimed before independent validation | Medium | Critical | H.1–H.5 subdivision with separate acceptance evidence | `4.2H` |
| Benchmarks are tuned after implementation to pass | Medium | Critical | Pre-registered numerical thresholds and negative controls in `4.2A` | `4.2A/H` |
| Offline reference app is attempted before AI/agent/security prerequisites | Medium | Critical | Split `4.2B.1` feasibility from `4.2B.2` final acceptance downstream of D/E/F | `4.2B` |
| Multi-model/RAG claims degenerate into router stubs or mixed vector spaces | Medium | Critical | Genuine two-model gate, provenance identity, namespace/version rejection and deletion/rebuild tests | `4.2E` |
| Rust persistence cutover creates split-brain or irreversible data authority | Low/Medium | Critical | Single-writer fencing, durable cutover state machine, crash-consistent rollback, explicit human authorization | `4.2G` |
| Project/export formats drift across platforms | Medium | High | Canonical versioned schemas, golden fixtures, unknown-version fail-closed behavior and cross-platform round trips | `4.2C/H` |
| Physical-device constraints are hidden by emulator-only success | High | High | Mandatory constrained/reference physical evidence before user-ready mobile claims | `4.2B/H.1` |
| Offline workflows silently use network or undeclared dependencies | Medium | Critical | Airplane-mode plus monitored-network tests, provenance/SBOM/lockfiles and reproducible-build gates | `4.2A/B/H` |

---

## 17. Technical decisions with alternatives

| Decision | Selected path | Alternatives considered | Why selected / why alternatives deferred |
|---|---|---|---|
| UI migration | Flutter incremental vertical slice | Full rewrite; keep Compose permanently | Incremental slice reduces risk while moving toward unified UI. Full rewrite risks data/UX regression; Compose-only cannot satisfy cross-platform vision. |
| Rust integration | FRB primary | handwritten JNI; stable C FFI; UniFFI everywhere | FRB best matches Flutter/Rust. JNI/C FFI too costly and error-prone. UniFFI deferred unless direct Kotlin/Rust need is proven. |
| Android capability bridge | Pigeon | raw MethodChannel; direct JNI | Pigeon gives typed generated contracts. Raw channels are error-prone. JNI bypasses Flutter architecture. |
| Persistence | SQLite authoritative; Kotlin authority initially | immediate Rust rewrite; alternative embedded DB | Evidence does not justify replacing SQLite or risking validated behavior. |
| Mobile development runtime | WebView/WASM/interpreters first | immediate native compiler bundling | Android restrictions make arbitrary native compilation high-risk and possibly non-compliant. |
| AI engine | LiteRT first behind contract | replace with llama.cpp immediately; cloud-first | LiteRT is already real and verified. Other engines need evidence. Cloud must remain optional. |
| Vector database | namespaced contract first; technology later | immediate sqlite-vec or custom index | Portability and web support need evaluation. Contract prevents incompatible vector mixing regardless of backend. |
| Crypto | agility interfaces; standardized vetted algorithms later | custom Ring-LWE production use; immediate ZKP | Custom crypto is unacceptable for real secrets. ZKP lacks concrete implementation need. |
| Go | no current mandatory use | Go service/tool by default | No demonstrated need; extra runtime harms solo maintainability. |
| Web | Flutter web + Rust/WASM where verified | pretend browser equals native | Browser storage/process/security constraints are materially different. |

---

## 18. Documentation and ADR requirements

The first implementation milestone should create or update ADRs for:

1. Flutter as canonical UI;
2. Rust as authoritative domain core;
3. FRB primary binding and limited role of Pigeon/UniFFI;
4. SQLite authoritative persistence and scoped-file ownership;
5. preservation/shadow migration of Phase 4.1 persistence;
6. generated-app runtime isolation and WebView bridge boundaries;
7. provider-independent AI engine contracts;
8. agent permission, approval and audit model;
9. toolchain capability and mobile compilation constraints;
10. browser persistence and OPFS durability classification;
11. cryptographic agility and prohibition on invented production cryptography;
12. data portability bundle boundaries and credential exclusion;
13. resource scheduling across inference/build/indexing/training;
14. benchmark methodology and honest memory measurement;
15. dual Android distribution configurations and distribution-aware capabilities;
16. agent audit privacy, retention, redaction, expiring grants and cancellation;
17. platform-by-platform rollout and explicit browser/distribution capability differences;
18. canonical versioned project/portable/generated-interface schemas;
19. security-before-capability ordering, dependency provenance, reproducible builds, physical-device validation and offline network-isolation evidence.

Superseded documents must be marked explicitly. Contradictory statements should not remain equally authoritative. Proposed decision-ready ADR drafts are consolidated in `proposed-phase42-adrs.md` alongside this document.

---

## 19. Consolidated acceptance checklist

### Gate before implementation

- [ ] PR #7 CI is green on its final head SHA.
- [ ] Backup memory measurement methodology is independently accepted as non-weakening.
- [ ] Round-10 unimplemented/unverified items are resolved or explicitly accepted as limitations by the user.
- [ ] Human approval formally accepts Phase 4.1.
- [ ] PR #7 is merged only after that approval.

### Architecture foundations

- [ ] Technology ownership matrix enforced in CI.
- [ ] FRB primary boundary proven with runtime evidence.
- [ ] Pigeon Android capability contract proven with runtime evidence.
- [ ] UniFFI absent unless documented necessity exists.
- [ ] No duplicated domain logic across implementation languages.

### Mobile-first feasibility

- [ ] Offline smartphone capability matrix distinguishes editing, execution, compilation, packaging, signing, installation and debugging.
- [ ] Android OS and Play-policy constraints documented with evidence.
- [ ] Minimum device requirements measured rather than guessed.
- [ ] Unsupported compilation paths remain unsupported.
- [ ] Google Play and independent-distribution configurations are separately verified from one codebase.
- [ ] The offline full-stack reference application passes airplane-mode evidence after initial asset installation.

### AI/agents/security

- [ ] LiteRT parity preserved behind `AiEnginePort`.
- [ ] Model provenance and deterministic fallback labels implemented.
- [ ] Local RAG, vector isolation, central resource scheduling, model switching and genuine two-model execution pass the numerical gates in `4.2E`.
- [ ] Agent permissions are scoped, revocable, expiring, auditable and non-self-escalating.
- [ ] Metadata-only auditing, encrypted optional diagnostics, retention controls, redaction and active cancellation are verified.
- [ ] Snapshots, previews, rollback and crash recovery demonstrated.
- [ ] WebView production test hooks removed.
- [ ] WebView quotas, schema allowlists and origin/frame validation implemented.
- [ ] Security isolation is verified before any expanded agent/generated-code capability, including experimental workflows.
- [ ] No invented cryptography protects production secrets.
- [ ] PQC/ZKP/fine-tuning readiness is limited to verified interfaces, labels and migration preparedness; no premature capability claim exists.

### Persistence/data

- [ ] Kotlin persistence remains authoritative until Rust parity evidence is accepted.
- [ ] Single-writer enforcement, transactional cutover, crash-consistent rollback, backward compatibility and explicit human authorization are verified before Rust receives production authority.
- [ ] Canonical project, portable-bundle and generated-interface schemas are versioned and round-trip across supported platforms.
- [ ] Backups v1/v2/v3 and live projects survive compatibility tests.
- [ ] During-operation peak memory and post-operation retention are both measured.
- [ ] Browser persistence limitations are explicit.
- [ ] Credential portability is separately designed and never implicit.

### Cross-platform acceptance

- [ ] Android, Linux, Windows and Web matrices are verified separately through H.1–H.4 before H.5.
- [ ] Numerical performance baselines, tolerances and failure conditions are pre-registered before implementation comparison.
- [ ] English/French localization and accessibility are preserved in implemented surfaces.
- [ ] Offline operation is verified for each supported workflow with zero unexpected network use after initial asset installation.
- [ ] Dependency provenance/SBOM and reproducible-build evidence exist for supported release artifacts.
- [ ] Physical-device validation covers constrained and reference Android classes before user-ready mobile claims.
- [ ] Exact final SHA corresponds to final CI evidence.
- [ ] Rollback procedures are tested.
- [ ] Known limitations and deferred work are explicit.

---

## 20. Recommended independent-review prompt

> Review this revised Phase 4.2 architecture as a skeptical principal architect and mobile-platform security expert. Challenge the milestone ordering, binding choices, offline Android feasibility assumptions, memory-benchmark critique, generated-app runtime isolation, persistence shadow strategy, AI/agent permission model and solo-developer maintainability. Identify missing evidence, hidden coupling, over-engineering, incorrect platform assumptions and any milestone whose acceptance criteria are not objectively measurable. Pay special attention to Android `exec` and Play-policy constraints, WebView bridge authority, OPFS durability, SQLCipher portability, FRB/Pigeon asynchronous capability design, and the risk that FRB plus UniFFI plus Pigeon becomes unnecessary binding complexity. Do not assume Phase 4.1 is accepted.

---

## 21. Explicit readiness assessment

### Final corrective review — prioritized change summary

1. **Corrected milestone causality:** `4.2B` is split into early feasibility (`B.1`) and final reference-application acceptance (`B.2`); B.2 is explicitly downstream of Flutter visual creation, genuine AI execution and agent/security isolation.
2. **Made AI/data-plane gates measurable:** local RAG, vector namespaces, central scheduling, model switching and genuine two-model execution now have explicit deliverables, tests and numerical correctness/isolation gates.
3. **Reconciled auditability with privacy:** accountability metadata is retained, while content-bearing diagnostics are opt-in, encrypted, redacted, retention-limited, export-explicit and project-isolated.
4. **Strengthened persistence authority transfer:** Rust cutover now requires single-writer fencing, durable transactional/compensating cutover, crash-consistent rollback, backward compatibility and explicit human authorization.
5. **Canonicalized interoperability:** project, portable-bundle and generated-interface schemas are versioned, machine-validated and fail closed on unsupported breaking versions.
6. **Expanded platform honesty:** matrices now distinguish running Studio, developing in Studio, target-platform development, compilation, execution, export, artifact generation and deployment/installation.
7. **Enforced security ordering:** expanded agent/generated-code capability — including experiments — remains absent or inert until isolation, permissions, quotas, audit privacy and recovery gates pass.
8. **Strengthened validation infrastructure:** physical-device evidence, dependency provenance/SBOM, reproducible builds, airplane-mode/monitored-network isolation and pre-registered numerical thresholds are mandatory acceptance infrastructure.
9. **Bounded future-technology claims:** PQC, ZKP and fine-tuning readiness means interfaces, migration preparedness, accurate labels and isolated evidence only — not premature capability claims.
10. **Reconciled final gate evidence:** the plan now records the final reviewed head `bf8aa6d1cd6ddc17466de78648e2178bdca62813`, exact-head CI run `53070922167` and merge `4b2c1125e3acce79b852e1a332aebf6195fe8dd4` as the accepted baseline.

| Corrective requirement | Where resolved |
|---|---|
| Milestone dependencies, especially `4.2B` before AI/agent capabilities | §14 dependency graph and `4.2B`; ADR-042-010 |
| Explicit RAG/vector/scheduler/model-switching/multi-model gates | §9 and measurable gates in `4.2E`; ADR-042-007/018 |
| Metadata-only audit, encrypted diagnostics, project isolation | §9.4A and `4.2F`; ADR-042-008 |
| Single-writer persistence migration, transactional cutover, rollback, compatibility, human authorization | §11 and `4.2G`; ADR-042-005 |
| Canonical versioned project/portable/generated-interface formats | `4.2C`; ADR-042-017/019 |
| Expanded running/developing/compiling/executing/exporting/deploying matrices | §12.1–12.3; ADR-042-013 |
| Security isolation before expanded or experimental capabilities | §10.1, dependency graph and `4.2F`; ADR-042-006/020 |
| Physical devices, provenance, reproducible builds, offline isolation, performance thresholds | `4.2A/B` and §15; ADR-042-012/020 |
| PQC/ZKP/fine-tuning readiness without premature claims | §9.6 and §10.3; ADR-042-011 |
| Latest PR #7 evidence and contradiction reconciliation | §3 and this readiness assessment |

### Phase 4.1 readiness

**Accepted and merged.** Final reviewed head `bf8aa6d1cd6ddc17466de78648e2178bdca62813` passed exact-head CI run `53070922167` and was merged on `main` as `4b2c1125e3acce79b852e1a332aebf6195fe8dd4`. The accepted evidence includes memory peak/retention rows for 1,001, 10,000 and 100,001 records, negative-control detection, standard/constrained artifact validation, seven mid-restoration process-death boundaries, concurrency, corruption, recovery, WAL/cutover/destruction-authorization and constrained-memory evidence.

### Phase 4.2 readiness

**Ready for gated Phase 4.2A implementation.** The consolidated architecture includes the corrected dependency graph, distribution strategy, offline reference application sequencing, measurable AI/RAG/vector/scheduling gates, agent-privacy controls, persistence-cutover invariants, canonical schema requirements, H.1–H.5 platform sequencing, validation infrastructure and numerical benchmark methodology. Only Phase 4.2A foundations are authorized; later milestones remain blocked until their own evidence and explicit approval.

### Remaining blockers

1. exact-head CI and independent review for the Phase 4.2A implementation itself;
2. pre-registered numerical baseline values in `4.2A` before performance comparisons;
3. physical-device and toolchain feasibility evidence in `4.2B` before any user-ready offline-compilation capability claim;
4. explicit human authorization before any Rust production-persistence authority transfer.

## 22. Bottom line

The durable path is not “rewrite the app in Flutter and Rust”. It is a controlled transfer of authority:

1. preserve and formally close Phase 4.1;
2. establish architecture and CI without changing user behavior;
3. prove what offline smartphone development can actually do;
4. move contracts into Rust and prove parity;
5. introduce Flutter through a narrow real workflow;
6. abstract AI and agent execution without reducing existing LiteRT capability;
7. harden WebView and permission boundaries before expanding generated-code power;
8. shadow persistence until Rust evidence is equivalent or better;
9. expand platforms only with verified capabilities.

That path supports the ultimate objective — an autonomous, extensible, cross-platform, no-code AI development environment capable of increasingly complete offline application development on a smartphone — without pretending the hardest mobile platform constraints have already been solved.
