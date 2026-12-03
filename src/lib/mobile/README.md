# Mobile shell (Android phone + tablet)

The design contract is `docs/mobile/DESIGN.md` (behaviour) with `docs/mobile/mockups/*.png` (visuals). This folder is
the mobile UI; stores, engines, commands, theme manager, toasts and error handling are the desktop ones, reused.

`main.ts` boots `MobileApp.svelte` instead of `App.svelte` when `detectForm()` says phone or tablet (Android, or
`?form=phone|tablet` with the browser fake core). The mobile chunk carries `mobile.css` (+ `tokens.mobile.css`, a copy
of the mockups' file, all scoped to `html[data-form]`), so the desktop never loads any of it.

## Ownership

| Path | Owner | Others may |
|---|---|---|
| `src/lib/platform/`, `MobileApp.svelte`, `nav.svelte.ts`, `mobile.css`, `tokens.mobile.css`, `ui/` | M2 | add small props / an icon; say so in the report |
| `library/`, `search/` | M3 | |
| `reader/` | M4 | |
| `settings/`, `highlights/`, `sync/` | M5 | |

Each route folder has one entry component the shell mounts; replace its body freely, keep its file name and props:

| Entry | Mounted as | Props |
|---|---|---|
| `library/LibraryScreen.svelte` | Library tab (eager) | — |
| `search/SearchScreen.svelte` | Search tab (lazy) | — |
| `highlights/HighlightsScreen.svelte` | Highlights tab (lazy) | — |
| `settings/SettingsScreen.svelte` | phone: pushed screen (`openSettings`); rail: Settings tab | — (read `nav.settingsSection`) |
| `sync/SyncScreen.svelte` | phone: pushed screen (`openSync`); tablet: inside Settings | `embedded?` |
| `reader/MobileReader.svelte` | full-screen layer while `app.view === 'reader'` | `bookId` |

Phone vs tablet: branch on `wide()` (rail layout) / `platform.window` inside the entry, or split into
`PhoneX.svelte` / `TabletX.svelte` in your own folder. Never on `navigator.userAgent`. A tablet in a third of a split
screen is `compact` and gets the phone layouts.

The placeholders are deliberately thin: the library lists books (tap opens), the reader hosts the desktop
`ReaderView` with a Back button, settings lists sections. `/?form=phone&primitives` (fake core) opens
`ui/Gallery.svelte`, a live reference of every primitive below.

## Platform (`src/lib/platform`)

```ts
import { platform, wide, back, keepScreenOn, volumeKeys, onVolumeKey, haptic } from '$lib/platform';
platform.form        // 'desktop' | 'phone' | 'tablet' (fixed)
platform.window      // 'compact' | 'medium' | 'expanded' (live; phone always compact)
platform.orientation // 'portrait' | 'landscape' (live)
platform.android     // true inside the APK
platform.keyboard    // a hardware keyboard was used (focus rings return; <html data-keyboard>)
platform.insets      // { top, right, bottom, left, ime } px — in CSS use the vars below
wide()               // tablet and not compact: rail, side panels, master-detail
keepScreenOn(true)   // FLAG_KEEP_SCREEN_ON (reader, read-aloud)
volumeKeys(true); const off = onVolumeKey((dir) => ...)   // 'up' | 'down', reader only
haptic('longPress' | 'click' | 'confirm' | 'tick' | 'textHandle' | 'reject')   // §2.10; tick/textHandle at most 1/80 ms
```

`<html>` attributes: `data-form`, `data-window`, `data-orientation`, `data-keyboard`. CSS vars: `--inset-top/right/
bottom/left` (aliases of the native `--safe-*`, `env()` off Android), `--ime-bottom`, every token in
`tokens.mobile.css`, `--ink-yellow/green/blue/pink` (§2.11, marks only). Inside a tab, `--content-bottom` is the space
the bottom navigation takes: pad your scroll content's bottom by it. `--snackbar-reader-lift` (default 40px): the
reader may set it on `<html>` to lift snackbars above its tool row.

Haptics: on Android `core.androidHaptic` (performHapticFeedback; longPress→heavy, textHandle→handle, the rest by
name), so the system "Touch feedback" setting applies; in the browser fake core `navigator.vibrate`.
`--font-scale` stays 1 (no native font-scale API yet).

System bars (`system.svelte.ts`): the shell calls `installSystemBars()`, which sends `core.androidSystemBars` on boot
and on every theme change (built-in, custom, follow-system). `BottomSheet` calls `holdSheetBars()` while open so the
3-button navigation bar takes the sheet's surface; call it yourself for any other surface that touches the bottom edge.

## Back (§3.5)

Android back, Esc on a keyboard and every in-app Back button go through `back.handle()`, which closes one layer:
first ui popovers/menus/dialogs and shell overlays, then the most recently pushed layer, then the root handler
(another tab → Library), and finally Android goes home (`core.androidExitToHome()`; Esc never leaves).

```ts
const remove = back.push('selection', () => clearSelection()); // when the layer opens
back.push('find', close, { gesture: (phase, p, edge) => ... });  // optional: animate predictive back ('progress' 0..1 | 'cancel')
remove();                                                     // when it closed on its own (idempotent)
back.handle();          // what an AppBar Back button does
back.layers / back.depth / back.exits   // reactive, for tests (__QUIRE_MOBILE__.back)
```

`BottomSheet`, `SidePanel`, `ActionSheet`, pushed screens and the reader register themselves. Push your own layers
for text selection, find bar, selection mode, a search field with text.

Predictive back: `coreEvents.onBackGesture` progress goes to the top layer's `gesture` handler (sheets and side
panels slide toward their edge, pushed screens peek 32 dp right, the reader scales toward 0.92); the commit still
arrives as a back press and goes through `back.handle()`. While a ui popover/dialog or shell overlay is open, no
layer animates. `core.androidBackIntercept` is on only while something can take Back (a layer, an overlay, a
non-Library tab via `setRoot(fn, active)`), so on the Library root the system plays its back-to-home animation.

