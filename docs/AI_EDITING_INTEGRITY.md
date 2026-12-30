# AI editing integrity

## One pipeline for everything

All AI-produced modifications — structured section patches and complete document
rewrites, on-device (LiteRT-LM) or explicitly configured cloud (BYOK) — pass through
the same validation pipeline before anything is applied:

1. Structural completeness: ordered, balanced document skeleton (doctype, single
   html/body, correct closing order) — not just substring presence.
2. Truncation detection: unbalanced script/style tags or content after `</html>`
   rejects the output.
3. Persistence contract: if the source app uses the ForgePersistence runtime or the
   offline bridge, the candidate must keep them.
4. Storage identifier pinning: table names and storage keys are extracted from the
   source application; a candidate that drops or renames them is rejected because it
   would orphan the user's saved records. Migration of those identifiers requires
   explicit user approval and is not currently automated.
5. Patch-specific rules: every section id must exist in the document; duplicate or
   conflicting patch ids are rejected outright.

## Failure behavior

Invalid output is never partially applied — the source application is left untouched
and the status message says the source is unchanged.

## Concurrency safety

If you edit manually while generation is running, your newer manual edits always win:
the file is re-read before the AI result is applied, and a mismatch keeps your version.

## Recovery

Every applied AI change can be undone (snapshot stack, up to 12 per project) and every
file write is archived in the per-file history (up to 20 revisions).
