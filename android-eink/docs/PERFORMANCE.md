# Performance (Fidibook F1, E8 pass, 2026-11-26)

Measured on the device with the debug build (it logs timings; the release build runs the same code, R8 only strips logs).
Fixtures from `/sdcard/QuireTest/`. "App-side" = time inside the app between the request and the bitmap being handed to the view.

## Before / after

| Measurement | Before | After |
|---|---|---|
| Typography size change, `large.epub` (1157 pages), restyle + locate | 286-307 ms (E5: 325-463) | **61-86 ms** at the start of the book, 100-120 ms deep in the book |
| Open to first page, `large.epub` | 1069 ms | 770-900 ms |
| Reader chapter-layout and link jobs vs. the indexer | same priority (`INDEX`), a turn could wait 30-100 ms behind a slice | own `Worker.LAYOUT` priority between PREFETCH and COVER; indexer stays last |
| Worker queue during indexing + reading (10 s samples, ~5 min) | not measured (E9 found a flood of ~900 jobs/min before its fix) | 0 queued in all 31 samples |
| Cover extraction while a book is open | could start (a huge PDF holds the worker ~20 s) | deferred: cover jobs re-queue every 2 s while the reader is open |

What changed: `Reader.prepare()` counted chapters for 200 ms on every restyle; a restyle only needs the current chapter (`locOf` lays it
out), so it now counts for 0 ms (one chapter) and the rest is counted in the background (`LAYOUT` slices of 20 ms). Position restore
was checked at page 400 of `large.epub` across sizes 24 / 32 / 40: the same chapter and the same anchor text.

## Final numbers

| Measurement | Result |
|---|---|
| Cold start to library first draw (`am start -W`, process killed first) | 512-657 ms |
| Open to first page, epub (`epub3`) | 630-774 ms |
| Open to first page, pdf (`text.pdf`) | 516-533 ms |
| Open to first page, cbz (`comic.cbz`) | 908-945 ms (render 460-480 ms) |
| Open to first page, `large.epub` / `big.pdf` (2000 pages) / `scanned.pdf` | 837-897 / 651-671 / 710-714 ms |
| Turn, prefetched, highlights on the page (`epub3`, `text.pdf`) | 0-6 ms |
| Turn, cold jump to a page with a highlight (`text.pdf`) | 66 ms (render + 51 ms overlay) |
| In-book search, first hit / all hits (`text.pdf`, 228 hits) | 192 ms / 432 ms |
| Chrome open | 12-24 ms app-side (E5) |

## Memory (`dumpsys meminfo`, 758x1024 ARGB bitmaps, 4 page slots)

| State | PSS | Dalvik alloc | Native alloc | Activity instances |
|---|---|---|---|---|
| Library, fresh start | 27.0 MB | | | 1 |
| After opening and closing 5 books (epub, pdf, cbz, large epub, epub2; 3 turns each) | 30.5 MB | | | 2 |
| After 10 books | 30.5 MB | | | 2 |
| Final, back in the library | 30.8 MB | 9.2 MB | 14.0 MB | 2 |

The second 5-book round added 21 KB of PSS and the activity count stayed at 2 (it would be 10+ if activities, Bitmaps or MuPDF
documents leaked). Java heap is well under the 48 MB class limit.

## APK
Release (R8 minify + resource shrink, debug-signed): 5.1 MB. Debug: 5.4 MB. Most of it is `libmupdf_java.so` (7.2 MB uncompressed).
