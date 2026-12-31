# Editor Persistence Contract

Phase 4.1 targeted corrective round — the editor persistence coordinator (P0-01/P0-02).

## Synchronization model

Every editor persistence operation — debounced writes, immediate flushes, explicit
saves, draft deletion, undo/redo writes — participates in one shared mutex with a
monotonic revision counter. Operations capture an immutable context (project, file,
session, starting revision, content snapshot) and revalidate ownership AND revision
against live state **inside the mutex** before committing any state transition.

## States surfaced to the user

| State | Meaning |
|---|---|
| saved | Content matches the committed file |
| unsaved | Dirty, write not yet attempted or in flight |
| recoverable_draft | Durable draft exists on disk |
| failed | Persistence failed — content still in editor, recovery actions offered |
| conflicted | Draft base diverges from committed content |

## Rules

1. Navigation (file switch, project switch, closure) aborts when the flush fails —
   the only copy of user content is never discarded by navigation.
2. A failed asynchronous write never silently terminates the pipeline: dirty state
   is preserved, the failure banner offers Retry / copy-out / explicit Discard.
3. The flush re-reads live editor text inside the lock — typing during asynchronous
   persistence is captured, never overwritten by a stale pre-lock snapshot.
4. Save completions evaluate revision inside the mutex: a save of revision N never
   marks revision N+1 clean, never deletes its draft, never clears its undo history,
   and persists the NEWER text as a draft instead.
5. Stale sessions (superseded navigations) cannot mutate the current editor: session
   and ownership checks gate every post-suspension state transition.

## Remaining documented vulnerability

An abrupt process kill inside the sub-second debounce window can lose at most the
final unflushed keystrokes before the last completed draft write. The window is
minimized (800 ms debounce + navigation-time flush) and the editor state honestly
reflects what is durably recoverable. This is inherent to any debounced local
editor and is communicated rather than hidden.
