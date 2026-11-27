# Quire Sync: phase 0 spikes

Results of the spikes in [PRD.md](PRD.md) (Milestones, phase 0). Scripts live in `sync/spikes/`.

## S2: spine-index parity between foliate-js and MuPDF — done (2026-11-27)

**Question.** Does `reflow.spine` in a Portable Position mean the same thing on the desktop (foliate-js `book.sections[i]`) and on e-ink (MuPDF `fz_location.chapter`)?

**Method.** `sync/spikes/s2/foliate.test.ts` opens each fixture in `public/fixtures/reflow/` with the same foliate-js loaders the desktop uses (vitest + happy-dom) and dumps every section's index and opening text. `sync/spikes/s2/mupdf.py` does the same with MuPDF **1.27.1**, the e-ink app's version (through PyMuPDF 1.27.1), laid out at the Fidibook page size. `compare.py` lines them up.

```sh
npx vitest run --config sync/spikes/s2/vitest.config.ts
uv run --with pymupdf==1.27.1 python sync/spikes/s2/mupdf.py
python -I sync/spikes/s2/compare.py
```

**Result.**

| Fixture | foliate sections | MuPDF chapters | Parity |
|---|---|---|---|
| `epub2.epub` | 2 | 2 | yes |
| `epub3.epub` | 6 | 6 | yes (incl. the empty cover item and the non-linear notes) |
| `publisher-styles.epub` | 6 | 6 | yes |
| `mobi.mobi` | 4 (split at page breaks) | 1 | **no** |
| `azw3.azw3` (KF8) | 3 | 1, **no text** | **no** — MuPDF renders nothing |
| `fb2.fb2` | 3 (one per `<section>` + notes body) | 1 | **no** |
| `fb2.fbz` | 3 | MuPDF can't open FBZ; after unzipping, 1 | **no** |

Character counts inside matching EPUB spine items differ by up to ~0.6 % (whitespace and list markers), so `reflow.offset` is a hint only, as the PRD already says.

**Decisions this leads to.**

1. `reflow.spine` is reliable **for EPUB only**. For MOBI, AZW3 and FB2/FBZ the resolver ignores `spine` and searches the whole book for `quote` (for MuPDF that is its single chapter anyway), then falls back to `fraction`. This is the PRD's Risk 2 mitigation; it is now the rule for those formats, not a fallback. Documented in `quire-sync-core/src/position.rs`.
2. `fraction` is not comparable across engines either (foliate weighs sections by size, MuPDF by pages). It stays the last resort.
3. **AZW3 (KF8-only files) can't be opened on the e-ink app** with MuPDF 1.27.1: it shows a blank page. Until that changes, the e-ink app should mark KF8-only books "Can't open on this Device" (user story 27). Combined MOBI6+KF8 files may still open through their MOBI6 part; worth a check with a real Kindle file in phase 3.
4. **FBZ** needs unzipping on e-ink before MuPDF opens it.

## S3: a 32 MiB chunk through the Cloudflare tunnel — script ready, run pending

**Question.** Does one 32 MiB `PUT /api/v1/uploads/{id}/chunks/{n}` body pass through Cloudflare (100 MB request limit on the free plan), the tunnel and Caddy?

**Script.** `sh sync/spikes/s3/run.sh <base-url> <admin-token>` pairs a throwaway Device through the web UI, uploads a random 32 MiB "PDF" as one chunk, completes the upload, downloads it back and compares SHA-256. It prints the HTTP status, time and throughput of the chunk.

**Done so far.** Against a local `quire-server` (release build): `HTTP 204, 33554432 bytes`, `S3 PASS: 32 MiB chunk round-tripped intact`. The same run passed against the Docker image (`quire-server:local`, 2026-11-27). That proves the server side, the body limit (`DefaultBodyLimit` 33 MiB on the chunk route) and the script.

**Not done.** The run through the real tunnel needs the server reachable at `quire.homelab.rebbin.dev`, which means deploying the stack (`homelab-stacks`) and adding the hostname and Access bypass for `/api/*` (`cloudflare-infra`). Both wait for the user's go-ahead. A no-config alternative is a Cloudflare quick tunnel (`cloudflared tunnel --url http://localhost:8080`), which tests Cloudflare's edge limits but not this zone's settings or Caddy; it needs `cloudflared` installed locally.

Then: `sh sync/spikes/s3/run.sh https://quire.homelab.rebbin.dev <token>` and record the line here.

## S1: HTTPS from the Fidibook (Android 4.2) — client ready, needs the device

**Question.** Can Android 4.2 (API 17) make HTTPS calls to both hostnames?

**What the hosts serve today** (checked from the PC, 2026-11-27):

- `homelab.rebbin.dev` (Cloudflare edge): ECDSA leaf ← Google Trust Services **WE1** ← **GTS Root R4**, cross-signed by GlobalSign Root CA. TLS 1.3 preferred; Cloudflare still offers TLS 1.2.
- `homelab-internal.rebbin.dev` (Caddy, Let's Encrypt): ECDSA leaf ← **YE2** ← **ISRG Root YE** ← **ISRG Root X2** ← **ISRG Root X1**.

Android 4.2 has none of the ISRG roots and ships TLS 1.1/1.2 switched off. The public chain might validate through the GlobalSign cross-sign if the device's store still has that root; the LAN chain can't without bundled roots.

**Client.** `sync/spikes/s1/S1.java`, built to `s1.jar` (a dex for `dalvikvm`, so nothing is installed). It tries each URL three ways: platform defaults; TLS 1.1/1.2 on with system roots; TLS 1.1/1.2 on with only the bundled `roots.pem` (ISRG Root X1/X2, GTS Root R1/R3/R4, from Mozilla's bundle). Steps and how to read the output: [`sync/spikes/s1/README.md`](../../sync/spikes/s1/README.md).

**Result.** Pending: no device was attached (`adb devices` empty).
