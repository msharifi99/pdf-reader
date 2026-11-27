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

## S3: a 32 MiB chunk through the Cloudflare tunnel — passes (2026-11-27)

**Question.** Does one 32 MiB `PUT /api/v1/uploads/{id}/chunks/{n}` body pass through Cloudflare (100 MB request limit on the free plan), the tunnel and Caddy?

**Script.** `sh sync/spikes/s3/run.sh <base-url> <admin-token> [<web-ui-url>]` pairs a throwaway Device "s3-spike" through the web UI, uploads a random 32 MiB "PDF" as one chunk, completes the upload, downloads it back and compares SHA-256. `<web-ui-url>` is where it signs in for the pairing code; on the public hostname the web UI is behind Cloudflare Access, so it pairs over the LAN hostname.

**Result.** Against the deployed server (`quire` stack on the homelab), through the tunnel:

```
sh sync/spikes/s3/run.sh https://quire.homelab.rebbin.dev <token> https://quire.homelab-internal.rebbin.dev
HTTP 204, 33554432 bytes in 4.53s (7403774 B/s)
S3 PASS: 32 MiB chunk round-tripped intact
```

So 32 MiB chunks stay. Earlier runs against a local release build and the Docker image passed too. The two-Device convergence test (`convergence_http`) also passed against the deployed server, over the LAN hostname and through the tunnel.

## S1: HTTPS from the Fidibook (Android 4.2) — passes, with conditions (2026-11-27)

**Question.** Can Android 4.2 (API 17) make HTTPS calls to both hostnames?

**Client.** `sync/spikes/s1/S1.java`, built to `s1.jar` (a dex for `dalvikvm`, so nothing is installed). It tries each URL three ways: platform defaults; TLS 1.1/1.2 on with system roots; TLS 1.1/1.2 on with only the bundled `roots.pem` (ISRG Root X1/X2, GTS Root R1/R3/R4). Steps: [`sync/spikes/s1/README.md`](../../sync/spikes/s1/README.md).

**Result** (Fidibook FB-HA, Android 4.2, on home Wi-Fi):

| URL | platform default | TLS 1.2 + system roots | TLS 1.2 + bundled roots |
|---|---|---|---|
| `https://quire.homelab.rebbin.dev/healthz` (Cloudflare edge) | OK, `ECDHE_RSA_AES_128_CBC_SHA` | OK, `ECDHE_ECDSA_AES_128_CBC_SHA` | OK |
| `https://quire.homelab-internal.rebbin.dev/healthz` (Caddy) | FAIL: no shared protocol (client offers TLS 1.0 at most) | FAIL: trust anchor not found | **OK**, `ECDHE_ECDSA_AES_128_CBC_SHA`, chain to ISRG Root X1 |
| `https://homelab-internal.rebbin.dev/` (Caddy, Go default ciphers; control) | FAIL | FAIL: no shared cipher | FAIL: no shared cipher |

Why:

- **Public host:** the chain validates through GlobalSign Root CA (the cross-sign of GTS Root R4), which Android 4.2 still trusts, and Cloudflare's edge still offers CBC-SHA suites on TLS 1.0–1.2. It works with no setup at all.
- **LAN host:** three things are missing on stock Android 4.2. TLS 1.1/1.2 are off by default. The ISRG roots are not in the store. And the device's TLS 1.2 suites are CBC-SHA or RC4 only (AES-GCM arrived in API 20), while Caddy's Go defaults are GCM/ChaCha20 only. Checked from the PC: `openssl s_client -tls1_2 -cipher ECDHE-ECDSA-AES128-SHA` got alert 40 before the fix.

**Decisions this leads to.**

1. The e-ink client (phase 3) uses its own `SSLSocketFactory`: TLS 1.2 switched on, and a trust manager over the bundled `roots.pem` (ISRG X1/X2 and the GTS roots). It uses it for both hostnames; the public one passes with it too.
2. The LAN vhost for `quire.homelab-internal.rebbin.dev` in Caddy adds one TLS 1.2 suite, `TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA`, to Go's defaults. TLS 1.3 clients are unaffected, and other vhosts keep the defaults. This is live on the homelab (Caddyfile, not in git).
3. The PRD's Risk 1 fallback (a LAN-only plain-HTTP listener) is not needed.

## Phase 3 done-when: a highlight crosses both ways — passes (2026-11-27)

Against the deployed server (public host for the PC; the Fidibook on Wi-Fi), with *Alice's Adventures in Wonderland*
(26 KB EPUB, a single spine file) added to the Remote Library from the Fidibook.

- **Fidibook → PC.** "This" highlighted on e-ink page 5 reached the server within the 30 s trigger
  (`reflow.spine` 0, quote with prefix and suffix, `native` mupdf). The PC downloaded the book (Download every book),
  opened it at the Fidibook's place and showed the highlight on the right word. The desktop added its `cfiRange` to
  the anchor.
- **PC → Fidibook.** A green highlight starting mid-word ("fully printed on it in l") reached the server with a CFI
  range and quote; after a close and reopen the Fidibook drew it in place across the line break (green is the e-ink
  underline style).
- Found and fixed on the way: e-ink uploads now send title and author (books arrived untitled); both clients' pairing
  hints name the server's real button, "Pair a Device".
- The server was then redeployed with `GET /api/v1/events` (it had predated phase 2): a Fidibook highlight reached the
  desktop in under 45 s with the PC screen locked, so by push rather than a focus sync.

## Phase 4 progress

- Server deployed to the homelab on 2026-11-27 (DB snapshot taken first): the web UI is now Library, book pages,
  Collections, Trash, Conflict log and Devices (with each Device's downloads), Markdown export, and browser uploads.
  Checked live: every page answers signed in, the new APIs refuse requests without a token, and the first nightly
  snapshot appeared in `db/backups/` on start.
- Desktop and e-ink builds installed on the PC and the Fidibook the same day. Checked live: a book uploaded and put in
  a collection from the web UI reached both Devices (desktop within seconds over the events stream, e-ink on its next
  sync); an author edit made on the web reached both; on the Fidibook, long-pressing the collection and choosing
  "Keep offline on this Device" downloaded its cloud-only book; the Devices page showed each Device's downloads
  (2 books, 74 KB). On the desktop, turning on Send to Library for a new watched folder uploaded its book (it appeared
  in the web Library and on the Fidibook as a cloud book, and the desktop's report went to 3 books), and choosing
  Keep offline on the same collection added the desktop to its set next to the Fidibook; both Devices ended with
  the merged set.
- Installing over a running desktop app once lost the database's write-ahead log: the app came back on a stale main
  file (unpaired, old test books). The snapshot taken before installing was restored and the app migrated and synced
  normally; a forced kill and relaunch afterwards kept everything, so the cause is not yet known. Take a snapshot
  (`VACUUM INTO`) and quit Quire before every desktop install until it is.
