# E9 visual review (Fidibook F1, 2026-11-26)

Every screen was walked on the device with the fixtures in `/sdcard/QuireTest/` and compared against `DESIGN.md` and
`docs/mockups/`. The library shots were taken with the user's 17 books temporarily `hidden=1`, and the flags were
restored and checked identical afterwards. The only DB difference is fixture 9 (`encrypted.pdf`), whose `cover_state`
went from 2 to 3, which was the intended fix.

Overall verdict: the app already reads as one calm product. Literata titles over Inter, the inverted accent, the
left-bar current row, no Holo and no spinners all hold up. The fixes below are polish: overlaps, offsets and a few
places where a screen used its own idiom instead of the kit's.

## Per screen

| Screen | Verdict | Issues found, and their status |
|---|---|---|
| Library grid / list / hero | Matches the mockup | **Fixed:** encrypted and blank-page books showed a white cover. A locked PDF or an all-white first page now gets the generated typographic cover (`Covers.isBlank`, unit-tested). **Fixed:** generated covers allocated a Paint and a StaticLayout on every draw. These are now cached. |
| Sort & filter sheet | Good | **Fixed:** the SHOW and FORMAT labels were crammed 4–12 px under the previous group. They now sit 24 and 20 px under it. |
| Collections sheet | Good | — |
| Book sheet | Good | **Fixed:** a book with no author or progress left a 60 px hole above the path line. The path now follows the text block. |
| Empty / "Nothing matches" | Good | — |
| Library search | OK | The kit `TextInput` with its static caret is used, and there is no system cursor. **Fixed:** the caret sat about 8 px above the text (it ignored the CENTER_VERTICAL offset) and cut through the hint's first letter. **Open:** group headings take a full 112 px pager slot, which leaves about 100 px of air above "BOOKS" and "IN BOOK TEXT" (see below). |
| Settings p1/p2 | Matches the mockup | **Fixed:** the export subtitle used "→", which Inter does not have and so fell back to Roboto. It is now " · ". **Fixed:** folder paths showed `/mnt/sdcard/...`. They now read `/sdcard/...`, as in the mockup (display only). |
| Tap zones picker | Good | **Fixed:** the Back/Next labels were `ink-2` on `tint`, which §2.1 forbids. They are now `ink`. |
| Book folders | Good | **Fixed:** the remove `close` icons sat 18 px left of every other trailing icon. A trailing IconButton in `ListRow` now uses the 14 px icon inset. |
| Folder browser | Good | **Fixed:** the path line uses `/sdcard`. |
| Removed books | Was off-idiom | **Fixed:** the empty state was a lone grey sentence at the top. It now uses the shared Literata headline plus `ink-2` line (`ContentsPanel.EmptyBody`, now public). |
| Licenses | Good | — |
| Reader page (EPUB Literata/Atkinson, PDF, CBZ), status line | Good | — |
| Chrome | Matches the mockup | **Fixed (known issue):** the scrubber's "p. n" label overlapped row 1. While dragging, the label now takes row 1's band (row 1 is blanked) and is clamped to the 32 px gutter. The FAST region covers it. **Fixed:** comics and outline-less PDFs said "9 pages left in chapter". They now say "9 pages left" or "Last page". |
| Contents | Matches the mockup | **Fixed:** the current chapter at level 2+ stayed `ink-2`. The current row is now `ink` Medium, as in the mockup. |
| Bookmarks tab | Good | — |
| Highlights tab | Good | **Fixed:** the filter chips sat 10 px under the tab rule. The row now starts at y 176 per §4.7, with 12 px chip gaps. |
| Typography sheet | Matches the mockup | — |
| View sheet (PDF/comic) | OK | **Open:** the "This book only" switch and the contrast/rotate icons from §5 are missing. |
| Go to page | Was off-idiom | **Fixed (known issue):** the kit's Cancel button row is gone. The dialog has a `close` icon in its title row, and KitDialog no longer reserves a button row when it has no buttons (`KitDialog.closeIcon()`). Removed the `new Rect()` in `GoToView.onDraw`. |
| More menu | Good | — |
| Book details | Was a plain text dialog | **Fixed:** it now opens the library Book sheet's header (cover, title, author, meta, progress, path) as a read-only sheet. |
| Password / error dialogs | Good | The caret fix also applies here. |
| End card | Good | Spec drift, not fixed: §4.5 says "Mark as finished" (primary) and "Back to library", but E5 auto-marks the book finished and shows "Back to library" and "Keep reading". This is a product decision, so it was left as is. |
| Selection, popover, styles | Match the mockup | — |
| Note editor | OK | **Fixed:** the Save button was 8 px from the top edge, so the header is now 16 px lower. The field followed a fixed y 200, which left a gap under short quotes. It now sits 24 px under the quote and fills to 32 px above the rule. The quote bar no longer runs past the text. |
| In-book search results | Good | — |
| Match bar | Was off-spec | **Fixed (known issue):** the query was drawn tiny. It is now Inter 21 `ink-2` like the count, and is ellipsized once per change instead of per draw. The icons use the 14 px chrome inset (they were at 8). |

### Not visual, but found while reviewing (please re-check in E8)
- **`Indexer.step()` doubled its step chain on every idle wait.** When it waited, it posted `resume` itself and then
  again in `finally`. After a few page turns, the INDEX queue was flooded with "nothing to index" passes, about 900 log
  lines a minute. In-book search then took **20.8 s** for 5 hits. The one-line fix (`again = false` on the wait path)
  brought that to **328 ms**.

## What remains (ranked)
1. **Library search group headings** use a full pager row. A proper fix needs variable-height rows in `Pager`, or
   headings attached to the first row of each group. This is structural, so it was not attempted.
2. **View sheet**: add "This book only" and the contrast/rotate icons (§5).
3. **End card** copy and actions differ from §4.5 (see above). The user should decide.
4. **Pager label**: Settings p1/p2 uses the compact "1 of 2" (as the mockup does), while its sub-screens say "Page 1 of
   1". Pick one style for full screens.
5. **Bookmarks** on a page with no text (a cover or image) show an empty second line. A "(image)" placeholder would
   read better.
6. **Book sheet and details path** still shows `/mnt/sdcard/...`.
7. **Highlights tab**: the Fill style sample starts 2 px left of the 32 px gutter.
8. `docs/e6-selection.png` at the **repo root** (outside `android-eink/`) is an agent stray. It was left alone because
   it is outside scope.

## Screenshots
New: `e9-library-grid`, `e9-library-list`, `e9-sort-sheet`, `e9-book-sheet`, `e9-library-search`, `e9-settings`,
`e9-tap-zones`, `e9-book-folders`, `e9-removed-books`, `e9-contents`, `e9-highlights-tab`, `e9-scrubber-drag`,
`e9-goto`, `e9-book-details`, `e9-note-editor`, `e9-search-bar`, `e9-password`, `e9-comic-chrome`.

Deleted as superseded or duplicated: `e4-library-grid/list`, `e4-sort-sheet`, `e4-book-sheet`, `e4-settings`,
`e5-goto`, `e5-contents`, `e5-password`, `e6-highlights-tab`, `e6-note`, `e7-library-search`, `e7-match`,
`k1-input-native`, `k1-gallery-1/5/10`, `k1-pressed-row`.

Every remaining PNG in `docs/` was checked by eye: none shows the user's books. They show fixtures, gallery mock data or
mockups only.
