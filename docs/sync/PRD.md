# Quire Sync: one library across all my devices

> Status: `ready-for-agent`. Planned 2026-11-27 in a grilling session. Decisions are final unless noted.
> Vocabulary: the sync terms (Quire Server, Device, Remote Library, Synced Book, Local Book, Download, Kept, Pairing, Portable Position) are defined in the glossary in [SPEC.md](../../SPEC.md#glossary).
> Lasting decisions: [ADR 0001](../adr/0001-own-sync-server-as-hub.md) (hub server), [ADR 0002](../adr/0002-sha256-file-identity-for-synced-books.md) (book identity), [ADR 0003](../adr/0003-per-field-last-writer-wins-with-hlc.md) (conflicts).

## Problem Statement

I read on my PC (the Quire desktop app on Windows and Linux) and on my e-reader (the Quire e-ink app on a Fidibook F1). Later I'll read on my phone too. Each Device has its own library, and they know nothing about each other. A book I add on the PC isn't on the e-reader. When I switch devices I have to hunt for my place. Highlights and notes are stuck on the Device where I made them. Copying files around by hand is tedious, and I end up with duplicates.

I want one library that lives on my home lab and shows up on every Device. Any Device can add books to it. Each Device keeps the books I want offline and works fully without a network. When a Device comes back online, everything catches up on its own: new books, metadata, progress, highlights, notes and bookmarks. Conflicts resolve quietly and predictably.

## Solution

A self-hosted **Quire Server** runs as a Docker stack on the home lab and holds the **Remote Library**: book files, covers, metadata, Progress, Annotations, collections and reading sessions. Every Device:

- **Lists the whole Remote Library** (metadata and covers are small), with a badge on books that aren't downloaded.
- **Keeps Downloads offline.** The Device downloads on demand, by rule (a collection marked "Keep offline", or "books I'm reading on another Device"), or by hand (Keep on this Device). It evicts unkept Downloads when it runs short of space.
- **Never needs the network to read or annotate.** Changes go into a local outbox and sync when the server is reachable.
- **Keeps its Local Books.** Its existing local library goes on working untouched. A Local Book joins the Remote Library only when I add it, one at a time or through a watched folder I mark "Send to Library".
- **Resolves conflicts per field: the latest change wins.** It uses a hybrid logical clock, so a wrong device clock can't make an old change win. Deletes stick. Progress follows the most recent reading, and a jump caused by sync can be undone with one tap.

The server also serves a **web UI** for managing the library and Devices (pairing, revoking, upload, trash, metadata). Devices reach the server from anywhere at `quire.homelab.rebbin.dev` (public, through the Cloudflare tunnel). On the LAN they try `quire.homelab-internal.rebbin.dev` first.

## User Stories

### Setting up
1. As a reader, I open the server's web UI, sign in, and get a pairing code, so I can link a Device without typing a password on an e-reader.
2. As a reader, I enter the server address and the code in a Device's Settings › Sync, and the Device is paired and named ("Fidibook", "Desktop").
3. As a reader, I see in the web UI every paired Device, when it last synced and how much it has downloaded, and I can rename or revoke any of them.
4. As a reader, when a revoked or unreachable Device can't sync, it tells me once, keeps every book and annotation it has, and keeps working locally.
5. As a reader, when I first pair a Device that already has books, it matches them to Synced Books in the background (by whole-file hash) and merges their progress and annotations. Nothing is uploaded unless I ask.

### Growing the library
6. As a reader, I can add any Local Book to the Remote Library from its context menu or sheet ("Add to Library"). Its progress, annotations, collections and edited metadata come with it.
7. As a reader, I can mark a desktop watched folder or e-ink scan folder "Send to Library", so new files in it are uploaded on their own.
8. As a reader, I can drag files onto the web UI to add them.
9. As a reader, adding a file the server already has never uploads it twice. It just links to the existing Synced Book.
10. As a reader, large files (comics, scanned PDFs, over 100 MB) upload reliably and resume after a dropped connection.
11. As a reader, a book added on any Device shows up in every other Device's library on its next sync, with its cover.

### Offline copies
12. As a reader, my library on each Device has an "On this Device" filter and an "All" view, and "All" is the default, so I can browse everything in the Remote Library whether or not it's downloaded. Books that aren't downloaded show a cloud badge and their size, with their cover, metadata, progress and annotations visible and searchable.
13. As a reader, opening a book that isn't downloaded downloads it with a cancelable progress bar. If I'm offline, the Device says so plainly instead.
13a. As a reader, I can choose "Download" on a book that isn't downloaded (from its context menu or sheet) to fetch it in the background without opening it, and I can select several books and download them at once.
14. As a reader, I can choose "Keep on this Device" for a book so it's never evicted.
15. As a reader, I can mark a collection "Keep offline on this Device". Its books download, and books added to it later download too.
16. As a reader, a book I start reading on one Device is downloaded on my other Devices when they next sync (a per-Device setting, on by default), so I can pick it up on the e-reader.
17. As a reader, I can set a storage limit per Device. When it's reached, the least recently opened unkept Downloads are evicted. Annotations and progress are never lost by evicting a file.
18. As a reader, I can choose "Remove download" to free space without removing the book from the Remote Library.
19. As a reader on the desktop, I can choose "Download everything" so the PC holds a full copy (on by default on the desktop, off on the e-reader).

### Reading across Devices
20. As a reader, when I open a Synced Book on any Device, it opens where I last read on any Device.
21. As a reader, if sync moves my place while I'm reading, I see "Moved to p. 214 from Desktop · Undo", and Undo puts me back (and syncs that).
22. As a reader, a highlight, note or bookmark I make on one Device appears on the others in the same place, even though the apps use different rendering engines.
23. As a reader, highlights from two Devices on the same book all survive. If I edit the same note on two Devices offline, the later edit wins and the earlier text is kept in the server's conflict log, which the web UI shows.
24. As a reader, an annotation I delete on one Device stays deleted on all of them. Undo on the Device that deleted it restores it everywhere.
25. As a reader, read status (unread, reading, finished), collections and my edits to title, author, series and cover are the same everywhere.
26. As a reader, time spent reading on every Device counts toward "time left" estimates.
27. As a reader, a book with no matching engine on a Device (for example CBR on the e-reader) is listed but marked "Can't open on this Device".

### Removing and recovering
28. As a reader, "Remove from Library" moves a Synced Book to the server's Trash on every Device. I can restore it from any Device or the web UI for 30 days, after which it's purged.
29. As a reader, when a Synced Book is removed, Downloads that Quire stored in its own folder are deleted. A file that lives in one of my own folders (for example a desktop watched folder) is never deleted. The book simply becomes a Local Book there again.
30. As a reader, if a Device was offline while a book was removed, the annotations it made in the meantime still reach the server (on the trashed book), and the Device offers "Restore to Library" or "Keep as Local Book".
31. As a reader, each Device's own "Remove from library" (hiding a Local Book) stays a local action and never touches the Remote Library.

### Staying informed
32. As a reader, I can see sync status at a glance (synced, syncing, offline, error) on the desktop title bar and in the e-ink library header, without extra e-ink refreshes.
33. As a reader, I can force a sync ("Sync now" command or button) and see when the last successful sync happened.
34. As a reader, I can export all highlights of a Synced Book from the web UI as Markdown, the same format the apps export today.

## Implementation Decisions

### Decided in the grilling session

| # | Decision |
|---|---|
| D1 | Hub and spoke: the Quire Server is the source of truth. Devices only sync with it, and any Device may upload. ([ADR 0001](../adr/0001-own-sync-server-as-hub.md)) |
| D2 | Local Books and Synced Books coexist. Nothing uploads unless I add a book or mark a folder "Send to Library". |
| D3 | What syncs: Progress, Annotations (highlights, notes, bookmarks), read status, collections, metadata edits, covers, reading sessions. Device settings (theme, typography, keymap, tap zones) and per-book typography settings stay per Device. Derived data (full-text index, OCR words, thumbnails) is never synced; each Device builds its own. |
| D4 | Last writer wins per field, ordered by a hybrid logical clock, with sticky deletes. Progress follows the latest reading and shows an Undo toast on the receiving Device. ([ADR 0003](../adr/0003-per-field-last-writer-wins-with-hlc.md)) |
| D5 | Reachable from anywhere at `quire.homelab.rebbin.dev` (Cloudflare tunnel, then Caddy). On the LAN, Devices try `quire.homelab-internal.rebbin.dev` first. Uploads go in chunks to stay under Cloudflare's 100 MB request-body limit. |
| D6 | Single user for now. Devices pair with one-time codes and get revocable tokens. Every row carries `user_id`, and auth sits behind one interface so OIDC or multiple users can be added later without migrating data. |
| D7 | Our own server, in Rust, rather than Calibre-Web, Kavita or a KOReader sync server. |
| D8 | Synced Books have a stable server Book ID. Files are matched and deduplicated by a whole-file SHA-256. Local fingerprints stay as they are. ([ADR 0002](../adr/0002-sha256-file-identity-for-synced-books.md)) |
| D9 | Positions travel as the writer's native position, plus a Portable Position, plus the fraction. A Device reading with a different engine may land within about one screen of the exact spot. |

### Settled from recommendations (the user approved them without discussion)

- **D10 Download policy.** Three ways in: on demand, by rule ("Keep offline" collections; "books I'm reading elsewhere", on by default), or by hand (Kept). There's a per-Device storage limit with least-recently-opened eviction of unkept Downloads. The desktop defaults to "Download everything".
- **D11 Removing a book** sends it to a 30-day server Trash, then purges it. Quire deletes only files in its own download folder, never files in folders I own.
- **D12 Sync triggers.** Desktop: a server-sent events stream wakes it on remote changes; it also syncs on window focus and 5 s after a local change. E-ink (Wi-Fi is often off, battery matters): it syncs on app start, when Wi-Fi connects, when a book opens or closes, 30 s after an annotation, and every 10 min while Wi-Fi is up. There's no persistent connection.
- **D13 Web UI on the server** (served by the same binary): library browsing and search, drag-and-drop upload, metadata editing, collections, Trash, Devices (pair, rename, revoke, last seen), the conflict log, and highlight export. No in-browser reader for now.
- **D14 Collections with the same name** created offline on two Devices are merged by the server (case-insensitive), and their memberships combined.
- **D15 Overlapping highlights** made on two Devices are both kept. Exact duplicates (same quote, same anchor) are merged by the server, keeping the older ID.

### Architecture

```
Desktop (Tauri, Rust core) ─┐
E-ink (Android 4.2, Java) ──┼─ HTTPS ─▶ Cloudflare tunnel / LAN ─▶ Caddy ─▶ quire-server (Docker)
Phone (later) ──────────────┘                                              ├─ SQLite (WAL)
                                                                           ├─ files/<sha256[0:2]>/<sha256>
                                                                           └─ covers/<book_id>.<rev>.webp
```

**Modules (deep modules with small interfaces):**

1. **`quire-sync-core`** (new Rust crate, no I/O). It holds the protocol types, the HLC, the per-field merge function, Portable Position types and validation. The server and the desktop client both use it. It's the only place the merge rules are written in Rust.
2. **`quire-server`** (new Rust crate and binary: axum, rusqlite, tokio). It provides the HTTP API, the web UI (static Svelte build embedded in the binary), the file store, chunked uploads, the change feed, pairing and auth. Its interface is the HTTP API below.
3. **Desktop sync client** (`src-tauri/src/backend/sync/`). It keeps the outbox, cursor and clock, and runs uploads, downloads and the eviction policy on a tokio task. It talks to the UI through the existing commands and events pattern (`Json`, `LibraryChanged`-style events) and through Commands (`sync.now`, `library.addToSynced`, `library.keepOnDevice`, `library.removeDownload`, `library.removeFromSynced`).
4. **E-ink sync client** (`android-eink/.../sync/`). This is a Java port of `quire-sync-core`'s merge and clock, plus a client on `HttpURLConnection` and `android.util.JsonReader`. It reuses `core/Worker` for background work.
5. **Portable Position resolvers**: `src/lib/annotations/` on the desktop (TypeScript, next to the existing `reanchor.ts`) and `engine/` plus `annot/Match.java` on e-ink.

The workspace places `quire-sync-core` and `quire-server` under `sync/` as Cargo workspace members. `src-tauri` depends on `quire-sync-core` by path.

### Server data model (SQLite)

Every table has `user_id`. Every mutable field `f` is stored as `f` plus `f_hlc` (the per-field register from D4). A `changes(seq INTEGER PRIMARY KEY AUTOINCREMENT, entity, entity_id, user_id)` row is written for every accepted change. `seq` is the change-feed cursor.

| Table | Key fields |
|---|---|
| `devices` | `id`, `name`, `kind` (desktop, eink, phone, web), `token_sha256`, `created_at`, `last_seen_at`, `revoked_at` |
| `pairing_codes` | `code_sha256`, `expires_at` (10 min), `used_at` |
| `books` | `id` (UUIDv7), `sha256` (unique among non-purged books), `size`, `format`, `title`, `author`, `series`, `series_index`, `status`, `cover_rev`, `meta_user`, `deleted` (Trash), `deleted_at`, `added_by_device`, `added_at` |
| `progress` | `book_id`, one register: `{portable, fraction, native: {engine: position}, device_id}` plus `hlc` |
| `annotations` | `id` (UUIDv7 created on the Device), `book_id`, `kind` (highlight, note, bookmark), `color`, `anchor` (portable plus native), `note`, `label`, `created_at`, `deleted`, each with its own `_hlc` |
| `collections` | `id`, `name`, `keep_offline_devices` (JSON set of Device IDs), `deleted` |
| `collection_books` | `collection_id`, `book_id`, `member` (bool register: add and remove are last writer wins) |
| `reading_sessions` | `id` (UUIDv7), `book_id`, `device_id`, `started_at`, `ended_at`, `amount`, `unit`. Append-only. |
| `device_downloads` | `device_id`, `book_id`. Reported by Devices for the web UI only. |
| `conflicts` | the losing `{entity, id, field, value, hlc, device_id}` from same-field overwrites |
| `uploads` | `id`, `sha256`, `size`, `received_chunks`, `expires_at` |

Files are content-addressed and immutable, at `files/<sha256[0:2]>/<sha256>`, which makes them safe to back up with rsync. Tombstones (deleted annotations, purged book IDs) are kept forever. They're tiny for one user, and a Device that comes back after months still converges without a full reset.

### HTTP API (v1)

Every `/api/v1/*` call carries `Authorization: Bearer <device token>`. JSON bodies are UTF-8. Lists are paged.

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/pair` `{code, device_name, kind}` → `{device_id, token}` | Exchange a pairing code. Rate-limited to 5 attempts per minute per IP. |
| `POST /api/v1/sync` `{cursor, hlc, ops[]}` → `{server_hlc, server_time, applied[], changes[], next_cursor, more}` | Push the outbox and pull changes in one round trip; repeat while `more`. Each op has a client-generated `op_id`, so retries are idempotent. At most 500 changes per page. |
| `GET /api/v1/events` (SSE) | `changed` pings plus a 30 s heartbeat. Desktop only. |
| `POST /api/v1/uploads` `{sha256, size, format, metadata, cover?}` → `{book_id}` or `{upload_id, chunk_size}` | Start an upload, or link to an existing file (dedupe). |
| `PUT /api/v1/uploads/{id}/chunks/{n}` | 32 MB chunks; any chunk can be re-sent. |
| `POST /api/v1/uploads/{id}/complete` → `{book_id}` | The server checks the SHA-256 and size, then creates the book. |
| `GET /api/v1/books/{id}/file` | Supports `Range`, so interrupted downloads resume. |
| `GET /api/v1/books/{id}/cover?rev=` | Immutable per revision; long cache. |
| `PUT /api/v1/books/{id}/cover` | Upload an edited cover. |
| `GET /healthz` | For Uptime Kuma. |

An **op** is `{op_id, entity, id, fields: {name: {value, hlc}}}`. The server merges each field with `max(hlc)`, writes losers to `conflicts`, bumps `changes`, and returns the merged record in `changes` to every Device, including the sender when its value lost.

### Clock

HLC is `(wall_ms, counter, device_id)`, serialized so string order equals clock order. On every response, the Device stores `offset = server_time - local_now`, smoothed, and uses `local_now + offset` as wall time. This protects against the Fidibook's unreliable clock. A Device never issues an HLC lower than the highest it has seen.

### Portable Position and anchors

```jsonc
// Progress, bookmark position, or an annotation's start/end
{
  "fraction": 0.4312,
  "fixed":  { "page": 211, "y": 0.18 },                        // PDF, comics, XPS
  "reflow": { "spine": 7, "quote": "It was the best of times", // first ~64 chars at the position
              "prefix": "…", "offset": 18234 },                // char offset within the spine item, a hint only
  "native": { "engine": "foliate", "value": "epubcfi(/6/16!/4/2/8:0)" } // or "mupdf": "t:7:3:12:…" / "p:211"
}
```

- **Resolving** (receiving Device): if `native.engine` matches its own engine, use `native.value`. Otherwise, for fixed layouts use `page` and `y`. For reflow, search for `quote` in spine item `spine` (then ±1, then the whole book), and fall back to `fraction`.
- **Annotations** carry the anchor the apps already store: `{quote: {exact, prefix, suffix}, portable start and end, pdfQuads?}`. PDF quads are in PDF page space, so they're engine-neutral, and the e-ink app can draw them directly. Colors use the desktop color names. E-ink style indices 0–3 map to them as they do today.
- **Spine parity is a known risk:** foliate-js and MuPDF must agree on spine indices for EPUB, MOBI, AZW3 and FB2. Spike S2 checks this. Where they disagree, quote search across the whole book covers it.

### Device-side changes

**Desktop (`src-tauri/src/backend/db.rs`, append migration 3):**
- `books`: add `sync_id` (server Book ID, null for Local Books), `sha256`, `download_state` (none, downloading, downloaded), `kept`, `download_path`, `owned_file` (true when the file lives in a folder I own).
- Add `sync_outbox(op_id, entity, entity_id, fields_json, created_hlc)`, `sync_meta(entity, entity_id, field, hlc)` and `sync_state(key, value)` (cursor, device ID, server URL, clock offset). The token goes in the OS keychain (Windows Credential Manager, Secret Service on Linux), not in SQLite.
- Every write path that changes a synced field (progress, annotations, collections, metadata, status) also writes `sync_meta` and appends to `sync_outbox` in the same transaction. Sync applies incoming changes through the same repository functions, so the UI's existing `LibraryChanged`-style events fire.
- Downloaded Synced Books go in `<app data>/library/` unless the file is already in a watched folder (then `owned_file = 1`, and that path is reused). Watched-folder scans must recognize Synced Books by `sha256` and never create a duplicate Local Book.

**E-ink (`android-eink/.../core/Db.java`, `onUpgrade`):**
- The same columns and tables. `annotations` gets `uuid`, `deleted` and `deleted_at`: deletes become soft deletes that the UI filters out.
- Downloads go in `/sdcard/Quire/Library/`. The Scanner must skip that folder.
- **TLS on Android 4.2 (API 17):** TLS 1.2 is supported but off by default, and the system trust store lacks current roots (ISRG Root X1, recent Google Trust Services roots). The client must use an `SSLSocketFactory` that turns on TLS 1.2 and trusts a bundled set of root CAs. This is spike S1 and the first thing to prove.
- **Memory (48 MB heap):** stream JSON with `JsonReader`, apply one change page (≤ 500) per transaction, and stream downloads straight to disk.
- **Refresh discipline:** sync results update the library with one batched PARTIAL refresh, following the existing rules in `android-eink/DESIGN.md`. The sync indicator never triggers a full refresh.

### Deployment

- New stack `quire` in `msharifi99/homelab-stacks` (`quire/compose.yaml`), image `ghcr.io/msharifi99/quire-server` built by GitHub Actions from this repo. Data is bind-mounted at `~/services/quire/{db,files,covers,inbox}`. It follows the homelab's usual deploy path: push to deploy, with Portainer redeploying on the webhook.
- Caddy gets vhosts for `quire.homelab.rebbin.dev` and `quire.homelab-internal.rebbin.dev`, with request body limits large enough for 32 MB chunks.
- Cloudflare Access protects the web UI (`/`). `/api/*` and `/healthz` bypass Access and are protected by Device tokens. The change goes through `cloudflare-infra` Terraform. The web UI's own session sits behind Access in v1, and the auth interface allows replacing it with OIDC later.
- Nightly backup: `VACUUM INTO` snapshot of the database, plus rsync of `files/` and `covers/`. Optional off-site copy to R2 (phase 4).

### Security

- Device tokens are 256-bit random values. The server stores only their SHA-256. Revoking a token takes effect on the next request.
- Pairing codes are 8 characters, single-use, valid 10 minutes and rate-limited.
- File uploads are checked against the declared SHA-256 and size. Formats are sniffed with the same magic-byte rules as `src/lib/engines` (`SniffResult`) and anything unrecognized is rejected. Filenames from clients are never used as storage paths.
- No end-to-end encryption: it's my own server, and the tunnel and Caddy provide TLS.

### Milestones

| Phase | Scope | Done when |
|---|---|---|
| **0. Spikes** | S1: the Fidibook makes an HTTPS call to both hostnames. S2: foliate and MuPDF spine parity on fixture EPUB, MOBI and FB2 files. S3: a 32 MB chunk passes through the tunnel. | Each spike has a short written result in `docs/sync/spikes.md`. |
| **1. Server core** | `quire-sync-core`, `quire-server` with pairing, sync, uploads, downloads and covers. A minimal web UI (pairing and Devices). Deployed on the home lab. | The two-simulated-Devices convergence test passes against the deployed server. |
| **2. Desktop client** | Migration, outbox, sync loop with SSE, Add to Library, library "All / On this Device", downloads, Undo toast, Settings › Sync. | The desktop round-trips a book, progress and annotations with the server. |
| **3. E-ink client** | Java port of the merge and clock, TLS setup, the same features, auto-download rules, storage limit. | A highlight made on the PC appears in place on the Fidibook, and the reverse. |
| **4. Full web UI and polish** | Library browsing, upload, metadata, Trash, conflict log, highlight export, "Keep offline" collections, "Send to Library" folders, nightly backup. | All user stories pass. |
| **5. Later (planned, not required)** | Server inbox folder with metadata and cover extraction (`mutool` in the image), OPDS feed, Replace file (new edition, re-anchoring annotations by quote), R2 off-site backup, phone client. | — |

## Testing Decisions

Good tests check behavior through each module's public interface (the merge function, the HTTP API, a client's sync entry point), never private tables or internal call order.

- **Shared merge fixtures** (`sync/fixtures/merge/*.json`): each fixture has a starting state, ops from several Devices in a given order, and the expected merged state. The same files run in `quire-sync-core` unit tests (Rust) and in `android-eink/app/src/test` (JUnit), so the two merge implementations can't drift. Cover at least: same field on two Devices, edit after delete, explicit restore, Progress reordered by HLC, a skewed clock, collection membership add and remove, same-name collection merge, duplicate highlight merge.
- **Convergence property test** (Rust): N simulated Devices make random ops with random partitions and offline periods, then all sync. Every Device and the server must end in the same state, and no deleted record may come back.
- **Server integration tests** (Rust, axum in-process, temporary directory): pairing and revocation, idempotent op retry, paging with `more`, chunked upload with a resumed chunk, dedupe by SHA-256, a bad hash rejected, `Range` downloads, Trash, restore and purge, and a device returning after a purge.
- **Desktop backend tests** (pattern: the existing Rust integration tests in SPEC "Seam 2"): migration on a populated database, outbox writes in the same transaction as the domain write, watched folder plus Synced Book giving no duplicate, eviction never touching Kept books or owned files.
- **Cross-engine position fixtures** (`sync/fixtures/positions/`): positions and anchors produced by the desktop engines for fixture books, resolved by the e-ink resolver (JUnit), and the reverse. The test asserts it lands within one screen for reflow and exactly for fixed layouts.
- **End to end**: Playwright (existing `tests/` setup) drives the desktop app against a `quire-server` container: pair, add a book, highlight, then check the server state.
- **On-device check (manual, scripted with adb)**: the Fidibook pairs, syncs 1,000 books of metadata, downloads a 300 MB comic with a Wi-Fi drop in the middle, and resumes.

## Non-Functional Requirements

- Syncing a day's reading (one book's progress and about 20 annotations) takes under 2 s on the LAN and under 5 s through the tunnel.
- First metadata sync of 5,000 Synced Books on the Fidibook takes under 90 s, with the heap under 16 MB during sync, and the library stays usable throughout.
- The server idles under 50 MB RAM and serves downloads at LAN line rate.
- No user action ever waits on the network except opening a book that isn't downloaded.
- No data loss: every local change is committed to the outbox before the UI confirms it.

## Out of Scope

- Multiple users and sharing between users (the data model allows it; see D6).
- Reading in the browser.
- Syncing device settings, per-book typography, the search index, OCR results or thumbnails.
- Peer-to-peer sync, or sync through OneDrive or another shared folder.
- End-to-end encryption.
- Real-time collaborative editing of note text.
- Importing from or exporting to Calibre, KOReader or Kindle.
- The phone client itself (the protocol is designed for it; see phase 5).

## Risks

1. **TLS on Android 4.2** (spike S1). Fallback if bundled roots plus TLS 1.2 still fail: an LAN-only HTTP listener on the internal hostname, protected by the Device token, which the e-ink app would use only on the home network.
2. **Spine parity between engines** (spike S2). The mitigation is a whole-book quote search, at a cost of a few hundred ms on the Fidibook for large books.
3. **The first full hash on the Fidibook** may take minutes for a large library. It runs as a resumable background job with progress shown in Settings › Sync.
4. **Losing same-note edits** under last writer wins. Accepted, because the conflict log keeps the losing text.