## Navigation (`nav.svelte.ts`)

```ts
nav.tab                                  // 'library' | 'highlights' | 'search' | 'settings' (rail only)
setTab('search'); onReselect('search', () => focusField())   // re-tap: scroll to top / focus
pushScreen('edit-book', () => import('./EditBook.svelte'), { bookId })   // full-screen, shared-axis, Back pops
popScreen()                              // prefer back.handle()
openSettings('sync'); openSync()
nav.hideBar = true                       // phone selection mode: keep the bottom navigation away
```

Commands: the shell replaces `app.back` (= `back.handle()`), `app.settings` (= `openSettings`), and disables the
palette, cheat sheet and fullscreen commands. Hardware keyboards hit the same keymap and contexts as the desktop.

## Primitives (`ui/`, import from `'../ui'`)

| Component | Props |
|---|---|
| `BottomSheet` | `open` (bindable), `title?`, `label?`, `detents?: ('auto'\|'half'\|'full')[]` (default `['auto']`), `detent` (bindable), `scrim?: 'normal'\|'light'\|'none'`, snippets `header?` `actions?` `footer?` `children`, `onclose?`, `testid?`; method `close()`. Drag/fling between detents, the body scrolls only at the top detent and hands a downward drag at its top back to the sheet, Back/scrim/fling close, focus trap, `dialog` key context, rides `--ime-bottom`. Put `data-no-sheet-drag` on children that drag themselves (sliders are already excluded). |
| `SidePanel` | `open` (bindable), `side?: 'left'\|'right'`, `title`, `docked?` (default: expanded window), snippets `actions?` `children`, `onclose?`, `testid?`. Docked = in flow (place it in a flex row next to the content); otherwise floating with scrim. |
| `AppBar` | `title`, `subtitle?`, `onback?`, `large?`, snippets `largeTitle?` `actions?`, `scroller?`, `testid?`. Place first inside the scrolling element (sticky). |
| `Screen` | `title`, `subtitle?`, `large?`, `onback?`, snippets `actions?` `largeTitle?` `children`, `testid?`. A scrolling screen with an AppBar (settings sections, Sync, pushed screens). |
| `BottomNav` / `NavRail` | used by the shell. |
| `ListRow` | `label`, `description?`, `icon?`, `value?`, `chevron?`, `danger?`, `selected?`, `disabled?`, `onclick?`, snippets `leading?` `trailing?`, `testid?`. 56 / 72 rows, press shape inset 8. |
| `ActionSheet` | `open` (bindable), `title?`, `items: MenuItem[]` (the desktop `ui/menu.ts` type), `onclose?`, `testid?`. |
| `IconButton` | `icon`, `label`, `size?: 'bar'\|'row'` (24 / 20 icon), `pressed?`, `dot?`, `strong?`, + button attrs. 48 hit, 40 pressed circle. |
| `Chip` / `ChipRow` | Chip: `label`, `count?`, `icon?`, `selected?`, `removable?`, `dot?` (CSS colour), `onclick?`. ChipRow: horizontal scroll with trailing fade. |
| `Stepper` | `value` (bindable), `min?`, `max?`, `step?`, `label`, `format?`, `onchange?`. Hold to repeat (120 ms). |
| `PullToRefresh` | `enabled?`, `onrefresh: () => Promise`, `el` (bindable scroller), `children`. It is the scroll container. |
| `drag` / `longpress` (actions), `VelocityTracker` | `use:drag={{ axis, slop, start, move, end, ignore, disabled }}` (pointer events, px/ms velocities; `touch-action` decides what the browser keeps). `use:longpress={{ onlongpress, ms?, haptic? }}` (also right-click). |

