# 0003. Conflicts: last writer wins per field, ordered by a hybrid logical clock

Status: accepted (2026-11-27)

## Context

Devices edit offline, so two Devices can change the same data before they talk to the server. Options considered:

- **Whole-record or whole-book last writer wins**: simple, but a note edited on the PC would erase a highlight added on the e-reader.
- **CRDTs** (e.g. Automerge for note text): they merge concurrent text edits, but they're heavy, and the e-ink app (Android 4.2, 48 MB heap) would need a Java port.
- **Asking the user**: dialogs are hostile on e-ink and almost never worth it for this data.

Device clocks can't be trusted. The Fidibook often has no network time, and its clock can be days off.

## Decision

- Every mutable **field** of every synced record (Book metadata, Progress, Annotation, Collection, collection membership) is a register `{value, hlc}`. Merging keeps the value with the higher HLC. Records never conflict as a whole, so concurrent edits to different fields or records all survive.
- **Hybrid logical clock** `(wall_ms, counter, device_id)`, compared in that order. Each Device corrects its wall time with the server time it sees in every sync response, so a wrong clock can't make old edits win.
- **Deletes are a field** (`deleted`), so they follow the same rule. Editing a deleted record never brings it back. Only an explicit restore, which sets `deleted = false` with a newer HLC, does that.
- **Progress** is one register per Book, ordered by when the reading happened (the HLC of the page turn), not by when the Device came online.
- **Reading sessions** are append-only and never conflict.

## Consequences

- When the same note is edited on two Devices offline, the older edit is lost. That's acceptable for a single reader, and the server keeps the losing value in a `conflicts` log the web UI can show.
- The merge function is small and pure, so it's specified once with shared JSON fixtures that both the Rust and Java implementations must pass.
