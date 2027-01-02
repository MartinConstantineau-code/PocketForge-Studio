# Phase 4.2A monorepo layout and ownership map

This is the logical layout required by the final Revision 3 architecture. Phase 4.2A creates documentation-only anchor directories for future areas while recording the current physical location of existing functionality. These anchors contain no runtime framework or speculative implementation.

| Architectural area | Owning location in 4.2A | Future expansion rule |
|---|---|---|
| applications | `apps/studio_flutter` for the experimental shell; `app` remains the production Android application at its compatibility location | additional host applications enter `apps/` only with milestone evidence |
| authoritative domain core | `core/pocketforge_core` | remains platform-independent and dependency-minimal unless an ADR amendment approves otherwise |
| platform adapters | `platform/` anchor; current implementation remains in `apps/studio_flutter/android` for shell Android integration and `app` for existing production Android capabilities | future narrow adapters should be separated by host/capability rather than duplicating domain logic |
| generated runtimes | `generated/` anchor; existing production generated-application runtime remains encapsulated in `app`; no migration in 4.2A | future canonical generated runtimes require schema, isolation and portability gates before implementation |
| toolchain plugins | `toolchain/` anchor; no plugin framework or compiler capability is implemented | future local toolchain adapters require feasibility evidence, isolation and a written capability contract |
| browser/development tooling | `tools/devtools` | TypeScript tooling must remain development tooling unless a browser-integration milestone authorizes runtime use |
| test harnesses | `tools`, `tools/js_tests`, integration tests under `apps/studio_flutter` and Android tests under `app` | harnesses must publish exact-revision evidence and distinguish verified/failed/skipped/unsupported |
| documentation and ADRs | `docs/phase42` | frozen planning baseline remains in `docs/phase42/revision-3`; implementation evidence lives beside it rather than rewriting history |
| research containment | `research/s0` plus `tools/s0_containment.py` | S0 is research containment only and does not authorize expanded generated-code or agent capability |

## Boundary rules

1. Do not move the production Android module during 4.2A; the compatibility location avoids unnecessary churn in validated build and recovery paths.
2. Do not create speculative plugin managers, service frameworks or runtime implementations before their owning milestones; the anchor directories are documentation only.
3. When a future component first becomes real, place it under the owning area above or record a documented exception in the same reviewed change.
4. Generated binding output is not an architectural owner. It remains adjacent to the interface it serves and is regenerated in CI.
