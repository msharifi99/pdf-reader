# Quire E-ink (Android) — coordination board

A parallel, native Android build of Quire for a very low-end e-ink reader. It lives entirely under `android-eink/`
and never touches the desktop app (`src/`, `src-tauri/`, root `package.json`, etc.). Desktop `SPEC.md` describes
the product; this board says what the e-ink version keeps and how the work is split.

## Target device (probed over ADB, 2026-11-25)

| | |
|---|---|
| Device | Fidibook F1 (Boyue/Boeye OEM, `ro.boeye.machine=FIDIBO-f1`), Rockchip RK3026 |
| OS | Android 4.2.2, **API 17**, old WebKit WebView (no Chromium) → no web stack |
| CPU | 2× Cortex-A9 (ARMv7, NEON), ABI `armeabi-v7a` |
| RAM | **512 MB** total, ~90 MB free while Moon+ Reader runs. Heap per app is small: budget ≤ 48 MB Java heap |
| Screen | 758 × 1024 px, 212 dpi (density bucket hdpi-ish, `density 1.325`), grayscale e-ink, touch (goodix) |
| Storage | /data 1 GB (700 MB free), /sdcard 5.7 GB |
| Keys (`rk29-keypad.kl`) | `PAGE_UP` (92), `PAGE_DOWN` (93), `BACK`, `HOME`, `NOTIFICATION`, `POWER`. Also handle `VOLUME_UP/DOWN`, `DPAD_LEFT/RIGHT` as page turns for other devices |
| Other readers installed | Moon+ Reader, Boyue apps (`com.boyue.*`, `boeye.reader.bicp`) — may reveal the vendor e-ink refresh API |

## Architecture (fixed — do not change without the coordinator)

- Native **Java** (no Kotlin, no AndroidX/support libs — keeps the APK and heap tiny). `minSdk 17`, ABI `armeabi-v7a` only.
- Package id **`app.quire.eink`** (desktop is `app.quire.reader`). App name "Quire".
- Rendering engine: **MuPDF** via JNI (PDF, EPUB, FB2, CBZ, XPS, images; MOBI if the MuPDF version supports it). Reflowable books use MuPDF layout (`layout(w, h, em)`) + user CSS for typography.
- Gradle project at `android-eink/` with its own wrapper. Nothing in the root build references it.
- Storage: one SQLite DB (framework `android.database.sqlite`, FTS4 for library search). Covers cached as small grayscale PNGs in app cache.
- No animations anywhere. Draw on e-ink: pure black/white/4–16 grays, no gradients, no shadows except hard 1-px lines, partial refresh for UI, full refresh every N page turns (setting).
- All heavy work (render, layout, indexing, cover extraction) on one background worker thread with a priority queue; UI thread only blits bitmaps.

```
android-eink/
  COORDINATION.md, DESIGN.md (E-D1), README.md (build/install)
  settings.gradle, build.gradle, gradlew*, gradle/
  app/
    build.gradle
    src/main/AndroidManifest.xml
    src/main/java/app/quire/eink/
      QuireApp.java                    app singleton, DB, worker
      core/      Db, BookStore, Scanner, Covers, Settings, Worker   (E2)
      engine/    Document wrapper over MuPDF, PageCache, Reflow opts (E0/E3)
      eink/      Epd (vendor refresh API wrapper), Keys (page-turn mapping) (E0)
      ui/        LibraryActivity, ReaderActivity, views, dialogs      (E4/E5)
      annot/     highlights, notes, bookmarks, export                 (E6)
      search/    in-book search, FTS indexer                          (E7)
    src/main/res/  layouts, drawables (vector-free PNG/9-patch or code-drawn), fonts in assets/fonts
  libs/ or a maven dep for MuPDF (decided by E0)
```

## Scope (user decision)

Keep: library (scan + covers + continue reading + sort/filter + collections if cheap), reading PDF/EPUB/MOBI/FB2/CBZ (CBR if cheap),
contents/TOC, go-to page, progress, bookmarks, text size/font/margins/line spacing, **highlights & notes** (+ Markdown export to /sdcard),
**in-book search + library-wide search**.
Drop: keyboard shortcuts/palette/cheat-sheet, OCR, read-aloud, dictionary, Wikipedia, multi-window, themes editor, animations.

## Tasks

