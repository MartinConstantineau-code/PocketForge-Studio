# Editor recovery model

## What is protected

Every keystroke in the workspace editor is autosaved to a crash-safe on-disk draft
after a short debounce. Drafts survive application restarts, process death,
configuration changes and navigation.

## Ownership

A draft belongs to exactly one `(projectId, canonical relative path)` pair. The
filename is derived from a SHA-256 of the full path, so distinct paths can never
collide. Ownership is verified when loading: a draft whose stored project or path
does not match is never applied to the wrong file. Legacy drafts written by older
versions (collision-prone sanitized names) are migrated on first access.

## Switching and closing

- Switching files flushes the outgoing draft synchronously before state changes.
- Closing a project detaches the editor immediately and invalidates pending async
  work through a session token.
- Manual save failures keep the draft and say exactly what happened; if even the
  draft write failed, the message tells you to copy your text somewhere safe.

## Recovery UX

Recovered drafts are shown distinctly from committed content. Conflicts (the file
changed externally while a draft exists) are surfaced with both versions preserved —
automatic resolution is never forced when unsafe.
