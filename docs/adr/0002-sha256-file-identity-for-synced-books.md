# 0002. Synced Books are matched by a whole-file SHA-256

Status: accepted (2026-11-27)

## Context

The two apps fingerprint files differently, and neither fingerprint is safe to share:

- Desktop: BLAKE3 over the size plus the first and last 1 MiB (`src-tauri/src/backend/files.rs`).
- E-ink: MD5 over the size plus the first and last 64 KiB (`android-eink/.../core/Scanner.java`).

Partial hashes are fine for noticing that a local file moved. They are too weak to decide that two files on two Devices are the same Book. Two editions that differ only in the middle would collide.

## Decision

- The Quire Server gives every Synced Book a stable **Book ID** (a UUIDv7). The Book ID never changes, even if the file is later replaced with a new edition.
- Each Synced Book's file carries a **SHA-256 of the whole file**. It is used to deduplicate uploads and to match a Device's Local Books to Synced Books. Hashes are unique among live Synced Books.
- Devices keep their existing local fingerprints for local work and store the Book ID and SHA-256 next to them. Neither existing fingerprint scheme changes.

## Consequences

- Each file is hashed in full once per Device (in the background, on first pairing and when new files appear). On the Fidibook F1 (ARMv7, slow storage) the first pass over a large library may take minutes. Measure it, and run it as a resumable background job.
- Uploading a file the server already has costs no transfer: the server answers with the existing Book ID.