| ID | Task | Model | Depends | Status |
|----|------|-------|---------|--------|
| E0 | Toolchain + MuPDF spike: Gradle project, MuPDF on API 17, render PDF + EPUB page on device, page keys, find vendor e-ink refresh API, timings | sonnet | — | done (coordinator rebuilt + ran on device) |
| D1 | E-ink visual design: DESIGN.md (type, grays, spacing, every screen), font choice as static TTF, mockups | opus | — | done (mockups reviewed by coordinator; on-device check in E9) |
| E2 | Core: DB schema, library scanner, covers, progress, settings | sonnet | E0 | done (coordinator: build + unit tests + clean-install launch) |
| E3 | Reader engine: page render pipeline, prefetch cache, reflow typography, tap zones, keys, refresh policy | sonnet | E0 | done (coordinator: build, on-device open + screenshot) |
| K1 | Shared UI kit: tokens, typefaces, icons, components, pager, back stack, gallery | sonnet | D1 E3 | done (coordinator: build + gallery screenshots vs mockups) |
| E4 | Library UI per DESIGN.md | sonnet + opus review | E2 D1 K1 | done (coordinator: build + tests + screenshots; agent exercised every flow on device) |
| E5 | Reader UI: chrome overlay, TOC, go-to, typography sheet, settings | sonnet + opus review | E3 D1 K1 | done (coordinator: build + screenshots vs mockups) |
| E6 | Highlights, notes, bookmarks, export | sonnet | E5 | done (coordinator: screenshots of styles, selection, highlights tab) |
| E7 | In-book search + library FTS index | sonnet | E2 E3 | done (coordinator: build + 22 tests + screenshots) |
| E8 | Perf + memory pass on device, release APK | sonnet | all | done (coordinator: clean build, 23 tests, release smoke on device) |
| E9 | Visual review on device screenshots | opus | E4 E5 E6 | done (coordinator: build + tests + screenshots) |

## Log
- 2026-11-25: Device probed; Tauri impossible (needs API 24, Chromium WebView). Native Java + MuPDF chosen. Branch `eink-android`.
  Toolchain present: Android SDK (platforms 35/36, build-tools 35, cmdline-tools), JDK 21. Missing: Gradle (use wrapper), NDK.
- D1 done: DESIGN.md (601 lines), 6 mockups in docs/mockups (reviewed: premium, calm, recognisably Quire), launcher + 38 UI icons in docs/icon, 10 static TTFs (Literata, Inter, Atkinson Hyperlegible Next; 964 KB) in app/src/main/assets/fonts built by tools/make_fonts.py.
  Grays #000/#555 carry information, #AAA/#CCC decorative only. Highlights = 4 styles (gray fill, underline, dashed, margin bar) keeping desktop colour index 0–3. Lists paged, not scrolled.
  Watch-outs for E3/E5: Persian/Arabic-script books likely on a Fidibo device (needs MuPDF shaping + Vazirmatn fallback, RTL), cursor blink refreshes, MuPDF may need fonts copied to filesDir, load Typefaces once.
- E0 done: Gradle 8.9 / AGP 8.7.3 / JDK 21, minSdk+targetSdk 17. MuPDF 1.27.1 JNI built from source with NDK r23c (android-17) via tools/build-mupdf.bat — every Maven fitz AAR ≥1.20 fails dlopen on 4.2 (__strrchr_chk). Java half = fitz 1.27.1 classes.jar in app/libs. APK ~5 MB.
  Opens PDF, EPUB2/3, FB2, MOBI, AZW3, CBZ; not CBR (needs RAR lib) or FBZ (unzip to FB2 first). layout(w,h,em), setUserCSS, loadOutline work; default reflow margins ~0 → set via CSS.
  Render ARGB_8888 via AndroidDrawDevice (3.1 MB/page; RGB565 unsupported, gray→ARGB 2–4× slower). 3-slot cache. MuPDF not thread-safe → single worker thread.
  E-ink: View.requestEpdMode(View$EINK_MODE, boolean force) reflected in eink/Epd.java (EPD_FULL/PART/A2/...); call returns true, flash not visually confirmed.
  Keys 92/93 confirmed. Coordinator check: debug build OK, on device epub3 first page 859 ms, prefetched turns 26–82 ms, heap 8.5 MB.
  Slow paths: CBZ 300–560 ms/page, scanned PDF 200–320 ms/page. Fonts: JNI built with TOFU_NOTO/CJK/SIL → Arabic-script/CJK need bundled fonts.
