# Quire Sync (server side)

The Remote Library hub from [docs/sync/PRD.md](../docs/sync/PRD.md). A Cargo workspace:

- `quire-sync-core`: protocol types, hybrid logical clock, per-field last-writer-wins merge (with the D14/D15 server rules), Portable Position types. No I/O. `src/schema.rs` is the one place a synced field is declared.
- `quire-server`: axum + rusqlite + tokio. Pairing and Device tokens, `POST /api/v1/sync`, chunked uploads with SHA-256 dedupe, Range downloads, covers, `/healthz`, hourly Trash purge, and a minimal web UI (sign in, pair, rename, revoke).
- `fixtures/merge/`: shared merge fixtures (also for the e-ink JUnit port). `spikes/`: phase 0 spikes, see [docs/sync/spikes.md](../docs/sync/spikes.md).

## Run

```sh
cargo test --workspace                       # fixtures, convergence property test, server integration tests
QUIRE_DATA=./data QUIRE_BIND=127.0.0.1:8080 QUIRE_ADMIN_TOKEN=<16+ chars> cargo run -p quire-server
docker build -t quire-server . && docker run -p 8080:8080 -e QUIRE_ADMIN_TOKEN=<token> -v quire-data:/data quire-server
```

Open the web UI, sign in with the admin token, and "Pair a Device" for a one-time code.

The two-Device convergence test can target any running server:

```sh
QUIRE_URL=http://localhost:8080 QUIRE_ADMIN_TOKEN=<token> cargo test -p quire-server --test convergence_http -- --nocapture
```

Set `QUIRE_WEB_URL` too when the web UI sits elsewhere, as on the homelab where Cloudflare Access guards it on the public hostname.

Verified 2026-11-27 against the Docker image (46 MB, distroless, runs as uid 65532, ~6 MiB RAM idle): three convergence runs back to back on one volume, the S3 chunk script, and another run after a container restart.

## Deployment (homelab)

- Stack `quire` in `homelab-stacks` (`quire/compose.yaml`), deployed by Portainer on push. Data in `~/services/quire/{db,files,covers}`; the admin token is in `~/services/quire/.admin-token` (mode 600) and in the stack's env.
- Image: `quire-server:local`, built on the homelab from this folder (`docker build -t quire-server:local .`) until the GitHub Actions image on ghcr.io is published from master and pullable.
- `https://quire.homelab.rebbin.dev`: through the tunnel and Caddy. Cloudflare Access (`cloudflare-infra`, "Quire Server") guards the web UI; `/api` and `/healthz` bypass it, since Devices authenticate with their own tokens.
- `https://quire.homelab-internal.rebbin.dev`: LAN only, Caddy with Let's Encrypt. Its vhost adds the TLS 1.2 suite `ECDHE_ECDSA_AES_128_CBC_SHA` for the Fidibook (see S1 in [spikes.md](../docs/sync/spikes.md)).
- Verified 2026-11-27: convergence test over both hostnames, S3 through the tunnel, S1 from the Fidibook. The test data was wiped afterwards.

Pairing and web sign-in are rate-limited per client IP: 5 wrong codes or wrong tokens per minute (30 in all). Successful ones don't count.

The data folder holds `db/quire.db`, `files/<sha[0:2]>/<sha256>` (content-addressed, immutable, with in-progress uploads in `files/.uploads/`) and `covers/<book_id>.<rev>`. Back up with `VACUUM INTO` plus rsync of `files/` and `covers/`.

## Protocol notes (where phase 1 pinned down what the PRD left open)

- **Progress** is entity `progress`, id = Book ID, one field `position` (a Portable Position, plus any extra keys such as `device_id`).
- **Collection membership** is entity `collection_book`, id `<collection_id>:<book_id>`, field `member`.
- **`clock_ahead`**: an op stamped more than 10 minutes ahead of the server is rejected. The Device corrects its clock from `server_time` in the same response, re-stamps the op and sends it again. Other reject codes: `unknown_entity`, `unknown_field`, `read_only_field`, `bad_value`, `bad_id`, `foreign_hlc` (HLC names another Device), `unknown_book`, `book_purged`. A rejected op is final; the rest of the batch still applies.
- **Trash time** is the HLC of the `deleted` register, so there is no separate `deleted_at`. Purged books keep a tombstone (`purged: true`) and their SHA-256 becomes free for a new upload.
- **Conflict log** keeps the losing value whenever a typed-text field (`note`, `label`, `title`, `author`, `series`, `name`) is overwritten by a different Device.
- **D14/D15 merges** delete the duplicate with `merged_into` set; a later membership change on a merged-away collection is mirrored to the survivor. A merged-away highlight's note is carried to the survivor if it has none.

## Not in phase 1 (planned later)

- `GET /api/v1/events` (SSE): phase 2, with the desktop client.
- `device_downloads` reporting and the downloads column in the web UI; the full Svelte web UI (library, upload, metadata, Trash, conflict log, export): phase 4.
- Cover transcoding to WebP: covers are stored as uploaded (PNG, JPEG, GIF, WebP, AVIF).
