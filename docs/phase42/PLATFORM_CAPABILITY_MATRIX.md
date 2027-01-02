# Platform capability matrix — Phase 4.2A evidence classification

Legend: **Verified** means executed evidence exists for the implemented probe; **Partially verified** means a narrow slice or non-final environment only; **Compile-only** means an artifact builds but runtime behavior is not claimed; **Unsupported** means no capability claim; **Preserved** means existing production behavior remains from Phase 4.1. Exact final-head CI links belong in the pull request evidence, because embedding the final SHA in the same commit is impossible.

## Running PocketForge Studio itself

| Platform | 4.2A status | Evidence / limitation |
|---|---|---|
| Android | Preserved production + experimental shell verified | production Compose UI preserved; backup KDF implementation corrected without format/behavior change; Flutter shell integration runs on API 35 emulator |
| Linux | Experimental shell verified | Flutter Linux integration tests execute real FRB calls |
| Windows | Experimental shell runtime smoke in CI | Windows integration test is required; no production Windows support claim |
| Web | Experimental runtime smoke | cross-origin-isolated browser smoke validates real rendered Rust/WASM proof; browser persistence/support not accepted |

## Developing applications inside Studio

| Platform | 4.2A status | Evidence / limitation |
|---|---|---|
| Android | Preserved production | existing Phase 4.1 workflows unchanged |
| Linux | Unsupported beyond probe | no editor/project vertical slice |
| Windows | Unsupported | no vertical slice |
| Web | Unsupported | no vertical slice |

## Compiling user applications locally

| Platform | 4.2A status | Evidence / limitation |
|---|---|---|
| Android | Preserved existing export-generation behavior; native compilation not supported | existing product does not claim local APK compilation/signing |
| Linux | Unsupported | toolchain contracts only |
| Windows | Unsupported | toolchain contracts only |
| Web | Unsupported | browser sandbox restrictions |

## Executing generated applications

| Platform | 4.2A status | Evidence / limitation |
|---|---|---|
| Android | Preserved | existing encapsulated WebView runtime; no expanded capability |
| Linux | Unsupported | no generated-app runtime migration |
| Windows | Unsupported | no generated-app runtime migration |
| Web | Unsupported as generated-app host | Studio shell proof is not generated-app execution |

## Exporting portable source/projects

| Platform | 4.2A status | Evidence / limitation |
|---|---|---|
| Android | Preserved | Phase 4.1 backup/export/reimport behavior unchanged |
| Linux | Unsupported | no production persistence migration |
| Windows | Unsupported | no production persistence migration |
| Web | Unsupported | browser durability not accepted |

## Deploying or installing generated artifacts

| Target | 4.2A status | Evidence / limitation |
|---|---|---|
| Android | Unsupported beyond existing source export/manual workflow | no silent install or local signing claim |
| Linux desktop | Unsupported | later toolchain milestone |
| Windows desktop | Unsupported | later toolchain milestone |
| Web deployment | Unsupported | later toolchain/distribution milestone |

## Binding and containment evidence by platform

| Platform | FRB runtime proof | Pigeon proof | Containment / security evidence |
|---|---|---|---|
| Android emulator API 35 | verified | verified | production release DEX verified on Linux host; no Android sandbox claim |
| Linux desktop | verified; direct panic-injection proof explicitly skipped in the Linux test harness | not applicable | S0 bubblewrap containment, stripped environment, bounded output and network isolation verified where supported; Linux panic-unwind harness limitation is explicit |
| Windows | runtime smoke required in CI | not applicable | no containment claim |
| Web | browser smoke of validation proof | not applicable | COOP/COEP local smoke only; no durable browser storage or deployment claim |

## Binding behavior matrix

| Behavior | FRB status | Pigeon/Android status |
|---|---|---|
| Typed validation errors | verified | verified for unsupported capabilities and malformed operation IDs |
| Unique operation IDs / duplicate rejection | verified | verified |
| Pre-execution cancellation | verified | verified |
| Immediate/in-flight cancellation | verified | cancellation state verified; no production workload execution claim |
| Concurrent operations and active-capacity bound | verified | unit-test verified |
| Completion/cancellation ordering | verified | verified |
| Timeout enforcement | verified through bounded probe | expiration verified through monotonic registry clock |
| Bounded terminal retention and cleanup | verified | verified |
| UI responsiveness during asynchronous execution | verified | not applicable |
| Panic containment | verified through real Android Flutter/FRB asynchronous panic injection and Rust unit-level typed `PanicContained` proof; explicitly skipped on Linux because the Linux Flutter test harness terminates during native Rust panic unwinding | not applicable |
| Sync/async binding overhead | measured and reported diagnostically | not measured as a separate acceptance metric |
