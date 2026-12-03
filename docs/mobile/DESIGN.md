# Quire for Android: phone and tablet design

> Status: the design contract for M2–M7 (see the Android table in `COORDINATION.md`). Owner: M1.
> The desktop rules in `src/lib/design/DESIGN.md` still apply wherever this file says nothing. This file wins where touch,
> a small screen or Android force a different answer. The product rules in `SPEC.md` and `docs/sync/PRD.md` are unchanged:
> annotations are never written into files, everything saves instantly, reading never waits on the network, Local and
> Synced Books coexist, and so on.

All sizes are **dp**. In the Android WebView, CSS px = dp (`devicePixelRatio` = density), so every number below can be
typed into CSS as `px`. "Phone" and "tablet" mean the *form* (§3.1). Measurements that differ are given as
`phone / tablet`.

Mockups (the visual spec) are in [`mockups/`](mockups/). Phone shots are 412 × 915 at 2×, tablet shots are 1280 × 800
(landscape) and 800 × 1280 (portrait) at 1×, in Dark and Solarized Light. They use the real `tokens.css`, the bundled
fonts, the real icon set and the fixture covers. The mobile token deltas live in
[`mockups/src/tokens.mobile.css`](mockups/src/tokens.mobile.css). M2 copies that file to `src/lib/mobile/` unchanged. The
index of shots is in §12.

---

## 1. Principles

The desktop app reads like a well-set book in a quiet window. On Android it must give the same impression in the hand:
the same warm themes, Literata titles over Inter UI, one accent, hairlines instead of boxes, and nothing moving while you
read. What changes is the body. A thumb replaces the mouse, there is no hover, the screen is smaller and turns, and the
system owns the edges.

### 1.1 What carries over unchanged

| Desktop rule | On Android |
|---|---|
| **The text is the interface.** Chrome exists only while you reach for it. | Same. The reader opens full-bleed and immersive (no status or navigation bar). A tap in the centre shows the chrome; the next tap on the page hides it. |
| **One accent per theme.** It marks the current thing. | Same tokens, same use: progress, the primary button, the selected tile, the current row's pill, switches that are on, the scrubber knob. Never decoration, never icons at rest. |
| **Quiet surfaces.** `--bg`, `--surface`, `--surface-2`, hairlines. | Same. Sheets are `--surface`, flyouts `--flyout-bg`. Reader chrome is `--chrome-bg-over` (95 % `--bg`, no blur) so nothing smears behind it. |
| **Space before lines.** | Same order: whitespace, then a `--border-soft` hairline, then a box. List rows have no dividers inside a group. |
| **Typography care.** Literata for book titles, the greeting and empty states; Inter for UI; tabular numbers for anything that ticks. | Same. Screen titles ("Settings", "Highlights") are **Inter 600**, not Literata. Literata appears only where a book or the library speaks. |
| **Calm motion.** 120–200 ms ease-out, 4 px drifts, no bounces. | Same for everything that fades or drifts. Things that *travel* (sheets, panels, pages) get up to 280 ms because they cover hundreds of dp (§2.9). Still no overshoot, no ripples. |
| **Themes.** Dark, Solarized Light, Light, Sepia, OLED Black, custom. Page Tint for fixed layouts. | All of them, identical values (`themes.ts` is the only source of colour). Android adds system-bar theming (§2.7) and "follow the system dark theme" on by default. |

**Don't** (in addition to the desktop list): use Material ripples, FABs, coloured app bars, elevation tints, Roboto, toasts
for things the screen already shows, a hamburger drawer, bottom navigation inside the reader, swipe-to-delete on
annotations (too easy to trigger while scrolling; use the menu and Undo), or haptics on page turns.

### 1.2 What changes for touch

1. **Thumb first on the phone.** Everything you do often while reading sits in the bottom 40 % of the screen: the tool
   row, the scrubber, the sheets. The top bar holds only Back, the title and two rare actions. One-handed use with the
   right thumb must reach every reader control except the top bar (which also has a back gesture equivalent).
2. **Two hands and space on the tablet.** Tablets are held in two hands or propped up. Their tools live in the top bar,
   like the desktop title bar, and big panels sit at the sides (Contents left, Notes right, as on desktop). In
   landscape the panels dock and the page makes room; in portrait they float over the page.
3. **No hover.** Anything the desktop shows on hover (tooltips, cover lift, "⋯" on rows) needs a touch equivalent: a
   long-press opens the item's sheet, labels sit under icons where the icon alone is ambiguous (the phone tool row), and
   every icon button keeps an `aria-label` for TalkBack.
4. **No keyboard by default, shortcuts when there is one.** The Command registry stays the spine: every button runs a
   Command. When a hardware keyboard is attached to a tablet (or a phone), the desktop keymap, Ctrl+K palette, `?`
   cheat sheet and focus rings all come back (§3.6).
5. **Direct manipulation beats dialogs.** Drag the scrubber, pinch the text, drag a sheet. Animations never block input:
   a new touch interrupts any running animation and takes over from its current position.
6. **Android owns the edges.** System back is the left/right edge swipe, so the reader never starts a page swipe in the
   system gesture insets, and every layer answers Back in a fixed order (§3.5).

---

## 2. Token deltas

Everything not listed here is the desktop token. The CSS is in `mockups/src/tokens.mobile.css`; it applies only under
`<html data-form="phone|tablet">`, so desktop rendering is untouched.

### 2.1 Type scale

| Token | Desktop | Phone | Tablet | Use on mobile |
|---|---|---|---|---|
| `--text-2xs` | 11 | 11 | 11 | section labels (caps, `--tracking-caps`, 600, `--muted`), format badges |
| `--text-xs` | 12 | 12 | 12 | captions, metadata, scrubber labels, the reader status line, tool labels (11 there) |
| `--text-sm` | 13 | 14 | 14 | secondary UI, buttons, chips, setting descriptions |
| `--text-md` | 14 | 16 | 16 | list primary text, setting labels, inputs (16 stops the IME zooming) |
| `--text-lg` | 16 | 18 | 18 | sheet, panel and dialog titles; the collapsed app bar title |
| `--text-xl` | 20 | 22 | 22 | screen titles on tablet detail panes |
| `--text-2xl` | 26 | 28 | 32 | large titles: "Good evening" (Literata 600), "Settings", "Highlights" (Inter 600) |
| `--text-3xl` | 34 | 34 | 34 | empty-state headlines (Literata 600) |

- Weights stay 400 / 500 / 600. Line height 1.5 for UI paragraphs, 1.35 for two-line rows, 1.2 for titles.
- **Font scale.** UI text follows the Android font size, clamped to 1.0–1.3: the platform layer sets the WebView's
  `textZoom` to 100 (so books are never scaled twice) and writes `--font-scale` on `<html>`; components multiply
  `font-size` by it. Reading text ignores it (the reader has its own size control). Above 1.3 the layout would break
  in bars; TalkBack users get the full scale inside sheets and settings, which reflow.

**Reading defaults** (`defaultTypography` per form; Typography Profiles are per Device and never sync, PRD D3):

| Setting | Desktop | Phone | Tablet |
|---|---|---|---|
| Font | Literata | Literata | Literata |
| Size | 19 | **17** | **20** |
| Line height | 1.6 | 1.6 | 1.6 |
| Paragraph spacing | 0.6 em | 0 em + 1.4 em indent | 0 em + 1.4 em indent |
| Margins | 6 % | **22 dp** each side (Narrow 14 · Normal 22 · Wide 32) | 6 % (min 40 dp) |
| Line width | 66 ch | n/a (the screen is the measure: ~42 ch at 17 dp) | 62 ch, centred |
| Columns | auto | 1 | 1 in portrait; 2 (a spread) in landscape when the window is ≥ 1000 dp wide |
| Hyphenation | on | on (needed at this measure) | on |
| Alignment | left | left | left |

Phone margins are fixed dp, not a percentage: 6 % of 412 dp is 25 dp, but 6 % of a 915 dp landscape phone is 55 dp and
wastes the line. The Text sheet shows three margin glyphs instead of a slider on phones (mockup `phone-typography`).

### 2.2 Touch targets and control sizes

| Token | Value | Use |
|---|---|---|
| `--touch` | 48 | Minimum hit area for everything tappable. Visible controls may be smaller; pad the hit area. |
| `--touch-gap` | 8 | Minimum dead space between two hit areas. |
| `--control-sm` | 32 | Chips (hit area padded to 48 vertically). |
| `--control-md` | 40 | Buttons, segmented controls, steppers, inline inputs. |
| `--control-lg` | 48 | Primary buttons in sheets and forms, search fields. |
| `--row-1` / `--row-2` / `--row-3` | 56 / 72 / 88 | One-line row, two-line row (settings with description), three-line row (search results with snippet). |
| `--icon-sm` / `--icon-md` | 20 / 24 | Icons in rows, chips and menus / in bars. |
| `--appbar-h` | 56 | Top app bars, the reader top bar. |
| `--appbar-large-h` | 104 | Large title before it collapses (library greeting row + section label). |
| `--bottomnav-h` | 64 | Phone bottom navigation (plus the gesture inset). |
| `--rail-w` | 80 | Tablet navigation rail. |
| `--reader-tools-h` | 64 | Phone reader tool row (icon 24 + label 11). |
| `--panel-w` | 360 | Tablet side panels (Contents, Notes, Search, Book details). |
| `--sheet-max-w` | 640 | A sheet never gets wider than this; on tablets anything wider becomes a side panel or popover. |

Icon buttons are 48 × 48 with a 24 icon. Bars put them edge to edge (no gaps: the 48 boxes already give 12 dp of air
around each glyph). Buttons are 40 tall, 18 dp side padding, radius `--radius-md`; primary ones in sheets are 48 tall.

### 2.3 Spacing and gutters

The 4 dp scale is unchanged (`--space-*`). Page gutters change:

| Window | `--gutter` | Notes |
|---|---|---|
| Phone | 16 | Lists, grids, sheets. Reader text uses its own margins (§2.1). |
| Tablet portrait / medium | 24 | |
| Tablet landscape / expanded | 32 | The desktop uses 40; 32 keeps 6 cover columns at 1280 dp. |

Between groups 24, between sections 32 (phone) / 36 (tablet). Grid gaps: phone 14 (column) × 20 (row), tablet 24 × 28.

### 2.4 Radii

Softer than desktop (fingers, rounded displays), same proportions. `--radius-xs` 4 (badges), `--radius-sm` 8 (row press
shape, phone covers, small tiles), `--radius-md` 12 (buttons, inputs, cards, toasts, menus), `--radius-lg` 16 (dialogs,
popovers, the selection menu), `--radius-xl` 24 (sheet top corners). Covers on tablets keep 8. Chips and switches are
`--radius-full`.

### 2.5 Elevation

Desktop shadows unchanged. Sheets use `--shadow-4` plus a 1 px `--border` (top and sides). Popovers and the selection
menu `--shadow-3`. Covers `--shadow-cover`. Flat content never has a shadow, and there is no Material elevation tint.

### 2.6 Safe areas and edge-to-edge

Target SDK 35 makes edge-to-edge mandatory, and the WebView's `env(safe-area-inset-*)` is unreliable across Android 10–15.
So the platform layer (M2) reads `WindowInsetsCompat` natively and writes:

- `--inset-top` = max(status bar, display cutout top) — 24–52 dp.
- `--inset-bottom` = navigation bar (gesture handle ≈ 16–24 dp, 3-button bar 48 dp) — 0 when hidden.
- `--inset-left` / `--inset-right` = cutouts and 3-button bars in landscape.
- `--ime-bottom` = keyboard height while it is open (`WindowInsetsCompat.Type.ime()`), animated with the IME
  (`WindowInsetsAnimationCompat`) so sheets ride up with the keyboard instead of jumping.

Rules: backgrounds always extend under the system bars; content and touch targets never sit under them. App bars pad
their top by `--inset-top`; bottom navigation, sheets and the reader tool row pad their bottom by `--inset-bottom`. The
reader page is laid out once, with the immersive insets (cutout only), and never re-lays out when bars show or hide.

### 2.7 System bars per theme

| State | Status bar | Navigation bar |
|---|---|---|
| Library, settings, any non-reader screen | Transparent over `--bg`; icons dark on light themes, light on dark (`isDark(theme)`). | Transparent, `isNavigationBarContrastEnforced = false`. With 3-button navigation: `--bg` at 92 % so the buttons stay legible. |
| A sheet or dialog with a scrim open | The scrim covers it; icons follow the *scrim's* luminance (light icons on Dark/OLED; dark icons on light themes, since the scrim is 42 % `--shadow`). | Same as the sheet's surface (`--surface`) when the sheet touches the bottom. |
| Reader, chrome hidden | **Hidden** (immersive, `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`). | Hidden. A swipe from the edge shows them transiently, over the page, without showing the chrome. |
| Reader, chrome shown | Shown, transparent; the top chrome (`--chrome-bg-over`) extends under it. | Shown; the bottom chrome extends under it. |
| Reader with "Show status bar" on | Always shown, transparent; the page's top inset includes it. | Hidden while reading. |

The window background is set natively to the last-used theme's `--bg` before the WebView paints (stored in
SharedPreferences on every theme change), so there is never a white flash. The Android 12+ splash screen uses `#1b1c1f`
(night) / `#fdf6e3` (day) with the app icon, then hands over to that background.

### 2.8 Icons

