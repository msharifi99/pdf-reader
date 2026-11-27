# Quire for e-ink (Android)

A native Java reader for very low-end Android e-ink devices. It is the parallel, much smaller version of the desktop Quire
app and targets the Fidibook F1 (Android 4.2.2 / API 17, 512 MB RAM, 48 MB heap, armeabi-v7a, 758 x 1024 grayscale panel).
Private app: MuPDF is AGPL-3.0, so do not distribute it without complying (see Licences in the app).

## Features
- Library: folder scan, covers (generated typographic covers when a book has none), continue reading, sort / filter, grid or list,
  collections, finished / unread, hide, missing-file relink, "Removed books" restore.
- Reading: PDF, EPUB 2/3, FB2, MOBI, AZW3, CBZ (+ images). Contents, go-to page, scrubber, bookmarks, progress and reading time.
- Typography (reflowable): font (Book's own, Literata, Atkinson, system serif), size, spacing, margins, alignment, publisher styles;
  per book or global. Fixed layout: fit page / width / height, crop margins, contrast, rotate, comic direction.
- Highlights (4 styles) and notes, Markdown export to `/sdcard/Quire/Highlights`.
- In-book search and library-wide full-text search (background index).
- E-ink behaviour: no animation, partial refresh with a full refresh every N turns (vendor `View.requestEpdMode`), page keys
  (PAGE_UP/DOWN, volume, D-pad), tap zones, status line.

## Build
Needs JDK 17+ (tested with Temurin 21) and an Android SDK with `platforms;android-35` and `build-tools;35.0.0`
(`ANDROID_HOME` or `local.properties` with `sdk.dir`). Gradle comes from the wrapper. MuPDF is prebuilt in the repo.
```
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk  (debug tools: intent extras, kit gallery, QuireTest folder)
./gradlew assembleRelease          # app/build/outputs/apk/release/app-release.apk  (R8-minified, signed with the debug key)
./gradlew testDebugUnitTest        # unit tests
```
Release differs from debug: R8 shrink/minify, Log.v/d/i stripped (only warnings and errors are logged), no debug intent extras,
no `KitGalleryActivity`, and `/sdcard/QuireTest` is not a default scan folder.

## Install
```
adb install -r app/build/outputs/apk/release/app-release.apk      # same app id and key as debug: data is kept
adb shell am start -n app.quire.eink/.MainActivity
```
Books: copy them to `/sdcard/Books` or `/sdcard/Download` (or add folders in Settings).
In git-bash prefix adb commands that take device paths with `MSYS_NO_PATHCONV=1`.
Debug-build extras (see `ReaderActivity`): `-e path`, `--ez keepon true`, `--ei fontSize`, `--ei goto`, `-e searchQuery`, `--ei searchGo` ...

## MuPDF
Version 1.27.1. Java half: `app/libs/mupdf-fitz-1.27.1.jar`. Native half: `app/src/main/jniLibs/armeabi-v7a/libmupdf_java.so`,
built from the 1.27.1 source with NDK r23c at `APP_PLATFORM=android-17` because every prebuilt Maven AAR (1.20+) fails to `dlopen`
on Android 4.2. To rebuild: install NDK `23.2.8568313` (`sdkmanager "ndk;23.2.8568313"`), unpack the MuPDF source tarball from
mupdf.com/downloads/archive and run `tools\build-mupdf.bat C:\path\to\mupdf-1.27.1-source` (Windows; keep the source under a short path such as `C:\mq`, see the script header).
ProGuard keeps `com.artifex.mupdf.fitz.**` because the JNI looks fields and methods up by name.

## Project layout
```
app/src/main/java/app/quire/eink/
  QuireApp, MainActivity (= LibraryActivity), ReaderActivity
  core/     Db, BookStore, Scanner, Covers, Settings, Worker (one priority-queue thread for all MuPDF work), Indexer, BookSearch
  engine/   Doc (MuPDF wrapper), Reader (page pipeline, prefetch, restyle), ReflowStyle, FixedStyle, Fonts, PageChars
  eink/     Epd (vendor refresh API by reflection), Keys, Refresh (refresh policy)
  annot/    highlights, notes, bookmarks, Markdown export
  ui/       kit/ (shared components), library/, reader/, settings/, common/
app/src/debug/   KitGalleryActivity (debug-only component gallery) and its manifest overlay
app/src/main/assets/fonts   Literata, Inter, Atkinson Hyperlegible Next (OFL)
docs/       REVIEW.md, PERFORMANCE.md, mockups, device screenshots
DESIGN.md   the visual design; COORDINATION.md  device facts, architecture and the task log
```

## Known limitations
- No CBR (needs a RAR library) and no FBZ (unzip to FB2 first).
- No Persian / Arabic RTL shaping yet (deferred): such books will draw with the wrong shaping and direction.
- Search is substring matching ("the" also finds "other"), case and diacritic insensitive.
- The library full-text index costs about 260 KB per 100 pages; it skips comics, files over 400 MB and caps fixed-layout books
  at 2000 pages.
- Comics render slowly (about 450 ms per page cold) and huge PDFs take up to ~20 s to produce a cover (done in the background, never while a book is open).
- Fixed-layout view settings are per book only; there is no "This book only" switch.
- armeabi-v7a only; targetSdk 17 on purpose (lint flags it).