Reused from `src/lib/ui` as they are (they pick up the mobile tokens): `Switch`, `Slider`, `SegmentedControl`, `Tabs`,
`TextField`, `SearchField`, `ProgressBar`, `ProgressRing`, `Skeleton`, `EmptyState`, `ColorPicker`, `Popover` and
`Menu` (anchored, light-dismiss: Back closes them), `Dialog`, `toast()` (rendered as snackbars: above the bottom
navigation on phones, centred in the content on tablets).

## Tests

Playwright projects `phone` (412×915, touch, mobile), `tablet-landscape` (1280×800) and `tablet-portrait` (800×1280)
run `tests/e2e/mobile/**` with `?form=`; the desktop `chromium` project ignores that folder. Helpers in
`tests/e2e/mobile/helpers.ts` (`boot`, `pressBack`, `backState`; `form` fixture). Screenshots on demand:
`SHOTS=1 SHOTS_DIR=… npx playwright test mobile/shots`.

## Native API (M9)

All through `core.*` / `coreEvents.*` (typed, `src/lib/core`). Off Android the commands reject with `Unsupported`; the fake core records them (`__QUIRE_FAKE__.nativeCalls()`, `clearNativeCalls()`) and tests fire events with `emitBackGesture(phase, progress, edge)`, `emitTts({event,id,start,end})`, `emitTtsRemote(action, reason)`.

