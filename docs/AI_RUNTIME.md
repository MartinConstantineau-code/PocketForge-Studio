# AI runtime

## On-device inference

- **LiteRT-LM** is the one real neural runtime. Model download/import, GPU/CPU
  fallback, streaming generation, cancellation and lifecycle handling are implemented
  in `LiteRtLlmRuntime`.
- Downloads are verified against publisher SHA-256 checksums before install; size-only
  or fabricated installs are rejected. Imported model files are never silently
  truncated — oversize reads fail instead of producing a corrupt model.
- GGUF and ONNX are **not** supported runtimes; the catalog does not claim them.

## Incremental AI editing (replaces the old 9,000-character wall)

1. The document is split into contiguous structural sections (head, top-level body
   elements, atomic script/style blocks).
2. Small documents are edited with a full-rewrite prompt as before.
3. Large documents: a bounded structural map plus only the keyword-relevant sections
   that fit in a 2,000-token budget are sent. The model returns structured patches
   (`<<<FORGE-PATCH section="sec-N">>>`).
4. Patches are validated before application: known section ids, non-blank, structural
   validity of the result, persistence runtime preserved. Anything invalid leaves the
   source untouched and no success is reported.
5. Application is atomic; the previous version is archived and One-Tap Undo works.
6. Regression-tested at 5k, 10k, 30k and 100k characters.

## What is honest simulation

- The offline pipeline orchestrator is deterministic template logic, not multi-model
  inference — labeled as such.
- "LoRA fine-tuning" is a word-weight experiment, not neural adapter training —
  labeled "(Lab)".
- The two-model generation mode (architect drafts, coder reviews) is real only when
  two compatible LiteRT models are installed; otherwise it reports exactly which stage
  was unavailable.

## BYOK cloud AI

- Strictly opt-in, per-provider keys in the encrypted vault, explicitly authorized.
- Cloud failures fall back to offline generation with a visible notice — never silently.