Same set, grid and stroke (`src/lib/ui/icons.ts`). Rendered at **24 in bars** (the 20-unit grid scaled 1.2×, so the
1.5 stroke reads as 1.8 dp, close to Android's weight) and **20 in rows, chips and menus**. Never at other sizes.

New icons, on the same 20 grid (SVG in `mockups/src/mock.js`, `EXTRA`), to add to `icons.ts`: `share`, `cloud-check`,
`brightness`, `gesture` (tap zones), `storage`, `qr`, `rotate-lock`, `devices`, `phone`. Existing ones used in new
roles: `annotations` (Notes tool), `speaker` (Listen), `text-size` (Text), `spread` (View options), `undo` ("Back to
p. 12" chip, Reset).

### 2.9 Motion

| What | Duration | Easing | Notes |
|---|---|---|---|
| Pressed state | `--dur-press` 80 in, 120 out | ease-out | `--pressed` overlay on the hit shape. Buttons and covers scale to 0.97, icon buttons 0.94. No ripple spread. |
| Chrome show | 120 | `--ease-out` | Fade + 8 dp drift from its edge (desktop drifts 4; bars are taller here). |
| Chrome hide | 160 | `--ease-in` | Reverse. |
| Sheet open | `--dur-sheet` 280 | `--ease-sheet` `cubic-bezier(.2,.9,.1,1)` | Slides from the bottom to its detent. Scrim fades in over 200. |
| Sheet close | `--dur-sheet-exit` 200 | `--ease-sheet-exit` | |
| Sheet drag release | 120–300 by velocity | `--ease-sheet` | Duration = remaining distance ÷ release velocity, clamped. A fling continues at the finger's speed and decelerates; it never overshoots. |
| Side panel (tablet) | 200 | `--ease-out` | Slides 24 dp + fades (desktop `slide`). Docked panels then resize the reading area once, at the end, and the book re-lays out once. |
| Popover, selection menu, toast | 160 | `--ease-out` | `fadeScale` from 0.98, 4 dp drift from the anchor side (desktop). |
| Screen push / pop (Library → Settings → a section) | `--dur-screen` 240 | `--ease-in-out` | Shared axis X: the new screen slides 32 dp and fades in; the old one fades out. Pop reverses. |
| Opening a book | 300 | `--ease-in-out` | The tapped cover grows into the page area and cross-fades into the first page (container transform). If the first page is not ready after 300 ms, the cover rests centred on `--bg` with the download/opening progress under it. |
| Closing a book | 240 | `--ease-in-out` | Reverse, landing on the book's cover in the library (or a fade if it scrolled away). |
| Page turn, tap | `--dur-page` 200 | `--ease-in-out` | "Slide": the current page moves out by its full width while the next page moves in (both pages are painted, no curl). "Fade": 150 cross-fade. "None": instant. |
| Page turn, swipe | follows the finger 1:1 | — | Release: completes if dragged > 25 % of the width or flung faster than 0.35 dp/ms; settles in 120–220 by velocity, else springs back in 160. |
| Theme change | 200 | `--ease-out` | Cross-fade via View Transitions, including the book (as desktop). |
| Progress ring / bar value | 200 | `--ease-out` | |

**Reduced motion** (Android "Remove animations", i.e. `ANIMATOR_DURATION_SCALE` = 0, which the WebView reports as
`prefers-reduced-motion`; or the in-app switch): every duration above becomes 0. Page turns are instant, sheets appear
at their detent, the book open/close transform becomes an instant swap. **Direct manipulation stays**: a dragged page or
sheet still follows the finger, because that is input, not animation.

### 2.10 Haptics

Through the platform layer (`performHapticFeedback`, so the system "Touch feedback" setting is respected). Never on page
turns, scrolling, opening sheets or ordinary taps.

| Moment | Constant |
|---|---|
| Long-press starts a text selection or opens a book's sheet | `LONG_PRESS` |
| A highlight is created, a bookmark is toggled, a book is marked finished | `CONFIRM` (API 30+; `CONTEXT_CLICK` below) |
| The scrubber crosses a chapter tick; each step of pinch-to-resize text; a slider passes a detent | `CLOCK_TICK`, at most one per 80 ms |
| A selection handle snaps to a word boundary | `TEXT_HANDLE_MOVE` (API 27+) |
| Wrong password, a failed action | `REJECT` (API 30+; nothing below) |

### 2.11 Highlight ink

The four highlight fills (`--hl-*`) are deep on dark themes so text stays readable on them, which makes small marks
(swatches in the selection menu, colour bars in annotation lists, filter dots) muddy. Add four derived tokens for marks
only, never for fills:

```css
:root[data-theme-kind='dark']  { --ink-yellow: color-mix(in oklab, var(--hl-yellow) 55%, #f2c45a); /* green #7fc493, blue #7fb0e6, pink #e48ab4 */ }
:root[data-theme-kind='light'] { --ink-yellow: color-mix(in oklab, var(--hl-yellow) 70%, #d9a514); /* green #6fa35a, blue #4f8fcf, pink #d9708f */ }
```

(Full rules in `mockups/src/mock.css`. Desktop can adopt them too; that is the desktop owner's call.)

---

## 3. Navigation model

### 3.1 Form and window class

Two independent attributes on `<html>`, set by `src/lib/platform/`:

- **`data-form`** = `phone` | `tablet`, from the device's smallest width (`Configuration.smallestScreenWidthDp ≥ 600` →
  tablet). Fixed for the life of the process. It chooses the type scale, the reading defaults, and the reader's tool
  placement (bottom on phones, top on tablets).
- **`data-window`** = `compact` (< 600 dp wide) | `medium` (600–839) | `expanded` (≥ 840), from the *current window*.
  Re-evaluated on every resize (rotation, split screen, freeform windows, foldables). It chooses the layout: bottom
  navigation or rail, sheets or side panels, single pane or master-detail.

On a **phone** the window class is always treated as `compact` for layout, even in landscape (a 915 × 412 window is wide
but too short for rails and docked panels). Phone landscape only changes the reader (§5.4.10) and the number of grid
columns. A **tablet** in a third of a split screen is `compact` and gets the phone layouts with tablet type.

| | Phone (any orientation) | Tablet medium (portrait, ~800 dp; half split) | Tablet expanded (landscape, ~1280 dp) |
|---|---|---|---|
| App navigation | Bottom navigation | Navigation rail | Navigation rail |
| Library grid | 3 columns portrait, 5–6 landscape | 4 columns | 6 columns |
| Book details | Bottom sheet | Side sheet over the grid (scrim) | Side panel, docked: the grid narrows |
| Reader tools | Bottom tool row + scrubber; top bar holds Back, title, Search, Bookmark, More | Top bar holds every tool; bottom bar holds the scrubber | Same as medium |
| Contents / Notes / Search in book | One bottom sheet with tabs | Side sheets over the page (Contents left, Notes and Search right) | Docked side panels: the page makes room |
| Text, Theme, View settings | Bottom sheets (half height, page visible above) | Popover anchored under its tool | Popover anchored under its tool |
| Selection menu | Floating menu above the selection | Same | Same |
| Lookup, footnotes | Bottom sheet | Popover next to the selection | Popover next to the selection |
| Highlights screen | List | List with the book filter as a chip row | Master-detail: books (320) + highlights |
| Settings | Stacked: list → section | Master-detail (260 + rest) | Master-detail (300 + rest) |
| Two-page spread | Off (landscape comics: on) | Off | On for reflow and portrait-shaped PDF/comic pages |

### 3.2 Phone

```
Library ──▶ Reader                      Bottom navigation (64 + inset):  Library · Highlights · Search
   │  └──▶ Book sheet                   Settings: gear in the Library header (a pushed screen, no tab)
   ├──▶ Settings ──▶ section            Sync status: cloud icon in the Library header (opens Settings › Sync)
Highlights ──▶ Reader (at the highlight)
Search ──▶ Reader (at the hit) / Book sheet
```

- **Three destinations** in the bottom navigation: **Library**, **Highlights** (the library-wide highlights view, SPEC
  99) and **Search** (titles, authors, highlights and full text, SPEC 31–32). Settings is used rarely and lives behind the
  gear; three tabs keep each label wide and the bar calm.
- The bottom navigation **hides on scroll down and returns on scroll up** (and at the top of the list), sliding 64 dp in
  200 ms. It never appears in the reader.
- Each tab keeps its own scroll position and state. Re-tapping the current tab scrolls to the top; on Search it focuses
  the field.
- The reader is a full-screen layer above the tabs. Closing it returns to the tab it was opened from, scrolled where it
  was.

### 3.3 Tablet

- A **navigation rail** (80 dp, left, `--bg`, `--border-soft` right hairline): the app mark at the top (36 dp tile, the
  accent Q), then Library, Highlights, Search; at the bottom the sync status ("Synced", "Syncing", "Offline", "Sync
  error", with the same icons as §5.7) and Settings. Items are 56 × 32 pills with 12 dp labels; the current one has the
  `--accent-soft` pill (mockup `tablet-library`).
- The reader hides the rail and takes the whole window. Settings keeps the rail (it is a destination on tablets).
- **Portrait (medium)**: panels are *side sheets* (360 dp, `--surface`, `--shadow-4`, scrim over the rest) that slide
  from their side. The page underneath does not re-layout.
- **Landscape (expanded)**: panels *dock*. They take their width from the reading area, which re-lays out once (a spread
  drops to one column when the remaining width is < 1000 dp), exactly like the desktop after T16. One panel per side;
  opening Notes while Search is docked on the right replaces it.
- Rotating keeps every open panel: a docked panel becomes a side sheet in portrait and docks again in landscape.

### 3.4 Multi-window and resizing

- `android:resizeableActivity="true"`; supports split screen, freeform windows and pop-up view. The layout reacts to
  `data-window` changes within one frame; the reader keeps its Locator and re-lays out once after the resize settles
  (debounce 150 ms, so a drag-resize does not re-paginate every frame).
- A tablet in split screen at 50 % is `medium`; at 33 % `compact` (phone layout, tablet type).
- Configuration changes are handled in-process (`configChanges="orientation|screenSize|smallestScreenSize|screenLayout|
  keyboard|keyboardHidden|density|uiMode"`) so the WebView is never recreated.

### 3.5 Back and predictive back

Android 13+ predictive back is enabled (`android:enableOnBackInvokedCallback="true"`). The platform layer turns the back
gesture into `back.progress(0..1, edge)`, `back.commit` and `back.cancel` events; the topmost layer animates with the
progress and the shell pops it on commit. Back always closes **one** layer, top first:

| Order | Layer | Predictive animation | On commit |
|---|---|---|---|
| 1 | Text selection | — | Clears the selection and its menu. |
| 2 | Popover, menu, selection menu, lookup or footnote popover | Scales to 0.95 and fades with progress | Closes. |
| 3 | Dialog | Same | Same as Cancel (a note with changes asks "Discard this note?" first). |
| 4 | Bottom sheet or side sheet | Follows the gesture: slides toward its edge by up to 25 % of its size | Closes. A sheet at its full detent closes entirely (not to half). |
| 5 | Docked panel (tablet landscape) | Slides 24 dp toward its edge with progress | Closes; the page re-lays out. |
| 6 | Find bar (in-book search), read-aloud expanded player | Fades | Closes (read-aloud keeps playing; the mini player stays). |
| 7 | Library selection mode, library search field with text | — | Leaves selection mode / clears the query. |
| 8 | Reader | The page scales to 0.92 with a 24 dp corner radius and the library (kept mounted underneath) shows around it; past 40 % the book's cover outline appears where it will land | Closes the book (the §2.9 close transform finishes from the current scale). |
| 9 | Pushed screen (a settings section, Settings, Sync) | Shared-axis peek: the screen moves 32 dp right and the previous one fades in | Pops. |
| 10 | Non-Library tab (Highlights, Search) | — | Switches to Library. |
| 11 | Library | System back-to-home animation | The app goes to the background (never finishes the activity, so reopening is instant). |

- **The reader chrome is not a layer.** Back with the chrome showing closes the book. (A back that only hides the bars
  would make every exit two gestures, and predictive back would preview the wrong thing.)
- Back never walks the reading history. Jumps are undone with the "Back to p. 12" chip (§5.4.8) or Alt+← on a keyboard.
- Page swipes must not start inside the system gesture insets (`WindowInsetsCompat.Type.systemGestures()`, about 24 dp
  on each side). Taps there still count as tap zones. No gesture exclusion rects are used in the reader; the scrubber,
  which sits near the bottom edge, requests a 200 dp-high exclusion only while it is visible.

### 3.6 Keyboards, mice and styluses

- When `Configuration.keyboard == KEYBOARD_QWERTY` (any form), the desktop keymap is live, with the same contexts and the
  same defaults (SPEC Implementation Decisions), plus: Esc = Back, Ctrl+W = close book. Ctrl+K opens the palette as a
  centred sheet (560 wide on tablets, full width on phones). `?` opens the cheat sheet. `:focus-visible` rings appear.
  Settings › Keyboard (the shortcuts editor) is listed once a keyboard has ever been connected.
- With a mouse or trackpad (`(hover: hover) and (pointer: fine)`), hover states and tooltips come back, right-click
  opens the same sheet or menu as a long-press, the wheel scrolls/turns pages, and Ctrl+wheel zooms.
- A stylus behaves like a finger, except that a stylus press-and-drag on text selects immediately (no long-press wait).

---

## 4. Mobile components (`src/lib/mobile/`)

The desktop components (`src/lib/ui`) are reused wherever they work by touch: Switch, Slider, SegmentedControl, Tabs,
TextField, SearchField, ProgressBar, ProgressRing, Skeleton, EmptyState, ColorPicker, Card's cover rendering. They
get the mobile tokens automatically. New primitives:

| Component | Spec |
|---|---|
| `BottomSheet` | `--surface`, top radius 24, 1 px `--border` (top and sides), `--shadow-4`. Handle 32 × 4 `--border-strong`, 10 dp from the top, centred; the whole top 24 dp is a drag area. **Detents** per use: `auto` (content height, max 90 %), `half` (≈ 50 %, the page or library visible above), `full` (top at `--inset-top` + 8). Drag between detents; content scrolls only at the top detent (nested scrolling hands over at the list's top). Scrim `--scrim` (lighter, 18 %, for lookup and footnotes so the passage stays readable). Max width 640, centred on wide windows. Closes on Back, a tap on the scrim, or a downward fling. Focus is trapped while open; TalkBack announces its title. |
| `SidePanel` | Tablet. 360 wide, `--surface`, 1 px `--border` on its inner edge. Header 56: title (`--text-lg` 600), trailing actions, a close button. Docked (expanded) or floating with scrim and `--shadow-4` (medium). |
| `AppBar` | 56 + `--inset-top`. Leading Back (48), title (`--text-lg` 600, or a two-line title: 16/600 + 12 muted), trailing icon buttons. `large` variant: the title at `--text-2xl` on its own 64 dp row below, collapsing into the bar on scroll (cross-fade over the first 48 dp of scroll). |
| `BottomNav` | 64 + `--inset-bottom`, `--chrome-bg-over` with a `--border-soft` top hairline, `backdrop-filter: blur(20px)` (allowed here: library covers scroll under it, never text). Three items: 24 icon in a 56 × 30 pill + 12 label. Current: `--accent-soft` pill, `--text` label; others `--muted`. |
| `NavRail` | §3.3. |
| `ActionList` | Rows of `--row-1` (or `--row-2` with a description), 20 icon at the gutter, 16 gap, label `--text-md`. Trailing value (`--text-sm` muted), a switch or a chevron. Destructive rows use `--danger` for icon and label and sit last, after a `--border-soft` divider. |
| `Chip` | 32 tall (48 hit), pill, 1 px `--border`, `--text-sm` 500, count in `--text-xs` muted. Selected: `--accent-soft` fill, no border. A row of chips scrolls horizontally with a 16 dp fade at the trailing edge, never wraps. |
| `Stepper` | `--control-md` tall, `--surface-2`, radius 12: `−` / value / `+` cells, 52 wide each, hairline separators. Used for text size and storage limit. Long-press repeats every 120 ms. |
| `Snackbar` | §5.9. |
| `SelectionMenu` | §5.4.12. |
| `CoverTile` | The desktop `Card` cover at radius 8 (6 on the phone grid) with spine shading, format badge (top-left, 9.5 dp caps on 55 % black), progress hairline (3 dp, accent) on the bottom edge, and the **state badge** (top-right, 26 dp circle, 88 % `--bg`, `--shadow-2`): `cloud` (not downloaded), a progress ring (downloading; dashed when queued), `warning` (missing or failed). Finished books show a check in the meta line, not on the cover. |
| `PullToSync` | Library only, when paired: pulling down past 72 dp shows the `sync` icon rotating with the pull distance; release runs `sync.now`. It never shows a Material spinner. |

Press feedback everywhere: `--pressed` overlay on the hit shape (rows: full width, radius 8 inset 8 dp from the gutters;
icon buttons: a 40 circle) appearing in 80 ms.

---

## 5. Screens

Each screen lists phone first, then what the tablet does differently. Copy is final unless marked *(draft)*.

### 5.1 Library

Mockups: `phone-library-*`, `phone-library-empty-dark`, `tablet-library-landscape-*`, `tablet-library-portrait-dark`.

**Phone (412 × 915)**

```
┌ status bar (transparent) ─────────────────────── 32 ┐
│ Good evening                    ☁✓   +   ⚙       64 │ Literata 600 28 · icon buttons 48
│ CONTINUE READING                                 32 │ caps label
│ ┌────┐ Moby-Dick;              ┌────┐               │ carousel: card 324 wide, 16 gap, next card peeks
│ │92× │ or, The Whale           │    │               │ cover 92×138; title Literata 600 19/1.2 (2 lines)
│ │138 │ Herman Melville          ...                 │ author 14 muted; progress 3dp + "42%" 12 muted
│ └────┘ ━━━━━━──── 42%                               │ "Ch. 41 · 6 h 12 min left" 12 muted
│        Ch. 41 · 6 h 12 min left                     │
│ LIBRARY · 42          ⇅ Recent   ☰   ⫶          48 │ caps label · sort button · view toggle · filter
│ (All 42) (Fiction 13) (Comics 7) (Classics 8) →   │ chips, horizontal scroll
│ ┌───┐ ┌───┐ ┌───┐                                   │ grid: 3 columns, 14 × 20 gaps
│ └───┘ └───┘ └───┘   title 13/500 1 line             │ meta: author 12 muted · right: "68%", "1.4 MB",
│                     author ····· 68%                │       "New", ✓, "File missing"
├─────────────────────────────────────────────────────┤
│   [▥ Library]      ✎ Highlights      ⌕ Search    64 │ bottom nav (hides on scroll down)
└────────────────────────────────────── gesture 24 ───┘
```

- **Greeting** follows the desktop ("Good morning" 5–12, "Good afternoon" 12–18, "Good evening" 18–5). The header
  collapses on scroll: the greeting fades and "Library" (`--text-lg` 600) appears in a 56 dp bar with the same icons.
- **Header icons**: sync status (§5.7; hidden when never paired), Add (`plus`, §5.1.6), Settings.
- **Continue reading**: the 3 most recently opened unfinished books (desktop rule), as a horizontal carousel with snap.
  The card is all one target (opens the book where you left off); there is no Resume button on the phone, since the
  whole card is a button and a second one would add noise. Long-press → Book sheet. Synced books that are not
  downloaded show the cloud badge on the cover; tapping one downloads and opens it (§5.4.1). Hidden when empty, when a
  filter, collection or search is active, or by the setting.
- **Toolbar row**: "LIBRARY · 42" (count follows the filter), sort button (`sort` icon + the current order's short name:
  Recent, Added, Title, Author, Progress) → Sort sheet; view toggle (`list`/`grid`); filter (`filter`, with a 6 dp
  accent dot when any filter is active) → Filter sheet.
- **Collection chips**: "All" then each collection with its count, then a `+` chip ("New collection"). Long-press a
  collection chip → menu: Rename… · Keep offline on this phone (switch, when paired; PRD 15) · Delete (books are kept).
- **Grid**: `repeat(3, minmax(0, 1fr))` in portrait (covers ≈ 117 × 176), `repeat(auto-fill, minmax(112px, 1fr))` in
  landscape. The tile: cover, then title (13/500, 1 line, ellipsis) 8 dp below, then a meta line (12 muted): author
  (ellipsis) on the left; on the right one status, in priority order: "File missing" (replaces the author) · download
  progress "38%" · cloud size "1.4 MB" · reading progress "68%" · a check (finished) · "New" (never opened).
- **List view**: rows of 72: cover 36 × 54 (radius 4), title 16/500 + author 14 muted, right column: status as above, and
  for started books a 48 dp progress bar under the number.
- **Tap** a cover → open (§5.4.1). **Long-press** → `LONG_PRESS` haptic, the cover scales to 0.97, then the Book sheet
  (§5.3).
- **Pull to sync** when paired (§4).

**Tablet** (rail, mockups at 1280 and 800):

- Header row (88 dp): greeting `--text-2xl` (32) Literata; on the right the search field (340 wide, 44 tall,
  "Titles, authors and text" → Search tab with the query), the grid/list segmented control, Sort ("⇅ Recent"),
  Filter, and a secondary "+ Add" button. In portrait the header wraps: greeting + Add on the first row, the toolbar on
  the second with the field growing (mockup `tablet-library-portrait-dark`).
- Continue reading: 3 tiles in a row in landscape, 2 in portrait (desktop layout: cover 100 × 150, title Literata 19,
  author, progress, time left). No carousel.
- The "LIBRARY · 42" label sits left with the collection chips right-aligned on the same row (they scroll if they do not
  fit).
- Grid: `repeat(auto-fill, minmax(150px, 1fr))`, gaps 24 × 28 → 6 columns landscape, 4 portrait.
- Book details open as a side panel (§5.3).
- With a mouse: hover lifts covers 3 dp (desktop), right-click = long-press.

#### 5.1.1 Synced vs Local, download states

PRD 12: **All is the default view**, listing every Synced Book plus this phone's Local Books. The filter sheet has a
segmented control at the top: **All · On this phone** (tablet: "On this tablet"). When "On this phone" is active, a
removable chip "On this phone ×" leads the chip row.

| State | Cover badge | Meta (right) | Tap |
|---|---|---|---|
| Local Book, file present | — | progress / New / ✓ | Open |
| Synced, downloaded | — | progress / New / ✓ | Open |
| Synced, not downloaded | `cloud` | size, "1.4 MB" | Download and open (§5.4.1) |
| Queued download | dashed ring | "Waiting" | Book sheet (Cancel download) |
| Downloading | ring with progress | "38%" | Book sheet (progress, Cancel download) |
| Download failed | `warning` | "Retry" in `--danger` | Retry |
| Local Book, file missing (folder unmounted, SAF permission revoked, file deleted) | `warning`, cover at 35 % opacity, greyscale | "File missing" (replaces author) | Book sheet in its missing state |
| Can't open on this device (PRD 27; for example a format added later) | `info` | "Can't open here" | Book sheet with the reason |

Kept books (PRD 14) show no badge in the grid (it would be noise); the Book sheet shows the "Keep on this phone" switch on.

#### 5.1.2 Sort and Filter sheets (phone) / popovers (tablet)

- **Sort** (auto-height sheet): title "Sort by", radio rows (56): Recently read · Recently added · Title · Author ·
  Progress. The current row shows a `check` in `--accent`. Choosing applies immediately and closes the sheet.
- **Filter** (half sheet): title "Filter" + a "Reset" text button (visible when anything is set). Sections:
  "Show" segmented **All · On this phone** (only when paired); "Status" chips Unread · Reading · Finished (multi-select);
  "Format" chips EPUB · PDF · Comics · Other; "Collection" chips (same as the row). Changes apply live behind the sheet;
  the count in the title updates ("Filter · 13 books").
- Tablet: both open as popovers (360 wide) anchored under their buttons.

#### 5.1.3 Collections

Created from the `+` chip, from the Book sheet ("Collections" → a sheet of check rows with "New collection…" at the
bottom), or from multi-select. "New collection" is a dialog with one field ("Name"), Cancel / Create. Same-name merge
rules are the server's (PRD D14).

#### 5.1.4 Multi-select

Entered from the Book sheet's "Select" action (or Ctrl/Shift+click with a mouse). The header becomes a contextual bar:
`close` · "3 selected" · `download` (when any selected book is not downloaded; PRD 13a) · `collection` · `more` (Mark as
finished · Mark as unread · Remove download · Add to Library (Local Books, when paired) · Remove from library…). Covers
show a 24 dp check circle top-right (accent fill when selected, `--chrome-bg-over` ring otherwise). Taps toggle. The
bottom navigation hides. Back leaves selection mode.

#### 5.1.5 Empty state

Mockup `phone-library-empty-dark`. Centred column at 36 % of the height: a small stack of three blank covers (64 × 96,
rotated −9° / 0° / +8°, the middle one `--surface` with an accent `plus`), then **"Bring your books"** (Literata 600 34),
then "Import PDFs, EPUBs and comics from this phone, or choose a folder that Quire checks each time you open it."
(`--text-md` muted, max 340), then a primary **Import books** and a secondary **Add a folder** (full width, 48, 10 apart),
then "Have a Quire Server? **Pair this phone**" (link in `--accent`, 600). When paired and the Remote Library is empty,
the copy reads "Your Quire library is empty. Add books here or on any device and they’ll appear everywhere."

- *First scan* of a picked folder: the same layout, headline "Looking for books…", line "37 found so far", no buttons.
- *Filter with no results*: inline (not page) empty state: "Nothing matches" (Literata 600 22) + "Clear filters" button.

#### 5.1.6 Import and folders

The `+` button opens an auto-height sheet ("Add books"):

| Row | Action |
|---|---|
| `import` **Import files** · "Copies them into Quire" | SAF `ACTION_OPEN_DOCUMENT`, multiple, MIME filter for every supported type. Files are fingerprinted; known ones re-link (no duplicate, toast "Already in your library"). New ones are copied into app storage `files/library/` and appear with a skeleton cover, then their cover. Progress: snackbar "Importing 3 books…" → "Added 3 books". |
| `folder` **Add a folder** · "Reads books in place" | SAF `ACTION_OPEN_DOCUMENT_TREE`, persisted permission. Scanned now, then **rescanned on every app resume** (and on pull-to-sync). No live watching (agreed). Settings › Library & storage lists the folders. |
| `cloud` **Pair with a Quire Server** | Only when unpaired → Settings › Sync. |

Opening a file from another app (§6.1) also imports it. Files Quire copied are Quire's to delete; files in picked
folders are never deleted by Quire (PRD 29).

### 5.2 Search

Phone: the **Search** tab. Tablet: the rail's Search, or the library header field.

- App bar replaced by a search field (48 tall, autofocus, IME action "Search", `search` icon, clear `×` when not empty).
  Placeholder: "Titles, authors, highlights and text".
- **Before typing**: "RECENT" with the last 8 queries (rows with `history` icon, a trailing `×` removes one), and an
  index status line at the bottom: "Text search covers 186 of 214 books. The rest are being indexed." (hidden when
  complete).
- **While typing** (debounced 150 ms): titles and authors (cheap) and highlights update live. Full-text (FTS) runs 400 ms
  after typing stops and on submit.
- **Results**, grouped with caps labels and counts:
  - "BOOKS · 3": list-view rows (§5.1).
  - "HIGHLIGHTS · 5": the first 3 highlight cards (§5.5), then "See all 5" → Highlights tab filtered by the query.
  - "IN BOOKS · 27": grouped by book: a header row (cover 24 × 36, title 14/600, "12 matches") and up to 3 result rows
    (`--row-3`): chapter + page caption (12 muted), then a two-line snippet in Literata 15 with the match in 600 weight on
    `--accent-soft`. "Show all 12" expands. Tapping a hit opens the book at the match with the find bar active (§5.4.11).
- Synced books that are not downloaded are searchable by metadata and highlights (they sync), and by text only if this
  device indexed them before (derived data never syncs; PRD D3).
- No results: "No matches for ‘whale’" (Literata 600 22) and the index status line.
- Tablet expanded: two columns: Books + Highlights (left, 400) and In books (right).

### 5.3 Book details and actions

Mockup `phone-book-sheet-*`. Phone: bottom sheet, `auto` detent (max 90 %), from a long-press anywhere a book appears
(library, search, continue reading). Tablet: side panel (360; docked in landscape, floating in portrait).

- **Header**: cover 84 × 126 (tablet 120 × 180) + title (Literata 600 21/1.2, 3 lines), author (14 muted), then a meta
  block (12 muted, 1.5): a status line with an icon — `cloud` "In your Quire library · not on this phone",
  `check-circle` "Downloaded · kept on this phone", `folder` "In Books/Fiction (folder)", `phone` "Only on this
  phone" — and "EPUB · 1.4 MB · About 14 h · Added 3 Nov". For started books: progress bar + "42% · 3 h 43 min left ·
  read today".
- **Buttons** (48, side by side): primary **Read** / **Resume** / **Read again**; secondary **Download** (not downloaded)
  or **Share** (downloaded; shares the file via the share sheet) — while downloading the secondary shows the progress
  ("38% · Cancel").
- **Actions** (`ActionList`, rows 56/72, conditional):
  - `lock` Keep on this phone (switch, "Never removed to free space") — Synced only.
  - `download` Remove download ("Frees 1.4 MB. Your place and notes stay.") — Synced and downloaded.
  - `cloud` Add to Library ("Upload it so your other devices get it") — Local Book, paired. Shows upload progress inline.
  - `collection` Collections (trailing: "Fiction, Classics") → check-row sheet.
  - `check-circle` Mark as finished / Mark as unread.
  - `edit` Edit details → full-screen editor (phone) / dialog (tablet): Title, Author, Series, Series number, Cover
    ("Choose image" via the photo picker, "Use page…" for PDFs/comics, "Reset to original").
  - `annotations` Highlights & notes (trailing count) → Highlights filtered to this book.
  - `export` Export highlights (Markdown, §5.6 Data).
  - `info` Open with another app (Local Books whose file the phone owns; replaces "Reveal in Explorer").
  - `grid` Select → multi-select (§5.1.4) with this book selected.
  - divider, then `trash` **Remove from library…** in `--danger`.
- **Remove** asks first (dialog). Synced Book: "Remove ‘Dune’ from your Quire library? It moves to the server’s Trash on
  every device for 30 days. Highlights and notes stay with it." → Cancel / **Remove**. Local Book: "Remove ‘Walden’ from
  this library? The file stays where it is." (Imported copies: "The copy Quire imported is deleted.") After removing, a
  snackbar "Removed ‘Dune’ · Undo".
- **Missing state**: the status line reads `warning` "File not found · last seen in Books/Fiction"; buttons: primary
  **Locate file** (SAF open; a fingerprint match re-links, otherwise "That’s a different file" error) and secondary
  **Remove**. If the cause is a revoked folder permission: "Quire lost access to this folder" + **Allow access again**.

### 5.4 Reader

#### 5.4.1 Opening

- Tap a cover → the cover grows into the page (§2.9) → the first page at the stored Locator. On the phone the system bars
  hide as the transform ends.
- **Not downloaded**: the cover rests centred (180 dp wide), title under it (Literata 600 20), then a progress bar (240,
  3 dp) and "Downloading · 2.1 of 4.2 MB", then a subtle **Cancel**. When done, it cross-fades into the page. **Offline**:
  `cloud-off` "You’re offline" / "Dune isn’t on this phone yet. It will download the next time you’re online." with
  **Download when online** (queues it) and **Back**. Metered network with "Wi-Fi only" on: opening still downloads (PRD
  13: an explicit open is an explicit request), with the size shown first if over 50 MB: "Download 312 MB over mobile
  data?" → Cancel / Download.
- **Sync moved your place** while you were away: snackbar "Moved to p. 214 from Desktop · Undo" (PRD 21).
- The reader opens with the chrome **hidden**. The first time ever, it shows the chrome for 2 s and a one-line hint at
  the centre ("Tap the middle for tools. Tap the sides to turn.") that fades with it.

#### 5.4.2 Layout, chrome hidden

Mockup `phone-reader-reading-*`.

- **Phone**: the page is the whole screen. Reflow text box: top = `--inset-top` (cutout only, immersive; else 24) + 20,
  sides = the margin setting (22), bottom = 40. Fixed layouts fill the screen.
- **Status line** (not chrome; always there unless Focus mode): 12 dp `--muted`, tabular, baseline 14 dp above the
  bottom, inset by the text margins. Left and right slots are settings: left **Time left in chapter** ("9 min left in
  chapter") · Chapter title · Clock · Nothing; right **Page** ("214 / 512") · Percent · Battery ("82%") · Nothing.
- **Progress line**: 2 dp at the very bottom edge, `--track` with `--accent` fill (desktop's line).
- **Bookmark ribbon**: when the page is bookmarked, a 14 × 24 `--accent` ribbon (notched bottom) hangs from the top-right
  at x = width − 28.
- Footnote markers, links and highlights render as on desktop. A highlight with a note gets the 7 dp accent note dot.
- **Tablet**: text measure 62 ch centred; status line at 48 dp from the sides; in landscape with spread, each page gets its
  own folio and the status line spans the spread.

#### 5.4.3 Tap zones and gestures

Tap zones (Settings › Reading; mockup `tablet-settings-landscape-*`). The **centre box** (30–70 % × 33–67 %) always
toggles the chrome.

| Layout | Back | Next |
|---|---|---|
| **Edges** (default) | left 30 % | the rest (a right thumb can turn from anywhere on the right) |
| Halves | left half | right half |
| Top / bottom | top half | bottom half |
| Forward only | — | everywhere (backward by swipe only) |

"Mirror for left hand" swaps Back and Next. **Right-to-left books** (manga, Arabic/Hebrew EPUBs) mirror automatically.

| Gesture | Paginated (EPUB pages, PDF/comic pages) | Scrolled (EPUB scroll, PDF continuous, webtoon) |
|---|---|---|
| Tap in a zone | Turn (§2.9). Fixed layouts with double-tap zoom on wait 220 ms for a second tap before turning. | Scroll by 85 % of the viewport (200 ms smooth). |
| Tap the centre | Toggle the chrome | Toggle the chrome |
| Tap a link / footnote / highlight | Follow it / footnote popup / highlight menu (the hit area pads the target to 32 dp tall) | Same |
| Horizontal swipe | Turn, following the finger | — |
| Vertical swipe | Nothing (reserved) | Native momentum scroll |
| Long-press on text | Select a word (§5.4.12) | Same |
| Long-press on an image (EPUB) / a page (PDF scan, comic) | Image viewer: full screen, pinch to zoom, Share, Save image | Same |
| Pinch | Reflow: change text size in profile steps (one `CLOCK_TICK` per step, a centred HUD "18" for 600 ms; setting, on by default). Fixed: zoom 1×–5× around the fingers. | Same |
| Double-tap (fixed layouts only, setting on) | Toggle fit ↔ 2.5× at the point | Same |
| Two-finger tap | Toggle the chrome (accessibility alternative) | Same |
| Volume keys (setting) | Down = Next, Up = Back; long-press 600 ms = next/previous chapter | Scroll by 85 % |

While a fixed-layout page is zoomed past fit, one-finger drags pan, tap zones turn off (taps only toggle the chrome), and
a swipe turns the page only after the pan reaches the page's edge and continues.

#### 5.4.4 Chrome shown — phone

Mockup `phone-reader-epub-*`. A centre tap shows it (§2.9). It stays until a tap on the page outside the chrome, a page
turn, or Back. **There is no idle timer on touch**: hiding the scrubber under a thumb that is reading it would be hostile.

- **Top** (`--inset-top` + 56, `--chrome-bg-over`, hairline below): `back` (closes the book), a two-line title
  ("Moby-Dick; or, The Whale" 16/600 ellipsis, "Chapter 41 · Moby Dick" 12 muted), `search` (§5.4.11), `bookmark` /
  `bookmark-filled` (toggles this page; `CONFIRM` haptic; snackbar only on remove: "Bookmark removed · Undo"), `more-vertical`
  → menu: Go to page… · Book details · Focus mode · Line guide · Auto-scroll (scrolled books) · Lock rotation · Share
  book · Export highlights · Settings.
- **Bottom** (`--chrome-bg-over`, hairline above, padded by `--inset-bottom`):
  1. Chapter row (36): chapter title (14/500, ellipsis) left; "9 min left in chapter" (12 muted) right.
  2. Scrubber row (48): `skip-back` (previous chapter) · scrubber · `skip-forward` (next chapter). Track 4 dp, ticks
     2 × 10 dp `--border-strong` at top-level chapter starts (none when > 60 chapters), knob 20 dp `--accent` with a
     5 dp `--accent` 20 % halo. The whole 48 dp row height is the hit area.
  3. Labels row (24): "Page 214 of 512" left; "42% · 6 h 12 min left" right (12 muted, tabular).
  4. Tool row (64, hairline above): **Contents** (`toc`) · **Text** (`text-size`; PDFs and comics: **View**, `spread`) ·
     **Theme** (`theme`) · **Listen** (`speaker`) · **Notes** (`annotations`). 24 icons over 11 dp labels, `--muted`;
     the tool whose sheet is open is `--accent`.
- **Scrubbing**: dragging the knob shows a floating label 40 dp above it (`--flyout-bg`, radius 12, `--shadow-3`):
  "p. 230 · 42 The Whiteness of the Whale" (fixed layouts add an 84 × 118 thumbnail). The page does **not** move while
  dragging (cheap, and the place is not lost); release jumps there and offers the "Back to p. 214" chip. A tap on the
  track jumps too. `CLOCK_TICK` on each chapter tick crossed.
- "Time left" uses the desktop estimator (reading sessions from every device, PRD 26). It is omitted until there are 10
  pages of history: the label then reads "42%".

#### 5.4.5 Chrome shown — tablet

Mockups `tablet-reader-pdf-landscape-*`, `tablet-reader-epub-portrait-dark`.

- **Top** (`--inset-top` + 56): `back` + "Library" (text button), the title in one line ("**On Margins and Measure** · 2
  Proportion", 14, chapter muted, chapter gives way first), then tools: Contents (`toc`) · Search · | · View (`spread`,
  PDF/comic) or Text (`text-size`, reflow) · Theme · Listen · Notes · | · Bookmark · More. 48 dp buttons, 1 × 24 dp
  separators.
- **Bottom** (64): "Pages 48–49 of 212" (14; "of 212" muted), the "Back to p. 12" chip when there is history, the
  scrubber (flex), "12 min left in chapter · 23%" (12 muted). No tool row.
- Scrubber drag shows the page thumbnail preview above the knob (mockup).

#### 5.4.6 Fixed layout: PDF

- **Phone portrait**: continuous vertical scroll, fit width (the desktop default for PDFs). Pages separated by 8 dp of the
  surround colour. The "View" sheet offers: Layout **Scroll** · Pages · (Spread hidden on phones in portrait) ; Fit
  **Width** · Page ; Page Tint **Smart** · Invert · Original ; Rotate (`rotate`, 90° steps). All remembered per book
  (SPEC 50, 64).
- **Phone landscape**: fit width, scroll. A two-page spread is offered only if the pages are landscape-shaped.
- **Tablet portrait**: single page, continuous scroll, fit width.
- **Tablet landscape**: **two-page spread, paged, fit page** when the pages are portrait-shaped (SPEC 39); page 1 sits
  alone on the right (a book opener). Surround: `--bg` mixed 28 % toward black on dark themes, `--surface-2` on light
  ones; a 3 % gutter shadow at the spine; `--shadow-3` under the spread. The user's Layout choice per book overrides it.
- Page Tint as desktop: Smart remaps paper to `--bg` and ink to `--text`, keeping images.
- Password, links, outline, forms and other apps' annotations as desktop. External links open in a Custom Tab after a
  tap (no confirmation; long-press shows the URL in a menu: Open · Copy link).
- **Scanned PDFs** (no text layer): a one-time inline note under the chrome's labels row: "This PDF is a scan. Search
  and highlights need text, which Quire for Android can’t add yet." (OCR is later.) If a scan was OCR’d on the desktop,
  that text is not synced (derived data), so the note still shows.

#### 5.4.7 Reflow: EPUB, MOBI, AZW3, FB2

- Paginated by default (SPEC 37) with the §2.9 page turn; scrolled mode in the Text sheet's "More" (per book, SPEC 38).
- Phone: one column, always. Tablet portrait: one column, 62 ch measure. Tablet landscape: two columns (a spread) when
  the reading area is ≥ 1000 dp; one centred column otherwise (for example with a docked panel open).
- The page never re-lays out when the chrome toggles. Typography changes re-lay out once, keep the Locator, and show the
  same paragraph at the top.

#### 5.4.8 Links, footnotes and history

- An internal link or footnote jump, a TOC/scrubber/search/go-to jump all push a history entry. After any jump a chip
  appears: phone — floating at the bottom-left (36 dp tall, `--flyout-bg`, `undo` icon + "p. 12") for 6 s while the
  chrome is hidden, and in the chrome's labels row while it is shown, until the next jump or 20 page turns; tablet — in
  the bottom bar. Tapping it returns and offers "Forward to p. 207" the same way.
- Footnotes (SPEC 48): phone — a bottom sheet (`auto`, max 50 %, light scrim) with the note in the book's typography and
  "Go to note" at the bottom; tablet — a popover (400 wide) above or below the marker.

#### 5.4.9 Comics and images

- Single page, **fit screen**, `--bg` surround (OLED: pure black). Page Tint defaults to Original (desktop).
- Phone landscape and tablet landscape: double-page (detected spreads shown whole, SPEC 55). In portrait, a detected
  wide spread shows fit width, centred, and pinch or rotating gives the full view.
- **RTL** per book (View sheet "Direction" Left to right · Right to left): swipes, tap zones, the scrubber's direction
  and the volume keys all flip.
- **Webtoon** (View sheet "Layout": Pages · Spread · Webtoon): continuous vertical strip, fit width, no gaps; taps
  scroll 85 %; auto-scroll available.
- Next 3 pages are decoded ahead (SPEC 57); on low-RAM devices 2 (§7).
- The View sheet for comics: Layout, Fit (**Screen** · Width · Height), Direction, Page Tint.

#### 5.4.10 Orientation

Follows the system's auto-rotate. More › **Lock rotation** pins the current orientation until unlocked or the book is
closed (a `rotate-lock` pill appears for 2 s: "Rotation locked"). The Locator is kept across rotation; reflow re-lays
out once after the rotation animation ends.

**Phone landscape chrome.** A landscape phone has about 412 dp of height, and the portrait bottom bar (chapter row,
scrubber, labels, tool row: 180 dp + inset) plus the top bar would cover more than half the page. In landscape the
chapter row is dropped (the top bar's subtitle already names the chapter) and the tool row is 48 dp with each label beside
its icon instead of under it, so the bottom bar is 124 dp. Everything else is unchanged.

#### 5.4.11 In-book search

- **Phone**: the top bar turns into a search field (autofocus, IME "Search"); results fill a sheet below it at the
  `full` detent: "23 results" (12 muted), grouped by chapter (caps labels), rows of `--row-3`: page caption + a 2-line
  snippet (Literata 15) with the match in 600 on `--accent-soft`. Tap → the page, the sheet collapses into a **find
  bar** docked at the bottom (56 + inset, `--chrome-bg-over`): `chevron-left` · "3 of 23" · `chevron-right` · the query
  (muted, ellipsis) · `close`. All matches on the page get the desktop's faint accent wash; the current one is stronger.
  The find bar stays while you read (it is a layer for Back); tapping the query reopens the results.
- **Tablet**: the Search tool opens a panel on the right (the Notes slot): field at the top, results below, the current
  result row `--selected`. Up/down arrows in the panel header step through matches; Enter / Shift+Enter with a keyboard.
- Searching a scan without text: "This PDF has no text to search." in place of results.

#### 5.4.12 Selection, highlights and notes

Mockup `phone-selection-*`.

- **Long-press** a word (system long-press timeout) selects it: `LONG_PRESS` haptic, `--selection` background, two
  teardrop handles in `--accent` (20 dp, the stem 2 dp the line's height). Drag the handles to extend (the system
  magnifier shows while dragging, see the note below). On a fixed-layout page the selection snaps to the text layer's
  glyphs.
- **Selection menu** (`SelectionMenu`): appears 120 ms after the finger lifts, **above** the selection with an 8 dp gap
  and a 12 dp caret pointing at it; below it if there is less than 72 dp above (or under the top chrome). Width = the
  window minus 2 × 16 (phone), max 420 (tablet). 56 tall, `--flyout-bg`, radius 16, 1 px `--border`, `--shadow-3`.
  Contents: four 24 dp colour swatches (40 dp hit, `--ink-*`), a 1 × 28 separator, then `note` Note · `copy` Copy ·
  `dictionary` Look up · `more` More (Share · Search in book · Wikipedia · Read aloud from here · Bookmark this page).
  The menu hides while a handle is dragged and returns after.
- Tapping a **swatch** creates the highlight (`CONFIRM` haptic), clears the selection, and shows nothing else (the
  colour on the page is the confirmation). The last-used colour gets a 2 dp `--text` ring so a quick double-highlight
  session is one tap each.
- **Note** creates a highlight in the last-used colour and opens the note editor.
- **Copy** copies the text and shows "Copied" only on Android 12 and lower (13+ shows its own clipboard preview).
  "Copy with citation" lives in More › Share as text (SPEC 98): `“…” — Herman Melville, Moby-Dick, p. 207`.
- **Tapping an existing highlight** opens the same menu in edit mode: the swatches with the current colour ringed (tap
  another to recolour), Note (shows "Edit note" if it has one), Copy, `trash` Delete. Delete → snackbar "Highlight
  deleted · Undo" (SPEC 94).
- **Note editor**: phone — a sheet that opens at `full` with the keyboard: header "Note" (18/600) with Cancel (text) and
  **Save** (primary, 36 tall); the quote (Literata italic 15, 3 lines, muted, a 3 dp colour bar at its left); a
  multi-line field (Inter 16/1.5, autofocus). Saving empty text removes the note but keeps the highlight. Back with
  changes asks "Discard this note?" → Keep editing / **Discard**. Tablet — a popover (420 wide) anchored to the
  highlight, keyboard below.
- Highlights work in PDFs with text and in every reflow book (SPEC 95). Comics and scans: long-press opens the image
  viewer instead (OCR later).

> **Implementation note (M6).** Let the WebView do the native selection (handles, magnifier, accessibility) and replace
> Android's floating text toolbar with an empty `ActionMode.Callback2` (no items), then draw `SelectionMenu` from the
> `selectionchange` geometry. Do not draw custom handles unless native selection cannot reach into the foliate iframe or
> the pdf.js text layer; the mockup handles show the intended look either way (accent teardrops).

#### 5.4.13 Lookup: dictionary and Wikipedia

Mockup `phone-lookup-*`. From the selection menu's Look up (a single word selects the dictionary tab; a phrase of 2+
words opens Wikipedia).

- Phone: bottom sheet at `half`, with a light scrim (18 %) so the passage stays readable. Tabs **Dictionary** ·
  **Wikipedia**. Dictionary: the word (Literata 600 28) + part of speech (Literata italic 14 muted), numbered senses
  (16/1.5) with examples in Literata italic 15 muted, "Similar" synonyms. Footer (hairline above): **Highlight** ·
  **Find in book** · **Copy** (secondary buttons, equal width).
- Wikipedia is fetched only when its tab is opened (SPEC 116: explicit action). Loading: three skeleton lines. Shows the
  title, the summary (16/1.5), the thumbnail when present (needs `upload.wikimedia.org` in the CSP), and "Read on
  Wikipedia" (opens a Custom Tab). Offline: `cloud-off` "You’re offline. The dictionary still works." Disambiguation:
  a list of candidates (rows) as on desktop.
- Not found: "No entry for ‘Ahab’s’" + "Try Wikipedia".
- Tablet: a popover (400 × max 480) beside the selection, same content.

#### 5.4.14 Contents, pages, bookmarks and highlights

Mockups `phone-contents-*` (phone sheet) and `tablet-reader-panel-landscape-*` (tablet Notes panel).

- **Phone**: one sheet from the Contents tool or the Notes tool, opening at `full` (top at 112 dp so a sliver of the
  page shows): handle; header (cover 36 × 54, book title Literata 600 18, "135 chapters · 42% read", trailing `hash`
  → Go to page); **tabs**: Contents · Pages (fixed layouts only) · Bookmarks n · Highlights n. Contents opens the
  Contents tab, Notes opens Highlights.
  - Contents rows: 52 (level 1, `--text-md`) / 44 (level 2+, `--text-sm` muted, +20 indent per level, max 3). Page
    number right (14 muted, tabular). The current chapter: `--selected` fill, 3 dp accent pill at the left, 500 weight,
    and a "You’re here" label (12/600 `--accent`). The list opens scrolled so the current chapter sits at 40 % of the
    height. Expanding/collapsing: level 2+ rows are shown only under the current chapter and under any chapter you tap
    the `chevron-down` of.
  - Pages: a 3-column thumbnail grid (2:3 boxes, page tint applied, current page with a 2 dp accent ring, label under
    each). Tablet panels use 2 columns.
  - Bookmarks: rows of 72: "Page 211" 16/500 + the name or the first words of the page (Literata 15 muted, 1 line),
    date right. Tap → jump. Long-press → Rename… (SPEC 91) · Delete. Empty: "No bookmarks yet" + "Tap the bookmark in
    the top bar to mark a page."
  - Highlights: filter chips All · Highlights · Notes · four colour dots (SPEC 92), then cards (as §5.5) grouped by
    chapter caps labels. Tap → jump (sheet closes). Long-press → Edit note · Colour ▸ · Copy · Share · Delete. Header
    action `export` → Export (§5.6 Data). Empty: "No highlights yet" + "Long-press any word to start one."
- **Tablet**: Contents tool → left panel with tabs Contents · Pages · Bookmarks; Notes tool → right panel "Notes" with
  chips All · Highlights · Notes · `bookmark` and the cards, the one nearest the current page marked `--selected`
  (desktop's annotation panel). Both can be open at once in landscape.

#### 5.4.15 Text sheet (typography)

Mockups `phone-typography-*` (phone sheet) and `tablet-reader-epub-portrait-dark` (tablet popover).

- **Phone**: sheet at `half` (top ≈ 47 %), no scrim: the page above re-lays out live as values change (that *is* the
  preview). Header: "Text" + the profile pill ("Night novel ⌄" → menu of profiles + "Save as new profile…" + "Manage
  profiles"; SPEC 75) + `undo` (reset to the profile). Then:
  - Font tiles, a horizontal row of 84 × 76 tiles: "Aa" at 26 in the face + its name (11): **Original** (the book's own,
    rendered in Inter as a stand-in), Literata, Source Serif, Inter, Atkinson. Selected: 2 dp `--accent` border +
    `--accent-soft`. System fonts are later.
  - Size: stepper "A · 18 · A" (small/large A in Literata) — 12–32 in 1 dp steps.
  - Line spacing: 4 glyph segments = 1.4 · 1.5 · 1.6 · 1.8.
  - Margins: 3 glyph segments = Narrow · Normal · Wide.
  - Alignment: Left · Justified.
  - Footer: **This book only** (switch + "Off: changes apply to every book", SPEC 74) and `more` → the sheet expands to
    `full` with: Paragraph spacing (slider 0–1.5 em), Indent (switch), Hyphenation (switch), Publisher styles (Keep ·
    Fonts · All, SPEC 73), Layout (Pages · Scroll, SPEC 38).
- **Tablet**: a 380-wide popover under the Text tool with the desktop's controls: font tiles in a 5-column grid, then
  sliders (Size, Line spacing, Paragraph spacing, Line width), Alignment, Hyphenation, Publisher styles, This book only.
  The page beside it re-lays out live.

#### 5.4.16 Theme sheet, Page Tint and brightness

- Phone: auto-height sheet from the Theme tool. Row of theme tiles (desktop's mini-page previews, 96 × 64, with the name
  under; selected = 2 dp accent ring): Dark, Solarized Light, Light, Sepia, OLED Black, then custom themes. "Follow
  system" switch under them ("Light: Solarized Light · Dark: Dark"; changing a tile while it is on turns it off, as on
  desktop). For PDFs and comics: **Page tint** segmented Smart · Invert · Original (this book). Then **Brightness**: a
  slider with `sun` icons at both ends and a "System" toggle chip (on by default). Brightness sets the *window*
  brightness while the reader is open and is remembered per theme kind (one value for dark themes, one for light).
- Tablet: the same content in a popover under the Theme tool.
- Theme changes cross-fade (§2.9), page included.

#### 5.4.17 Read aloud

From the Listen tool (reads from the top of the current page) or the selection menu's "Read aloud from here".

- Word highlighting: the spoken word gets `--accent-soft`, the sentence a faint `--hover` wash. Pages turn on their own
  (SPEC 82); chrome stays hidden.
- **Mini player** (phone): a floating pill 56 tall, centred, 16 dp above the status line, `--flyout-bg` (opaque, like the selection menu: at
  95 % `--bg` the words under the pill ghost through its icons), 1 px `--border`, `--shadow-3`, radius full: `skip-back` (previous sentence) · **play/pause** (40 dp accent circle) ·
  `skip-forward` · "1.1×" (speed, tap cycles 0.8 / 1.0 / 1.1 / 1.25 / 1.5 / 2.0) · `close`. Tapping the pill's body
  expands the **player sheet**: voice (rows of the system TTS voices for the book's language, with a play sample),
  speed slider (0.5–3.0), **Stop after**: Off · End of chapter · 15 · 30 · 60 min (a mobile addition for bedtime
  listening), "Highlight words" switch.
- Tablet: the pill sits at the bottom centre of the reading area; the player opens as a popover.
- **Android integration**: a media-style notification and lock-screen controls (MediaSession: play/pause, previous and
  next sentence, stop), audio focus (pauses for calls and other audio, ducks for notifications), pauses when headphones
  disconnect. Listening continues with the screen off; the page catches up when you return.
- The screen stays on while read-aloud runs in the foreground.

> **Implementation note.** Android WebView does not provide a usable `speechSynthesis`. Read-aloud needs a native
> plugin over `android.speech.tts.TextToSpeech` (voices via `getVoices()`, word boundaries via
> `UtteranceProgressListener.onRangeStart`, API 26+) running in a foreground service with a MediaSession. JS hands it
> sentence chunks with their Locators up to the end of the chapter (and the next chapter when it gets near), so speech
> continues while the WebView is backgrounded. The existing speech controller keeps its interface; only its backend
> changes.

#### 5.4.18 Focus features

- **Focus mode** (More menu, SPEC 79): hides the status line, the progress line and the bookmark ribbon. The chrome still
  opens with a centre tap.
- **Line guide** (SPEC 80, "reading ruler" on desktop): dims everything except a band three lines tall (`--scrim` at
  50 % above and below). The band starts at the first line of the page; a tap on any line moves it there; dragging its
  right-edge grip (a 4 × 24 pill) moves it; it follows read-aloud and resets on page turns.
- **Auto-scroll** (SPEC 81, scrolled books and webtoon): a mini player like read-aloud's: `minus` · speed "1.0" · `plus`
  · pause · close. A tap on the page pauses; a second tap resumes. The screen stays on while it runs.
- **Keep the screen on** while reading (setting, default "10 min": the screen stays on for 10 min after the last
  interaction, then follows the system timeout).

#### 5.4.19 Go to page

A dialog (phone and tablet) from More, the `hash` in the Contents sheet, or a tap on the "Page 214 of 512" label: title
"Go to", one field with the numeric keyboard and placeholder "Page, or a % like 42%", subtitle "1–512 · now on 214" (PDF
labels: "i–xii, 1–498"). Accepts a page number, a label ("xii"), or a percentage. **Go** (primary) is disabled while the
value is out of range, and the subtitle turns `--danger`: "Enter 1–512". Chapters go through Contents.

#### 5.4.20 Password, errors and end of book

- **Password** (SPEC 12): a dialog over the cover-resting state: `lock` icon in a 48 circle, "This PDF is locked"
  (18/600), "Enter its password to open it." (14 muted), a password field (visibility toggle), Cancel / **Open**. Wrong
  password: `REJECT` haptic, the field gets `--danger` border and "That password didn’t work." under it. No shake.
- **Errors** (SPEC 13): full-screen calm states, as the desktop `states-error-*` shots: a 48 dp icon in a 72 circle of
  `--surface-2`, a Literata 600 24 title, a 16 muted explanation (max 320), and actions:

  | Case | Title | Body | Actions |
  |---|---|---|---|
  | Corrupt | Quire can’t open this book | ‘x.epub’ seems to be damaged. A fresh copy usually fixes it. | **Back to library** · Remove from library |
  | Unsupported | This file isn’t a book Quire knows | Quire reads PDF, EPUB, MOBI, AZW3, FB2, CBZ, CBR and images. | **Back to library** |
  | DRM | This book is copy-protected | Its publisher locked it to another app, so Quire can’t read it. | **Back to library** · Remove from library |
  | Missing | The file has moved | Quire last saw it in Books/Fiction. | **Locate file** · Back to library |
  | Download failed | The download didn’t finish | Quire will try again when the connection is back. | **Try again** · Back to library |

- **End of book**: swiping past the last page shows a card: "The end" (Literata 600 28), the book's title (Literata
  italic 18 muted), "Read in 6 sittings over 9 days · 7 h 40 min", then **Back to library** (primary) and "Keep
  reading" (subtle). Showing it marks the book finished (`CONFIRM` haptic) with a snackbar "Marked as finished · Undo".

### 5.5 Highlights (library-wide)

Mockup `phone-highlights-*`. SPEC 99.

- Phone: large title "Highlights" (Inter 600 28) + `export` (export everything). Search field "Search 214 highlights and
  notes" (searches quotes and notes, live). Filter chips: All · Notes (`note` icon) · four colour dots · and a "Book ⌄"
  chip (a picker sheet). Grouped by book, most recent first: a book header row (cover 32 × 48, title 16/600, "12
  highlights · 3 notes · today"); then cards: `--surface`, radius 12, `--border-soft`, a 3 dp `--ink-*` bar at the left,
  the quote in Literata 15.5/1.5, the note (14/1.45 with a `note` icon), meta "Ch. 41 · Moby Dick · p. 207 · 9:12 pm"
  (12 muted). Tap → open the book there. Long-press → Edit note · Colour ▸ · Copy · Share · Delete (Undo).
- Tablet medium: same list, max 720 wide, centred.
- Tablet expanded: master-detail: left column (320) lists books with counts ("All books" first); the right shows the
  cards for the selected book with chapter group labels and an "Export" button.

### 5.6 Settings

Mockups `phone-settings-*` (root), `tablet-settings-landscape-*` (Reading section).

- **Phone**: a pushed screen from the Library gear. Large title "Settings", a search field ("Search settings": filters
  every row in every section; results show the section name above each row), the **sync card** (status badge +
  "Synced with Quire Server" + "Pixel 8 · 2 min ago", → Sync; when unpaired: "Sync with your Quire Server" + "Pair this
  phone"), then section rows (72, icon + label + current-value summary + chevron). Each section is its own pushed
  screen with an app bar and `--row-2` rows (label 16 + description 14 muted left, control right), caps group labels.
- **Tablet**: master-detail: section list (300; 260 in portrait) with the search field; the current section has
  `--selected` + the accent pill; the detail pane (max 720) has the section title (`--text-xl` 600), a one-line lead,
  then grouped rows with hairlines between rows (desktop settings layout).

Sections and rows (default in **bold**):

| Section | Rows |
|---|---|
| **Appearance** | Theme (tiles: the 5 built-ins, custom themes, "New theme" → theme editor: full screen on phone with the desktop's five colour pickers and a live preview card; dialog on tablet) · Follow the system dark theme (**on**; Light theme ▸ **Solarized Light**, Dark theme ▸ **Dark**) · Page tint for new PDFs and comics (**Smart** · Invert · Original) · Reader brightness (**System** · Custom slider) · Reduce motion (switch; "Quire also follows Android’s Remove animations") |
| **Reading** | Tap zones (diagrams: **Edges** · Halves · Top / bottom · Forward only) · Mirror for left hand · Page turn (**Slide** · Fade · None) · Pinch to change text size (**on**) · Double-tap to zoom pages (**on**) · Volume keys turn pages (**off**) · Keep the screen on (Off · **10 min** · Always) · Show status bar (**off**) · Status line: left (**Time left in chapter**), right (**Page**) · Two pages in landscape (tablet; **on**) · Default PDF layout (**Scroll** · Pages) · Comics: default direction (**Left to right** · Right to left) · Open the last book when Quire starts (**off**) |
| **Text** | The default Typography Profile with a live preview card (`typographyStyle`) at the top: all Text sheet controls + Paragraph spacing, Indent, Hyphenation, Publisher styles, Line width (tablet) · Profiles (list: rename, delete, set default) |
| **Read aloud & lookup** | Voice (per language, from the system TTS; "Get more voices" opens Android's TTS settings) · Speed · Highlight words (**on**) · Turn pages automatically (**on**) · Dictionary (offline, "English · 16 MB") · Wikipedia lookups (**on**; "Only the selected words are sent, and only when you open the tab") |
| **Keyboard** *(shown once a hardware keyboard has been connected)* | The desktop shortcuts editor (touch-adapted: tap a command → "Press the new keys" dialog; conflicts as on desktop) · Show cheat sheet |
| **Library & storage** | Folders (each with its path, "Send to Library" switch when paired (PRD 7), and Remove; "Add a folder") · Rescan folders now · Imported books ("214 books · 3.1 GB" + "Free up space" → list of imported books by size) · Show "Continue reading" (**on**) · Cover cache (size + Clear) · Text search index ("186 of 214 books" + Rebuild) · Index only while charging (**off**) |
| **Sync** | §5.7 |
| **Data & backup** | Export all highlights (Markdown, one file per book in a zip → save with SAF or share) · Back up Quire (`.quire-backup` → SAF "Save to…") · Restore from a backup… (SAF open → confirm "Replace this phone’s library, progress and highlights with the backup from 12 Nov?" → Cancel / **Restore**) |
| **About** | Quire 1.0 for Android (version + build) · What Quire sends over the network (a short privacy note: your Quire Server, and Wikipedia when you ask) · Licences (pdf.js, foliate-js, libarchive.js, unrar, OFL fonts) |

### 5.7 Sync: pairing and status

Mockups `phone-sync-pair-*`, `phone-sync-status-*`. A pushed screen "Sync" (tablet: the Sync section in Settings, and
the rail's status item opens it).

**Unpaired (pairing)**:
- A 56 dp `--accent-soft` tile with `devices` (accent), then "One library on every device" (Literata 600 24), then
  "Pair this phone with your Quire Server to see every book, and to keep your place, highlights and notes in step with
  your other devices. Reading never needs the network." (16/1.5 muted).
- **Server** field (prefilled with the last server used, or empty with the placeholder "quire.example.com"; `globe`
  icon; URL keyboard). The app tries the internal hostname first on the LAN (PRD D5); the user types one address.
- **Pairing code**: 8 single-character boxes (38 × 52, JetBrains Mono 22) in two groups of 4 with a dash; auto-advance,
  paste fills all, uppercase, `visiblePassword` keyboard (no suggestions). Hint: "In the server’s web page, open Devices
  › Pair a device. Codes last 10 minutes."
- **Name this phone**: prefilled with `Build.MODEL` ("Pixel 8").
- **Pair this phone** (primary, full width, 48). While pairing: "Pairing…" with a spinner in the button. Errors under the
  code: "That code didn’t work. Codes last 10 minutes; get a new one." / "Can’t reach quire.example.com. Check the
  address and your connection." / "Too many tries. Wait a minute." (PRD rate limit).
- **Scan QR code** (subtle button above the Server field; Android only): the web UI's pairing page shows a QR code of
  `quire://pair?server=<origin>&code=<code>` next to the typed code. The button opens the camera scanner (asks for the
  camera permission the first time; if it is refused: "Quire needs the camera to scan. Allow it in Android settings, or
  type the code instead."). The system camera app opens the same link, which lands here too. Either way the link is
  validated (scheme `quire`, host `pair`, an http(s) server, a code in the pairing alphabet) and only **prefills the
  Server and the 8 code boxes and focuses Pair this phone**: it never pairs by itself, because a link from anywhere
  could point the phone at a stranger's server. An invalid link shows "That isn’t a Quire pairing link." and changes
  nothing. On an already paired phone the link opens this screen with "This device is already paired…" (no re-pair).
- Success: the screen cross-fades to the status view; the library starts listing Synced Books; first-pair matching of
  existing books by SHA-256 (PRD 5) runs in the background with a line in the status card: "Matching your books… 120 of
  214".

**Paired (status)**:
- Status card (`--surface`, radius 12): a 44 dp badge and title by state — `cloud-check` `--success` **Up to date** ·
  `sync` (rotating 1 turn/1.2 s; static under reduced motion) **Syncing…** "Sending 3 changes" · `cloud-off` `--muted`
  **Offline** "Changes are saved here and will sync later" · `warning` `--danger` **Can’t sync** with the reason
  ("This phone was removed from the server. Everything here is kept." + **Pair again**; PRD 4). Under it "Last synced 2
  min ago over Wi-Fi"; a stats row: books in your library · on this phone · devices.
- App bar action **Sync now** (PRD 33).
- "DOWNLOADS ON THIS PHONE": a stacked bar (used = accent, kept = accent 45 %) with "1.2 GB used · 0.5 GB kept" / "Limit
  4 GB"; Storage limit (stepper: 1, 2, **4**, 8, 16 GB, No limit; PRD 17) · Books I’m reading elsewhere (**on**; PRD 16)
  · Download on Wi-Fi only (**on**; mobile addition: automatic downloads wait for an unmetered network; opening a book
  always downloads) · Download everything (**off**; PRD 19) · Keep offline collections (a list with switches; PRD 15).
- "THIS PHONE": Name (editable) · Server (with "LAN" or "Internet" for the route in use).
- **Unpair this phone…** (`--danger`): "Unpair? Your downloaded books, progress and highlights stay on this phone as
  Local Books. They stop syncing." → Cancel / **Unpair**.

**Status at a glance** (PRD 32): phone — the Library header icon: `cloud-check` (muted) · `sync` rotating while syncing
· `cloud-off` (muted) offline · `warning` (`--danger`) error; a 8 dp `--success` dot for 3 s after a sync that brought
changes. Tapping it opens a small popover: "Synced 2 min ago" + **Sync now** + "Sync settings". Tablet — the rail item
with the same icons and a label.

**Sync triggers on Android**: app start and every resume, network regained, book open and close, 5 s after a local change,
every 10 min while the app is in the foreground, and the server's SSE stream while in the foreground on an unmetered
network (disconnected in the background). Nothing runs while the app is closed (§11.4).

### 5.8 Toasts and undo (`Snackbar`)

- Phone: bottom, 12 dp side margins, above the bottom navigation, the reader status line, the mini player or the find
  bar (whichever is highest), min 52 tall, `--flyout-bg`, 1 px `--border`, radius 12, `--shadow-3`; message 14 (max 2
  lines); action as an accent text button (600). Tablet: bottom centre of the content area, max 480.
- One at a time, queued. 4 s; 7 s with an action; stays while touched. Swipe horizontally to dismiss.
- Used for: Undo (remove book, delete highlight or bookmark, mark finished, sync moved your place), results the screen
  cannot show ("Exported 12 highlights", "Copied" on Android ≤ 12, "Added 3 books"), and one-time errors ("Couldn’t
  download Dune. Will retry."). Never for things the screen already shows (desktop rule).

---

## 6. Android integration

### 6.1 Opening files from other apps

- Intent filters on the main activity (`launchMode="singleTask"`, so a second open reuses the running app, SPEC 11):
  - `ACTION_VIEW` for `content://` and `file://` with MIME types `application/pdf`, `application/epub+zip`,
    `application/x-mobipocket-ebook`, `application/vnd.amazon.ebook`, `application/x-fictionbook+xml`,
    `application/vnd.comicbook+zip`, `application/vnd.comicbook-rar`, `application/x-cbz`, `application/x-cbr`, and
    `application/octet-stream` with path patterns for `.epub .mobi .azw3 .fb2 .fbz .cbz .cbr` (file managers often send
    octet-stream). Images (`image/*`) are listed too, but at a low priority so Quire is never the default photo viewer.
  - `ACTION_SEND` / `ACTION_SEND_MULTIPLE` (the share sheet: "Quire") for the same types.
- Behaviour: the content is sniffed by magic bytes (as on desktop), fingerprinted, imported into app storage (or
  re-linked if known), and opened at its saved position. A shared batch imports all and shows "Added 3 books". Opening a
  file Quire can't read shows the calm error (§5.4.20) and does not add a ghost book.
- Deep links: `quire://pair?server=…&code=…` (§5.7), `quire://open?book=<id>` (used by launcher shortcuts).

### 6.2 Sharing out

The Android share sheet for: a highlight as text with citation, a note, a book's file (Local or downloaded; via
`FileProvider`), exported Markdown, a backup file. Exports can also be saved with SAF "Save to…" (`ACTION_CREATE_DOCUMENT`).

### 6.3 System behaviour

| Topic | Decision |
|---|---|
| Back | §3.5 (predictive back, one layer at a time). |
| Keep screen on | `FLAG_KEEP_SCREEN_ON` while a book is open and the last interaction is within the setting's window (default 10 min); always during read-aloud and auto-scroll. |
| Volume keys | Intercepted in `dispatchKeyEvent` only while the reader is in front, the setting is on, and read-aloud is off. Otherwise they change the volume. |
| Orientation | Follows the system; per-session lock in the reader (§5.4.10). No orientation is forced anywhere. |
| Multi-window | §3.4. Drag and drop of book files from another app in split screen onto the library imports them (tablet). |
| Dark / light | "Follow the system dark theme" is on by default (desktop: off); it maps light → Solarized Light, dark → Dark, configurable. `uiMode` changes apply without recreating the activity, with the theme cross-fade. |
| Status bar in the reader | Hidden (immersive) unless the setting is on; shown with the chrome (§2.7). |
| Launcher shortcuts | Dynamic shortcuts for the 3 Continue-reading books ("Moby-Dick", with the cover as the icon) and a static "Search books". |
| App icon | The existing amber folded-sheet Q as an adaptive icon (foreground: the Q; background: `#e2a85e`) plus a monochrome layer for Android 13 themed icons. |
| Notifications | Only for read-aloud (media) and long uploads/downloads (a progress notification while one is running for more than 5 s; "Downloading 3 books"). Channel names: "Read aloud", "Transfers". No other notifications, ever. |
| Backup | Android Auto Backup excludes the book files and caches; it may include the database and settings (≤ 25 MB). The in-app backup (§5.6) is the full one. |
| Permissions | None at install. Notifications (Android 13+) are asked the first time read-aloud starts or a transfer outlasts 5 s, with a one-line reason. Storage access is only through SAF. No camera. |
| Accessibility | TalkBack labels on every control (existing `aria-label`s); the reader announces "Page 214 of 512, Chapter 41" after a turn (polite live region); 48 dp targets; font scale (§2.1); reduced motion (§2.9); the themes' AA contrast is unchanged. |
| Low memory | `onTrimMemory(TRIM_MEMORY_RUNNING_LOW / UI_HIDDEN)` → the PDF and comic bitmap caches shrink to 16 MB, thumbnails are dropped, the indexer stops. |
| Process death | Reader state (book, Locator, open sheet) is saved with the instance state; on recreation the book reopens at the same place without the open animation. |

---

## 7. Performance budgets

Reference devices: **mid-range** = a Pixel 7a-class phone (8 GB RAM) and a Galaxy Tab S9 FE-class tablet; **low-end** =
an Android 10 phone with 3 GB RAM (Snapdragon 6xx class). The desktop budgets (`docs/PERFORMANCE.md`) are the model:
each line is measured, printed against the budget, and warns rather than fails.

| Line | Mid-range | Low-end | How to measure |
|---|---|---|---|
| Cold start → interactive library (process not running) | **≤ 900 ms** | ≤ 1,800 ms | `adb shell am start -W` `TotalTime` + the `library-interactive` perf mark in logcat |
| Warm start (process alive, activity recreated) | ≤ 300 ms | ≤ 600 ms | same |
| Tap a cover → first page painted, EPUB | **≤ 450 ms** | ≤ 900 ms | `open-start` → `first-page` marks |
| Tap a cover → first page, 2,000-page PDF | **≤ 400 ms** | ≤ 900 ms | same |
| Tap a cover → first page, CBZ / CBR | ≤ 250 / 400 ms | ≤ 500 / 800 ms | same |
| Return to the reader from the background | ≤ 150 ms, no re-layout | ≤ 300 ms | resume → first frame |
| Page turn: input → first animation frame | ≤ 16 ms | ≤ 32 ms | Perfetto / `dumpsys gfxinfo` |
| Page turn animation | 0 dropped frames at 60 Hz; ≤ 2 % at 90/120 Hz | ≤ 5 % janky | `dumpsys gfxinfo framestats` |
| Swipe drag latency | page under the finger within 1 frame | 2 frames | same |
| Sheet open (touch up → first moving frame) | ≤ 16 ms; the book never re-lays out during it | ≤ 32 ms | same |
| Library scroll, 1,000 books | 60 fps, covers decoded off the main thread at ≤ 2× tile size | ≤ 5 % janky | same |
| Memory (PSS, app + WebView renderer), EPUB open | **≤ 250 MB** | ≤ 180 MB | `dumpsys meminfo app.quire.reader` after 30 s idle |
| Memory, 2,000-page PDF open | ≤ 300 MB | ≤ 200 MB | same |
| Bitmap caches | PDF ≤ 128 MB, comics ≤ 160 MB (by `deviceMemory`) | PDF 64, comics 96 | engine stats |
| APK size per ABI (arm64) | ≤ 30 MB including the 16 MB dictionary | — | `bundletool` / build output |
| Sync of a day's reading | ≤ 2 s LAN, ≤ 5 s tunnel (PRD) | same | sync log |
| Idle reading, 1 h, chrome hidden | no timer firing more than once a second, no network, no indexing | — | Battery Historian / Perfetto |

Measured on a Pixel 10 Pro (release build, 2026-12-03): cold start 104–182 ms; tap → first page of a 1,500-page PDF
~455 ms (reopen) to ~625 ms (first open after launch), including the 300 ms open animation; page turn done in ~250 ms.
The PDF line is over budget; the user accepted it as is.

Rules that keep these true:
- The reader chunk, pdf.js, foliate and libarchive stay lazy (desktop). The library is virtualised; cover thumbnails are
  WebP at 2× the tile size (≈ 240 × 360 for phones).
- The next and previous page are always rendered before a turn can be requested (reflow: foliate's adjacent views; PDF:
  ±1 page at screen resolution; comics: next 3 decoded).
- Indexing (FTS) runs only when the app is in the library or background, the battery is above 30 % (or charging), and
  never while a book is open.
- WebView: hardware acceleration on; `setOffscreenPreRaster(true)` for the reader; no `will-change` left on idle
  elements; no `backdrop-filter` over the reading page (the bottom navigation is the only blur, and only over covers).

---

## 8. Feature mapping

Kept = same behaviour, touch UI as in §5. Adapted = the need is met differently (how). Later = planned, not in the first
Android release. Dropped = does not fit (why).

### 8.1 SPEC user stories

| # | Story (short) | Phone | Tablet |
|---|---|---|---|
| 1 | Open PDFs | Kept | Kept |
| 2 | EPUB 2/3 with styling, images, footnotes, fonts | Kept | Kept |
| 3 | MOBI / AZW3 | Kept | Kept |
| 4 | FB2 | Kept | Kept |
| 5 | CBZ / CBR | Kept | Kept |
| 6 | Single images and folders of images | Adapted: images via Import/Open with; a picked folder of images becomes an image book | Same as phone |
| 7 | Double-click in Explorer opens Quire | Adapted: opening from Files, Downloads, mail and other apps (`ACTION_VIEW`, §6.1) | Same |
| 8 | "Open with" for every type | Adapted: intent filters for every type; share target | Same |
| 9 | Drag a file onto the window | Dropped: phones have no practical cross-app drag | Adapted: drop files from another app in split screen onto the library |
| 10 | Ctrl+O file picker | Adapted: "+" › Import files (SAF picker); Ctrl+O with a keyboard | Same |
| 11 | Reuse the running app | Kept (`singleTask`) | Kept |
| 12 | Password-protected PDFs | Kept (§5.4.20) | Kept |
| 13 | Calm errors | Kept (§5.4.20) | Kept |
| 14 | Links, internal links, outline | Kept; external links in Custom Tabs | Kept |
| 15 | Forms and annotations from other apps display | Kept | Kept |
| 16 | 2,000-page / 500 MB PDFs | Kept (budgets §7) | Kept |
| 17 | Covers home screen | Kept (§5.1) | Kept |
| 18 | Progress on covers | Kept | Kept |
| 19 | Continue reading | Adapted: a swipeable carousel, the card is the button | Kept (3 tiles; 2 in portrait) |
| 20 | Opened files join the library | Kept (imports on open) | Kept |
| 21 | Watched folders | Adapted: SAF folders rescanned on resume and pull-to-sync, no live watching | Same |
| 22 | Moved/renamed files keep progress | Kept (fingerprint re-link; Locate file) | Kept |
| 23 | Missing files shown as unavailable | Kept (§5.1.1) | Kept |
| 24 | Grid / list | Kept | Kept |
| 25 | Sort | Kept (Sort sheet) | Kept (popover) |
| 26 | Filter by format, status, collection | Kept (Filter sheet + chips) | Kept |
| 27 | Collections | Kept | Kept |
| 28 | Mark finished / unread | Kept | Kept |
| 29 | Edit title, author, cover | Kept (full-screen editor; photo picker for covers) | Kept (dialog) |
| 30 | Metadata extracted automatically | Kept | Kept |
| 31 | Search the library as you type | Kept (Search tab) | Kept (header field / rail) |
| 32 | Full-text search across books | Kept (Search tab "In books") | Kept |
| 33 | Remove from library without deleting the file | Kept (imported copies are Quire's own and are deleted; folder files never) | Kept |
| 34 | Reveal in Explorer | Adapted: "Open with another app" and Share file | Same |
| 35 | Keyboard-navigable library | Adapted: with a hardware keyboard only | Kept with a keyboard |
| 36 | Reopen at the exact position | Kept | Kept |
| 37 | EPUB paged, PDF scrolled by default | Kept | Adapted: PDFs default to a paged spread in landscape |
| 38 | Paginated / scrolled per book | Kept (Text sheet › More; View sheet) | Kept |
| 39 | Two-page spread on wide windows | Adapted: only for landscape comics and landscape-shaped PDF pages | Kept in landscape |
| 40 | Turn pages with keys and wheel | Adapted: taps, swipes, volume keys; keys with a keyboard | Same |
| 41 | Subtle page-turn animation, can be off | Kept (Slide · Fade · None) | Kept |
| 42 | TOC sidebar with the current chapter | Adapted: Contents sheet | Kept (left panel) |
| 43 | Thumbnail sidebar | Adapted: Pages tab in the Contents sheet | Kept (Pages tab in the left panel) |
| 44 | Go to page / % / chapter | Kept (Go to dialog; chapters via Contents) | Kept |
| 45 | Back/forward history | Adapted: the "Back to p. n" chip; Alt+←/→ with a keyboard | Same |
| 46 | Ctrl+F search with highlighted matches | Adapted: search field + find bar | Adapted: search panel + find controls |
| 47 | Results with context | Kept | Kept |
| 48 | Footnote popups | Adapted: footnote sheet | Kept (popover) |
| 49 | Zoom PDFs and comics, fit modes | Adapted: pinch, double-tap, View sheet fit modes | Same |
| 50 | Zoom and fit remembered per book | Kept | Kept |
| 51 | Rotate PDF pages | Kept (View sheet) | Kept |
| 52 | Copy text | Kept (selection menu) | Kept |
| 53 | Single, double, webtoon | Kept (double in landscape) | Kept |
| 54 | Right-to-left per book | Kept (gestures and zones mirror too) | Kept |
| 55 | Spreads detected and shown whole | Kept (landscape; fit width in portrait) | Kept |
| 56 | Fit height / width / screen | Kept | Kept |
| 57 | Next pages preloaded | Kept (2–3 by memory) | Kept |
| 58 | Soft Dark theme | Kept | Kept |
| 59 | Solarized Light | Kept | Kept |
| 60 | Light, Sepia, OLED Black | Kept | Kept |
| 61 | Custom theme editor | Kept (full-screen editor) | Kept (dialog) |
| 62 | Follow the OS light/dark setting | Adapted: follows Android's dark theme, on by default | Same |
| 63 | Page Tint | Kept | Kept |
| 64 | Page Tint per document | Kept (Theme / View sheet) | Kept |
| 65 | Controls fade while reading | Adapted: hidden until a centre tap, no idle timer (§5.4.4) | Same |
| 66 | Frameless window with Mica | Dropped: no windows or Mica on Android; replaced by edge-to-edge and immersive reading | Same |
| 67 | Fullscreen (F11) | Adapted: the reader is always immersive; F11 with a keyboard toggles the status bar | Same |
| 68 | Theme cross-fade | Kept | Kept |
| 69 | Bundled reading fonts | Kept | Kept |
| 70 | Installed system fonts | Later | Later |
| 71 | Size, spacing, margins, width with live preview | Adapted: steppers and glyph segments, the page is the preview; line width not offered (the screen is the measure) | Kept (sliders) |
| 72 | Justified/left, hyphenation | Kept | Kept |
| 73 | Override publisher styles | Kept (Text sheet › More) | Kept |
| 74 | Global typography with per-book override | Kept ("This book only") | Kept |
| 75 | Named Typography Profiles | Kept (profile pill) | Kept |
| 76 | Shortcuts for text size | Adapted: pinch to resize; Ctrl+± with a keyboard | Same |
| 77 | Slim progress line | Kept | Kept |
| 78 | Minutes left in chapter / book | Kept | Kept |
| 79 | Focus mode | Kept (More menu) | Kept |
| 80 | Reading ruler | Adapted: Line guide that follows taps and drags | Same |
| 81 | Auto-scroll | Kept (mini player) | Kept |
| 82 | Read aloud with word highlighting and page turns | Adapted: Android TTS voices through a native plugin; media controls, screen-off listening | Same |
| 83 | Speed, voice, pause, skip by sentence | Kept, plus a sleep timer ("Stop after") | Kept |
| 84 | Offline dictionary | Kept (lookup sheet) | Kept (popover) |
| 85 | Wikipedia summary | Kept (on explicit tab tap) | Kept |
| 86 | Restore windows and books on launch | Adapted: process-death restore; "Open the last book when Quire starts" setting | Same |
| 87 | Four highlight colours | Kept | Kept |
| 88 | Highlight from keys and a floating menu | Adapted: selection menu; 1–4 with a keyboard | Same |
| 89 | Notes on highlights | Kept (note editor sheet) | Kept (popover) |
| 90 | Bookmark with one key | Adapted: bookmark button in the top bar; Ctrl+B with a keyboard | Same |
| 91 | Named bookmarks | Kept (long-press › Rename) | Kept |
| 92 | Annotations panel, filterable | Adapted: Highlights / Bookmarks tabs in the Contents sheet | Kept (Notes panel) |
| 93 | Jump from an annotation | Kept | Kept |
| 94 | Edit, recolour, delete, undo | Adapted: highlight menu + snackbar Undo; Ctrl+Z with a keyboard | Same |
| 95 | Highlights in PDF, ebooks and OCR'd scans | Adapted: PDFs with text and ebooks; scans later (no OCR) | Same |
| 96 | Annotations never written into files | Kept | Kept |
| 97 | Export to Markdown | Kept (share or save) | Kept |
| 98 | Copy as a quote with citation | Kept (More › Share as text) | Kept |
| 99 | Library-wide highlights view | Kept (Highlights tab) | Kept (master-detail) |
| 100 | Detect scans and offer OCR | Later (a calm note explains it, §5.4.6) | Later |
| 101 | Background offline OCR | Later | Later |
| 102 | OCR cached | Later | Later |
| 103 | Ctrl+K command palette | Adapted: with a hardware keyboard only; touch uses Search and Settings search | Same |
| 104 | Palette shows shortcuts | Adapted: with a keyboard | Same |
| 105 | Visual shortcuts editor | Adapted: Settings › Keyboard, shown once a keyboard has been connected | Same |
| 106 | Conflicts flagged | Adapted: with the editor | Same |
| 107 | Multi-key sequences | Adapted: with a keyboard | Same |
| 108 | Several shortcuts per command | Adapted: with a keyboard | Same |
| 109 | Key contexts | Adapted: with a keyboard | Same |
| 110 | Reset shortcuts | Adapted: with the editor | Same |
| 111 | "?" cheat sheet | Adapted: with a keyboard | Same |
| 112 | Fully keyboard-navigable, focus ring | Adapted: with a keyboard; TalkBack and switch access otherwise | Same |
| 113 | Calm, searchable settings with live preview | Kept (stacked) | Kept (master-detail) |
| 114 | Everything saved instantly | Kept (plus flush on `onPause`) | Kept |
| 115 | Backup and restore as one file | Kept (SAF save/open) | Kept |
| 116 | Works offline | Kept | Kept |
| 117 | Fast start, little memory | Kept (mobile budgets, §7) | Kept |
| 118 | Simple installer, file types, Start menu | Adapted: a signed APK (sideloaded for personal use), intent filters, launcher icon and shortcuts | Same |
| 119 | Screen reader, reduce motion, high contrast | Adapted: TalkBack, Android "Remove animations", font scale; Windows contrast themes do not exist (Android's high-contrast text is honoured by the themes' AA contrast) | Same |
| 120 | Window size/position, multi-monitor, high DPI | Adapted: Android manages windows; density handled; external displays via desktop mode are later | Same |
| 121 | Ctrl+click opens a new window | Dropped: phones show one app per side of a split screen anyway | Later: "Open in new window" as a second task in split screen (needs multi-activity support in Tauri Android) |

### 8.2 Sync PRD user stories (the phone or tablet is a Device)

| # | Story (short) | Phone | Tablet |
|---|---|---|---|
| 1 | Get a pairing code in the web UI | n/a (server web UI); adds a QR code (§5.7) | n/a |
| 2 | Enter the server and code; Device named | Kept (§5.7), plus the QR deep link | Kept |
| 3 | See and revoke Devices in the web UI | n/a (server) | n/a |
| 4 | Revoked/unreachable Device says so once, keeps everything | Kept (status card "Can't sync" + Pair again) | Kept |
| 5 | First pairing matches existing books by hash | Kept (background, progress in the status card) | Kept |
| 6 | Add a Local Book to the Library | Kept (Book sheet, multi-select) | Kept |
| 7 | "Send to Library" folder | Adapted: per SAF folder switch | Same |
| 8 | Drag files onto the web UI | n/a (server) | n/a |
| 9 | No double uploads | Kept | Kept |
| 10 | Large uploads resume | Kept (resumes on next foreground; progress notification) | Kept |
| 11 | Books added anywhere appear everywhere | Kept | Kept |
| 12 | "On this Device" filter and "All" default, cloud badge and size | Kept ("On this phone") | Kept |
| 13 | Opening a remote book downloads it with a cancelable bar; offline said plainly | Kept (§5.4.1) | Kept |
| 13a | "Download" without opening; several at once | Kept (Book sheet; multi-select) | Kept |
| 14 | Keep on this Device | Kept | Kept |
| 15 | Collection "Keep offline" | Kept (chip menu; Sync settings list) | Kept |
| 16 | Books read elsewhere download here | Kept (on; waits for Wi-Fi when "Wi-Fi only" is on) | Kept |
| 17 | Storage limit with eviction | Kept (default 4 GB) | Kept |
| 18 | Remove download | Kept | Kept |
| 19 | Download everything | Kept (off by default) | Kept (off by default) |
| 20 | Opens where last read on any Device | Kept | Kept |
| 21 | "Moved to p. 214 from Desktop · Undo" | Kept (snackbar) | Kept |
| 22 | Annotations appear on other Devices in place | Kept | Kept |
| 23 | Annotations from two Devices survive | Kept | Kept |
| 24 | Deletes stick; Undo restores everywhere | Kept | Kept |
| 25 | Status, collections and metadata edits shared | Kept | Kept |
| 26 | Reading time from every Device counts | Kept | Kept |
| 27 | "Can't open on this Device" | Kept (rare: every format opens on Android) | Kept |
| 28 | Remove from Library → server Trash for 30 days | Kept (dialog copy §5.3) | Kept |
| 29 | Only Quire's own downloads are deleted | Kept | Kept |
| 30 | Offline Device after a removal offers Restore / Keep as Local Book | Kept (a dialog on the next sync) | Kept |
| 31 | Local "Remove from library" stays local | Kept | Kept |
| 32 | Sync status at a glance | Adapted: Library header icon and popover | Adapted: rail item |
| 33 | Sync now + last sync time | Kept (status popover, Sync screen, pull-to-sync) | Kept |
| 34 | Export a Synced Book's highlights from the web UI | n/a (server); the app exports too | n/a |

---

## 9. Copy deck (shared strings)

| Key | Text |
|---|---|
| Greeting | Good morning · Good afternoon · Good evening |
| Library tabs | Library · Highlights · Search |
| Section labels | CONTINUE READING · LIBRARY · RECENT · BOOKS · HIGHLIGHTS · IN BOOKS · DOWNLOADS ON THIS PHONE · THIS PHONE |
| Reader tools (phone) | Contents · Text · View · Theme · Listen · Notes |
| Time left | 9 min left in chapter · 6 h 12 min left · less than a minute left in chapter |
| Pages | Page 214 of 512 · 214 / 512 · Pages 48–49 of 212 · p. 207 |
| History chip | Back to p. 12 · Forward to p. 207 |
| Download | Download · Downloading · 2.1 of 4.2 MB · Waiting · Retry · Cancel download · Remove download |
| Offline | You’re offline · Dune isn’t on this phone yet. It will download the next time you’re online. |
| Sync states | Up to date · Syncing… · Offline · Can’t sync |
| Moved | Moved to p. 214 from Desktop · Undo |
| Undo snackbars | Removed ‘Dune’ · Highlight deleted · Bookmark removed · Marked as finished — each with “Undo” |
| Empty library | Bring your books · Import books · Add a folder · Have a Quire Server? Pair this phone |
| Empty highlights | No highlights yet · Long-press any word to start one. |
| Empty bookmarks | No bookmarks yet · Tap the bookmark in the top bar to mark a page. |
| No results | No matches for ‘whale’ · Nothing matches · Clear filters |

Use the desktop's typographic quotes (’ “ ”) and the middle dot with spaces ( · ) as separators. Sentence case
everywhere; no ALL-CAPS buttons (caps only in section labels).

---

## 10. Implementation notes for M2–M6

1. **Platform layer (M2)** owns: `data-form`, `data-window`, `data-orientation`, the inset variables, `--font-scale`,
   back events, haptics, keep-screen-on, system-bar appearance, the immersive toggle, volume-key events and keyboard
   detection. Everything else reads these, never `navigator.userAgent`.
2. **One Svelte app, two shells.** `src/lib/mobile/phone/` and `src/lib/mobile/tablet/` hold the screens that really
   differ (library header, reader chrome, settings layout); shared mobile pieces live in `src/lib/mobile/`; engines,
   stores and Commands are reused untouched. Desktop routes are not imported on mobile (keep the chunks apart).
3. **Every button runs a Command.** New mobile Commands: `reader.toggleChrome`, `reader.openSheet(contents|text|theme|
   view|notes|search)`, `reader.lockRotation`, `reader.lineGuide`, `library.select`, `library.import`,
   `library.addFolder`, `sync.openStatus`. They also get keymap entries.
4. **Sheets are layers in one stack** with the Back order of §3.5; the shell owns the stack, not the components.
5. **Mockups are the visual spec, this file is the behavioural spec.** Where they disagree, this file wins; report the
   mismatch to M1.

---

## 11. Decisions (settled by the user, 2026-12-03)

1. **QR pairing: yes.** The server web UI's pairing page shows a QR code (`quire://pair?server=…&code=…`) next to the
   typed code. The phone's Sync screen has **Scan QR code**, and scanning with the system camera opens Quire through the
   `quire://pair` link; both fill the server and code and focus Pair (the user taps it; nothing pairs by itself). Typing the code stays.
2. **Volume keys default: off** (as designed).
3. **Storage limit default: 4 GB** (as designed).
4. **Background sync: no WorkManager job.** The phone syncs while Quire is open (start, resume, network regained, timer);
   nothing runs while the app is closed.
5. **Distribution: sideloaded APK only** (signed release APKs per ABI; see BUILD.md). No Play Store track.

---

## 12. Mockups

Rendered from `mockups/src/*.html` with Playwright. Regenerate from the repo root:

    node docs/mobile/mockups/src/render.mjs            # every shot
    node docs/mobile/mockups/src/render.mjs phone-library   # names containing the filter

The script serves the repo root, so the pages load `src/lib/design/tokens.css`, the fontsource fonts from
`node_modules`, `public/fixtures/covers/*.jpg` and the live icon set from `src/lib/ui/icons.ts`. `mock.css` holds the
mockup components (a reference, not production CSS); `tokens.mobile.css` is the production token file.

| Screen | Phone (412 × 915, 2×) | Tablet (1280 × 800 / 800 × 1280) |
|---|---|---|
| Library | `phone-library-{dark,solarized-light}.png`, `phone-library-empty-dark.png` | `tablet-library-landscape-{dark,solarized-light}.png`, `tablet-library-portrait-dark.png` |
| Book sheet | `phone-book-sheet-{dark,solarized-light}.png` | (side panel, §5.3) |
| Reader, chrome shown | `phone-reader-epub-{dark,solarized-light}.png` (EPUB) | `tablet-reader-pdf-landscape-{dark,solarized-light}.png` (PDF spread, scrubbing) |
| Reader, reading | `phone-reader-reading-{dark,solarized-light}.png` | — |
| Contents / Notes | `phone-contents-{dark,solarized-light}.png` (sheet) | `tablet-reader-panel-landscape-{dark,solarized-light}.png` (docked Notes panel) |
| Text settings | `phone-typography-{dark,solarized-light}.png` (sheet) | `tablet-reader-epub-portrait-dark.png` (popover) |
| Selection + highlight | `phone-selection-{dark,solarized-light}.png` | (same menu) |
| Lookup | `phone-lookup-{dark,solarized-light}.png` | (popover, §5.4.13) |
| Highlights | `phone-highlights-{dark,solarized-light}.png` | (master-detail, §5.5) |
| Settings | `phone-settings-{dark,solarized-light}.png` (root) | `tablet-settings-landscape-{dark,solarized-light}.png` (Reading) |
| Sync | `phone-sync-pair-{dark,solarized-light}.png`, `phone-sync-status-{dark,solarized-light}.png` | (Settings › Sync) |