| Command | Use |
|---|---|
| `androidSystemBars({ background?: '#rrggbb', statusIcons?: 'dark'\|'light', navIcons?, navColor? })` | Every theme change (`background` = `--bg`, persisted natively for the next cold start); icons `dark` on light themes. Re-call with the scrim's luminance when a sheet opens. |
| `androidImmersive(on, keepStatusBar)` | Reader chrome hidden = `true`; swipe from the edge reveals bars transiently. |
| `androidBackIntercept(enabled)` | `false` hands back to the system (back-to-home animation). Default `true`. |
| `androidHaptic('tick'\|'click'\|'heavy'\|'confirm'\|'reject'\|'handle')` | DESIGN 2.10 (tick = CLOCK_TICK, heavy = LONG_PRESS, handle = TEXT_HANDLE_MOVE). |
| `androidOrientation('system'\|'lock'\|'portrait'\|'landscape')` | "Lock rotation" = `lock`, unlock = `system`. |
| `androidShare({ text?, path?, mime?, title?, filename? })` | Share sheet: text, an app-storage file, or text as a file (`filename: 'highlights.md'`). |
| `androidKeepScreenOn(on)`, `androidVolumeKeys(on)` | Existing. |
| `androidTtsInfo()` / `Speak` / `Cancel` / `Pause` / `Resume` / `Meta(title, subtitle)` / `Sleep(minutes\|null)` | Native TextToSpeech; normally used through `speech` (`src/lib/speech`), which picks the backend. Extras: `setReadAloudMeta(title, chapter)`, `setSleepTimer(minutes\|null)`. |

Events: `onBackGesture({ phase: 'start'\|'progress'\|'cancel'\|'commit', progress 0..1, edge: 'left'\|'right' })` (a `commit` is followed by `onBackPressed`), `onTtsEvent({ event: 'start'\|'range'\|'end'\|'error', id, start, end, error })`, `onTtsRemote({ action: 'pause'\|'resume'\|'next'\|'prev'\|'stop', reason })` (the speech controller already mirrors these). Wikipedia links: `plugin:opener` `openUrl` works on Android. Sync runs on resume and when the network returns (no WorkManager worker; see docs/mobile/BUILD.md).

**M10 additions.** `androidBackup()` shows the system "Save as" picker and writes the core's backup into the chosen document (returns its name, `null` if cancelled). `androidPickBackup()` shows the open picker and copies the file into app storage: `{ path, name } | null`, then `core.restore(path)` as on desktop (Settings › Data & backup uses both when `isTauri()`). `androidDeviceName()`: cleaned `Build.MANUFACTURER`/`MODEL` ("Pixel 7"; `nativeDeviceModel()` in `mobile/sync/defaults.ts` falls back to the user agent). `androidPower()` → `{ charging }`, event `onPowerChanged({ charging })` (the Android indexer uses it for `mobile.indexOnlyWhileCharging`); `onNetworkChanged({ metered })`. Sync now reads settings in Rust: with `sync.wifiOnly` and a metered network no book files are uploaded or downloaded automatically (metadata, progress, covers still sync; a download you start, e.g. opening a book, always runs); with `mobile.backgroundSync` off only resume, app start and Sync now trigger a sync (no timer, server push or network-regain syncs). Fake core: `__QUIRE_FAKE__.emitPower(bool)`, `emitNetwork(bool)`, `setNextBackupPick({ name, path } | null)`; `androidBackup`/`androidDeviceName` are recorded/answered ("Pixel 7").

**Pairing link and QR scanner (M11).** `quire://pair?server=<origin>&code=<code>` (the QR on the server's Devices page) is an intent filter on MainActivity; `QuirePlugin.handleIntent` pushes it as a `link` event, Rust forwards it like a launch file (cold start: `takeLaunchFiles`; running: `onOpenFiles`) and `shell/deeplink.ts` routes `quire://` strings to the handler `installPairLinks()` (`mobile/sync/pairPrefill.svelte.ts`) instead of opening them as books. `parsePairLink` (`sync/pairLink.ts`) validates scheme, host, an http(s) server and a code in the server's alphabet. A link or scan only prefills `PairForm` (server, code boxes, focus on Pair): it never pairs. Paired already: opens Sync with a toast. The "Scan QR code" button uses `@tauri-apps/plugin-barcode-scanner` (`sync/scanner.ts`, Android/iOS only: the Rust crate is a mobile-only dependency, the JS is a lazy import, capability `mobile.json`); a refused camera permission shows a message and typing stays. Fake core: `emitOpenFiles(['quire://pair?...'])` simulates the link; `__QUIRE_FAKE__.setNextScan({ text } | { denied: true } | null)` shows the button and simulates a scan.
