# Platform capability matrix — Phase 4.2A evidence classification

Legend: **Verified** means executed evidence exists in this milestone; **Compile-only** means an artifact builds but runtime behavior is not claimed; **Experimental** means a narrow probe exists; **Unsupported** means no capability claim; **Preserved** means existing production behavior remains from Phase 4.1.

## Running PocketForge Studio itself

| Platform | 4.2A status | Evidence / limitation |
|---|---|---|
| Android | Preserved production + experimental shell verified | production Compose app unchanged; Flutter shell integration passed on API 35 emulator |
| Linux | Experimental shell verified | Flutter Linux integration tests passed with real FRB calls |
| Windows | Compile-only foundation | CI builds the shell; no interactive runtime/support claim |
| Web | Experimental runtime smoke | cross-origin-isolated browser smoke validates real rendered Rust proof; browser persistence/support not accepted |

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

## Rust/flutter integration evidence by platform

| Platform | FRB runtime proof | Pigeon proof | Notes |
|---|---|---|---|
| Android emulator API 35 | passed | passed | typed validation/errors, scheduler, cooperative cancellation, host cancellation/capability error |
| Linux desktop | passed | not applicable/skipped | Pigeon is Android-specific |
| Windows | compile-only | not applicable | no runtime claim |
| Web | browser smoke of validation proof | not applicable | cancellation and full typed-error matrix remain native-verified; web WASM deployment constraints unresolved |