- Concurrent desktop edits (PDF forms: src/, src-tauri/, tests/, public/fixtures/pdf/form.pdf) appeared in the working tree from another session — not ours, left untouched.
- MILESTONE: E0 + D1 verified. Paused at user's request before E2/E3.
- 2026-11-26: User resumed. Persian/RTL support deferred by user (log as later task E10). Coordinator added glue: core/Worker.java (single priority-queue thread: RENDER<PREFETCH<COVER<INDEX), QuireApp.java (registered in manifest). Launched E2 + E3 in parallel.
  Ownership: E2 = core/ (except Worker.java), QuireApp.java. E3 = engine/, eink/, ui/reader/, ReaderActivity, MainActivity removal, AndroidManifest.xml. Worker.java = coordinator.
- E2 reported done (verification pending until E3 lands, real-tree build blocked by E3's in-flight files): core/ Db (books, progress, annotations, collections, index_state, fts_pages FTS4 default tokenizer → E7 must lower-case), BookStore + LibQuery, Scanner (own low-prio thread, incremental, relink by fingerprint, defaults /sdcard/Books, Download:flat, /sdcard:flat, QuireTest), Covers (ALPHA_8 16-gray dithered 144×208 .g8 raw, 2 MB LRU, draw with black Paint; >40 MB files at INDEX prio — big PDFs take ~22 s/cover), Settings + Typography. onCreate 8–12 ms, scan 34 files ~500 ms, rescan 22 ms. Temporary core/SelfTest.java + hook in QuireApp (remove in E8).
- E3 done: engine/Reader (UI-thread API + Listener), Doc (worker-only), ReflowStyle/FixedStyle, Fonts (TTFs copied to filesDir, @font-face absolute path works), eink/Refresh (FULL on open/jump/every N, PART turns, A2 while finger down), ui/reader/PageView, ReaderActivity (extras path/position/fraction/password; RESULT_OK returns position/fraction/page/pageCount).
  POSITION CONTRACT CHANGED: MuPDF bookmarks don't survive reopening and findBookmark is slow → reflowable "t:<chapter>:<pageInChapter>:<pagesInChapter>:<~40 chars>", fixed "p:<n>", always with fraction. E2 stores it opaque, no change needed. TOC jumps via Reader.goToToc(item). E6 stores its own char-offset anchors.
  Chapter-by-chapter layout: large 1157-page EPUB first page 735–783 ms, global page count fills in over ~8 s in the background. Size change = layout only (14–82 ms); other typography reopens (≤ 150 ms). Prefetch: 4 bitmap slots. CBZ cold 420–560 ms, scanned PDF 200–250 ms.
  For E5: password dialog, end card, link taps, centre-tap chrome, status line overlaps fixed-layout pages, Keep-publisher-styles mode ignores the size control when the book sets absolute font-size (decide: force p size in Keep).
- Coordinator: "table fts_pages already exists" seen by E3 was a leftover DB from E2's scratch APK; pm clear + fresh launch twice → no error. Deleted docs/e2-cover-sample.png (it was a cover of one of the user's own commercial PDFs, shouldn't be in the repo).
- MILESTONE 2: E2 + E3 verified. Paused at user's request before E4/E5.
- 2026-11-26: User resumed. Added K1 (shared UI kit) before E4/E5 so the two UI tasks can run in parallel without both editing shared components.
- K1 done: ui/kit/ (Ink tokens/px()/refresh/typefaces, Icons, Press, Ctl, IconButton, Button, Chip, Segmented, Stepper, InkSwitch, ProgressBar, Tabs, Label, ListRow, TopBar, PagerFooter, Pager, TextInput, BottomSheet, KitDialog, PopoverMenu, Overlays, KitActivity, KitGalleryActivity), 38 icons in drawable-nodpi, launcher mipmaps, Holo leftovers off in styles.xml. Dialogs are in-window overlays (no android.app.Dialog). Cursor blink causes no redraws on this ROM; kit draws a static caret anyway. Gallery cold start ~220 ms. Gallery activity is exported for am start → remove for release (E8).
- E4 (library + settings) and E5 (reader chrome, contents, typography, go-to, password, end card) launched in parallel. Contract: library starts ReaderActivity with path, bookId, position, fraction; reader persists progress itself; reader opens Settings via setClassName("app.quire.eink.ui.settings.SettingsActivity"). Hooks left for E6 (toggleBookmark, Bookmarks/Highlights tabs) and E7 (openSearch, library search).
- E4 reported (partially verified — device contention with E5's reinstalls): ui/library/ (LibraryActivity, BookView, Tile, Row, Hero, ShelfHeader, EmptyState, CoverArt, BookSheet, SortSheet, CollectionsSheet, SearchActivity, Open), ui/settings/ (SettingsActivity, ZonePicker, FolderBrowserActivity), ui/common/ helpers. Core change: Covers decodes cached covers on a side thread (big-PDF extraction held the worker ~20 s). Library DB work on its own Bg thread. Hooks: SearchActivity.onSubmit/showResults (E7), disabled "Rebuild search index" + "Export highlights" rows (E6/E7).
  Unverified on device: long-press, page keys, sort/filter changes, collections CRUD, missing-file/Locate, search, empty states, folder browser, persistence, BACK order. → E4 resumes verification after E5 frees the device.
- E5 done: ui/reader/ (TopChrome, BottomChrome, ContentsPanel, TypographySheet, ViewSheet, GoToView, EndCard, BookPrefs, ZoneView, AbsLayout), ReaderActivity rewritten. Engine adds links()/goToLink()/tocIndex(). Keep-mode CSS forces body,p font-size:1em. Fixed-layout view prefs stored in books.typography JSON. Progress persisted by the reader (markOpened, 2 s debounce, onPause). Hooks: toggleBookmark(), bookmarksTab/highlightsTab (ContentsPanel.ExtraTab), onLongPress stubs (E6); openSearch() with searchInput/searchResults (E7).
  Restyle on large.epub 325–463 ms (Reader.prepare's 200 ms counting budget dominates → E8 can trim). Chrome open 12–24 ms app-side.
  Incident: during device contention E5 opened one of the user's own PDFs (id 34) and turned 2 pages; it reset its progress; screenshot deleted. E4 asked to confirm it shows "New".
- Coordinator fix: BookStore.getByPath falls back to the canonical path (/sdcard → /mnt/sdcard symlink). Removed stray /sdcard/e4shot.png.
- E4 resumed to finish device verification alone + add "Removed books" restore.
- E4 follow-up done: every library/settings flow exercised on device (keys, long-press via debug `press` extra, sort/filter, collections CRUD, edit, finished/unread, remove + new "Removed books" restore in Settings p2, delete, missing tile + Locate relink, search, empty states, folder browser, settings persistence, BACK order, FULL on return). Grid turn 18–58 ms app-side, heap 9 MB PSS with 12 covers. Book 34 confirmed back to "New". User's 18 books verified identical before/after the screenshot hide/restore.
  Not observed: scan status line (scans finish in 0.5 s, line appears after 1.5 s).
  Open for E9/E8: add-to-collection sheet count doesn't refresh live; missing book tapped in search only toasts; encrypted PDF gets a blank white cover (should use the generated cover); book id 32 (user's file) has 1.9 % progress from an agent session — ask the user before resetting.
- MILESTONE 3: K1 + E4 + E5 verified. Paused at user's request before E6/E7.
- User resumed; book 32's 1.9 % progress left as is (user's call). E6 (highlights/notes/bookmarks/export) + E7 (in-book search, FTS indexer, library search) launched in parallel.
  Device contention fix: both take a mkdir lock (scratchpad/device.lock) around every device session and rebuild+reinstall at the start. Doc.java/Reader.java shared append-only; E7 owns openSearch() bodies, E6 the rest of ReaderActivity.
- Both E6 and E7 hit the 5-hour usage limit mid-task; resumed from their saved state after the reset (no restart, work kept in tree).
- User: no more milestone pauses — run to completion (E6/E7 → E8 perf + cleanup + release, E9 visual review, final integration).
- E6 done: core/Annotations DAO, annot/ (Match anchoring exact→page-straddle→fuzzy ≥0.85, Markdown export, AnnotExport, BookAnnots, PageMarks), engine/PageChars, ui/reader/ (AnnotUi, SelectionPopover, NoteEditor, StyleGlyph, ListBody, BookmarksTab, HighlightsTab), PageView overlay. Anchor stored in end_position as unit␟prefix␟suffix (schema unchanged). Overlay computed on the worker with the render, cached per page; 14–25 ms warm only for chapters with annotations; prefetched turns still 0–1 ms. Export → /sdcard/Quire/Highlights/<Title>.md, Settings export-all row. Delete = confirm dialog. E7 hook: ReaderActivity.searchSelection(String).
  E8 cleanup: Reader.DEBUG + "overlay ms"/"chars ms" log lines. Test highlights left in epub3/large/text.pdf fixtures + export file.
- E7 done: in-book search (ui/reader/SearchPanel, SearchBar, MatchOverlay; core/BookSearch, SearchText; ReaderActivity.openSearch()/openSearch(query), extras searchQuery+searchUnit) and library index (core/Indexer: fts_pages rows per page, unit = chapter or page; index_state + own index_meta table, no schema bump; QuireApp.indexer, lifecycle callbacks = foreground only; ReaderActivity.onPage -> indexer.touch(), idle >= 5 s). Library search: SearchActivity "IN BOOK TEXT" rows, Open.bookAt(). Settings "Rebuild search index" wired. Doc/Reader additions are append-only (Doc.matchBox/matchPosition/pagesInChapter/chapterCount, Reader.onIdle/goToStrip).
- E7 done: core/SearchText (fold case+diacritics, FTS escaping, snippets), core/BookSearch (in-book, 25 ms slices, ≤500 hits, cancellable), core/Indexer (fts_pages per page/chapter, own index_meta table, foreground + 5 s idle only, resumable, skips comics/no_text/>400 MB, caps fixed layout at 2000 pages), ui/reader/SearchPanel+SearchBar+MatchOverlay, ui/library/SearchActivity full-text group. In-book first result ~165 ms; full rebuild of 34 books 6.5 min; DB ~260 KB/100 pages (20 MB now). Turns during indexing 0–1 ms prefetched.
  Coordinator glue: E6's searchSelection now calls openSearch(q).
  For E8: chapter-layout slices share INDEX priority with indexing (can delay a render 30–100 ms); Indexer info logs; debug extras searchQuery/searchGo/searchStep; scanned.pdf "no searchable text" not re-run on device; fit-width PDF match on later strip untested. Substring matching ("the" hits inside "other") kept, same as most readers.
- E9 visual review (opus) launched alone on the device; E8 perf + cleanup + release follows after it (both touch ui/ code).
- E9 done (opus): walked every screen on device; fixes in ui/ (scrubber label, Go-to close icon, search bar query size, static caret alignment, Book details sheet, note editor spacing, contents/highlights/sort/book sheet spacing, settings glyph fallback, generated covers no per-draw alloc). Covers: locked/all-white first page → generated cover. Found + fixed Indexer.step() double-scheduling (queue flood; in-book search 20.8 s → 328 ms). docs/REVIEW.md + 18 e9-*.png; stale shots pruned; every docs PNG checked free of the user's books.
  Coordinator: deleted stray root docs/e6-selection.png (outside android-eink, from E6).
- E8 (perf, remaining bugs, cleanup, release) launched.
- E8 done: restyle on large.epub 286–307 → 61–120 ms (no counting budget on restyle); Worker.LAYOUT priority between PREFETCH and COVER (INDEX=4); covers wait while a book is open (Worker.readerOpen); no leaks across 10 open/close (PSS ~30.5 MB). Fixed: live collection counts, missing book from search → sheet, consistent pager labels, "(image)" bookmarks, /sdcard display paths, View sheet icons, PDF status line on paper backing, fit-width search strip scroll, contents panel refresh after counting. Cleanup: SelfTest/Bench removed, debug extras behind BuildConfig.DEBUG, R8 strips Log.v/d/i, KitGallery debug-only, QuireTest scan folder debug-only, licences (MuPDF AGPL + 3 OFL). README + docs/PERFORMANCE.md updated.
  Open: match in the bottom 72 px of a PDF's last fit-width strip stays under the match bar; library-search group headings take a full pager row; search field spell-check squiggle.
  Privacy: one E8 screenshot caught a snippet of a user book in full-text results — deleted immediately, never saved to the repo.
- FINAL (coordinator, 2026-11-26): clean `assembleDebug testDebugUnitTest assembleRelease` OK — 23 JVM tests pass; release APK 5.13 MB (app/build/outputs/apk/release/app-release.apk), installed on the F1; cold start to library 482 ms; epub + cbz opened, keys 92/93 turn, BACK returns; logcat clean (no FATAL/ClassNotFound/NoSuchMethod). Nothing outside android-eink/ changed. Not committed.
  Deferred by user: E10 Persian/Arabic-script shaping + RTL (bundle Vazirmatn; MuPDF JNI built with TOFU fonts). Not supported: CBR, FBZ.
  Device test state cleaned (2026-11-27): /sdcard/QuireTest and its 17 library rows (with their highlights, covers, index) removed, test export deleted, global typography reset to defaults (28 px); release APK reinstalled over it, user data kept.
