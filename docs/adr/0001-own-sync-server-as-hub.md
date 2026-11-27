# 0001. Our own Quire Server is the sync hub

Status: accepted (2026-11-27)

## Context

The desktop app, the e-ink app and a future phone app should share one library, plus reading progress and annotations. They should keep working offline. The obvious alternatives were:

- **Peer-to-peer** (Syncthing-style, or a shared folder such as OneDrive holding the database). There's no server to run, but every device must merge every other device's changes. A shared SQLite file corrupts when two devices write to it.
- **Existing servers**: Calibre-Web or Kavita for files and OPDS, plus a KOReader-sync-style progress server. They're ready-made, but they don't understand our annotation anchors, Portable Positions or per-field merging, and the glue would end up bigger than a purpose-built server.

## Decision

One self-hosted **Quire Server** (Rust, SQLite plus a content-addressed file store, one Docker stack on the home lab) is the single source of truth. Devices sync only with it (hub and spoke) and keep partial offline copies. Any Device may upload Books to it.

## Consequences

- Merge rules live in one place, the server. Clients only need to apply what the server returns.
- The home lab becomes a dependency. Every Device still reads and annotates fully offline, and changes wait in an outbox.
- Every row carries a `user_id` from day one, so more users or a stronger auth layer can be added later without migrating data.
