<!--
  The reader on phones and tablets (docs/mobile/DESIGN.md §5.4). The page is the whole screen; a tap in the centre
  shows the chrome (phone: top bar + bottom tools within thumb reach; tablet: every tool in the top bar, scrubber
  below). The book logic is the desktop's: ReaderSession, FindState, ReadingTools, the reader commands, the Annotator,
  speech and lookup. Only the UI is mobile.

  The shell mounts this as a full-screen layer and has pushed the 'reader' back layer (Back closes the book). Each
  sheet, panel, the selection and the find bar push their own layer above it, so Back closes one at a time.
-->
<script lang="ts">
  import { onMount, untrack } from 'svelte';
  import { app, closeBook, type OpenBook } from '../../stores/app.svelte';
  import { settings } from '../../stores/settings.svelte';
  import { presentError } from '../../shell/errors.svelte';
  import { core, coreMode, isTauri } from '../../core/core';
  import { commands, defineCommand, registerUndoSource, type Command } from '../../commands';
  import { DEFAULT_TOUCH, type EngineError, type Locator } from '../../engines/types';
  import { typographyLimits } from '../../design/fonts';
  import { reducedMotion } from '../../design/motion';
  import { Skeleton } from '../../ui';
  import { setReadingActive } from '../../indexing';
  import { provideReader } from '../../sync/sync.svelte';
  import { ReaderSession } from '../../reader/session.svelte';
  import { FindState } from '../../reader/find.svelte';
  import { ReadingTools } from '../../reader/tools.svelte';
  import { ReaderUi } from '../../reader/ui.svelte';
  import { registerReaderCommands, setTypography } from '../../reader/commands.svelte';
  import { readerApi } from '../../reader/slots.svelte';
  import PasswordDialog from '../../reader/PasswordDialog.svelte';
  import Ruler from '../../reader/Ruler.svelte';
  import { Annotator } from '../../annotations/controller.svelte';
  import { registerSpeechCommands, setReadAloudMeta, speech } from '../../speech';
  import { lookupPopover, registerLookupCommands } from '../../lookup';
  import { back, platform, haptic, keepScreenOn, volumeKeys, onVolumeKey } from '../../platform';
  import { ReaderCtx } from './state.svelte';
  import { tapAction } from './zones';
  import { brightness, hintShown, immersive, lockOrientation, prefs } from './native';
  import PhoneChrome from './PhoneChrome.svelte';
  import TabletChrome from './TabletChrome.svelte';
  import StatusLine from './StatusLine.svelte';
  import SelectionMenu from './SelectionMenu.svelte';
  import NoteEditor from './NoteEditor.svelte';
  import LookupSheet from './LookupSheet.svelte';
  import FootnoteSheet from './FootnoteSheet.svelte';
  import ReadAloudPill from './ReadAloudPill.svelte';
  import AutoScrollPill from './AutoScrollPill.svelte';
  import GoToDialog from './GoToDialog.svelte';
  import TabletPanels from './TabletPanels.svelte';
  import LookupPopover from '../../lookup/ui/LookupPopover.svelte';

  let { bookId }: { bookId: string } = $props();

  const book = untrack(() => $state.snapshot(app.book) as OpenBook);
  const session = new ReaderSession(book);
  const find = new FindState(session);
  const tools = new ReadingTools(session);
  const ui = new ReaderUi();
  const r = new ReaderCtx(session, find, tools, ui);
  const library = untrack(() => !/^(file|path):/.test(bookId)); // ad-hoc files have no core record (no annotations)

  let stage: HTMLElement | undefined = $state();
  let password = $state<{ retry: boolean; resolve: (v: string | null) => void } | null>(null);
  let slow = $state(false);
  const ready = $derived(session.status === 'ready');
  const P = $derived(prefs());

  // The page is laid out once with the insets it had at open (bars shown), and never again when they hide or show
  // (§2.6): latch them, and re-latch only when the orientation changes. The native insets for the new orientation arrive
  // a moment after the resize, so the latch also follows them for a short while after a rotation (else the old
  // orientation's cutout stays as a gap beside the page).
  let latched = $state({ top: 24, left: 0, right: 0 });
  let settling = false;
  let settleTimer = 0;
  const latch = () => {
    const i = platform.insets;
    latched = { top: Math.max(24, i.top), left: i.left, right: i.right };
  };
  $effect(() => {
    void platform.orientation;
    untrack(() => {
      latch();
      settling = true;
      clearTimeout(settleTimer); // a quick second rotation must not be cut short by the first one's timer
      settleTimer = window.setTimeout(() => (settling = false), 1000);
    });
  });
  $effect(() => {
    void platform.insets;
    if (settling) untrack(latch);
  });

  function requestPassword(retry: boolean): Promise<string | null> {
    if (retry) haptic('reject');
    return new Promise((resolve) => (password = { retry, resolve }));
  }

  function openExternal(href: string) {
    if (!/^(https?|mailto):/i.test(href)) return;
    if (isTauri()) void import('@tauri-apps/plugin-opener').then((m) => m.openUrl(href)).catch((e) => console.warn('[reader] open link', e));
    else window.open(href, '_blank', 'noopener,noreferrer');
  }

  async function start() {
    const slowTimer = setTimeout(() => (slow = true), 140);
    try {
      await session.open(stage!, requestPassword);
      if (session.disposed) return;
      wireEngine();
      firstTimeHint();
    } catch (err) {
      if (session.disposed || (err as EngineError)?.code === 'aborted') return;
      presentError(err, { fileName: book.source.kind === 'file' ? (book.source.fileName ?? book.title) : book.title });
      if (app.book?.id === bookId) closeBook({ failed: true });
    } finally {
      clearTimeout(slowTimer);
      slow = false;
      password = null;
    }
  }

  // ---- taps, pinch, links ------------------------------------------------------------------

  /** A fixed page zoomed past fit: one-finger drags pan, taps only toggle the chrome (§5.4.3). */
  const zoomed = () => r.fixed && session.bookSettings.fit === 'custom' && session.zoom > 1.02;

  let chromeTapAt = 0;
  function onTap(x: number, y: number) {
    interacted();
    lookupPopover.close();
    if (ui.footnote) return void (ui.footnote = null);
    if (r.ctl?.popover) return void (r.ctl.popover = null);
    if (r.sheet || r.more) return r.closeSheets();
    if (tools.auto !== 'off') return; // the auto-scroll pause is handled by ReadingTools
    if (r.chrome) return void (r.chrome = false);
    const act = zoomed() ? 'chrome' : tapAction(x, y, P.tapZones, P.mirrorTapZones, session.direction === 'rtl');
    if (act === 'chrome') {
      chromeTapAt = performance.now();
      return void (r.chrome = true);
    }
    void commands.execute(act === 'next' ? 'reader.nextPage' : 'reader.prevPage');
  }

  let pinchBase = 0;
  let pinchSize = 0;
  let hudTimer: ReturnType<typeof setTimeout> | undefined;
  function onPinch(p: { phase: string; scale: number; handled: boolean }) {
    if (p.handled || !P.pinchText || !session.handle?.capabilities.typography) return;
    const L = typographyLimits.fontSize;
    if (p.phase === 'start') pinchBase = pinchSize = session.typography.fontSize;
    const size = Math.round(Math.min(L.max, Math.max(L.min, pinchBase * p.scale)));
    if (size !== pinchSize) haptic('tick');
    pinchSize = size;
    r.hud = String(size);
    clearTimeout(hudTimer);
    // one re-layout at the end (each step would re-paginate the chapter under the fingers)
    if (p.phase === 'end') {
      if (size !== session.typography.fontSize) setTypography(session, { fontSize: size });
      hudTimer = setTimeout(() => (r.hud = null), 600);
    }
  }

  const cleanups: (() => void)[] = [];

  function wireEngine() {
    const e = session.engine!;
    const turn = () => ({ ...DEFAULT_TOUCH, turnAnimation: (settings.value.pageAnimations && P.pageTurn !== 'none' && !reducedMotion() ? 'slide' : 'none') as 'slide' | 'none', doubleTapZoom: P.doubleTapZoom, holdTap: (x: number, y: number) => zoomed() || tapAction(x, y, P.tapZones, P.mirrorTapZones, session.direction === 'rtl') === 'chrome', turnMs: P.pageTurn === 'fade' ? 150 : 200 });
    e.setTouchOptions?.(turn());
    let wasSelected = false;
    cleanups.push(
      e.on('tap', (t) => t.hit === 'page' && onTap(t.x, t.y)),
      e.on('pinch', onPinch),
      e.on('footnote', (f) => (ui.footnote = f)),
      e.on('link', (l) => {
        if (l.external) openExternal(l.href);
        ui.footnote = null;
      }),
      e.on('relocated', (ev) => {
        interacted();
        // a turn hides the chrome; the paginator's snap right after the tap that showed it (reported as a turn) does not
        if (ev.reason === 'page-turn' && performance.now() - chromeTapAt > 500) r.chrome = false;
      }),
      e.on('selection', (s) => {
        if (s && !wasSelected) haptic('longPress');
        wasSelected = !!s;
        if (s) r.chrome = false;
      }),
    );
    cleanups.push(
      $effect.root(() => {
        $effect(() => {
          const o = turn();
          untrack(() => e.setTouchOptions?.(o));
        });
      }),
    );
  }

  function firstTimeHint() {
    if (hintShown()) return;
    r.chrome = true;
    r.pill = 'Tap the middle for tools. Tap the sides to turn.';
    setTimeout(() => {
      r.chrome = false;
      r.pill = null;
    }, 2000);
  }

  // ---- keep the screen on (§6.3): 10 min after the last touch, always while listening or auto-scrolling ----------

  let lastTouch = $state(performance.now());
  let awake = $state(true);
  let sleepTimer: ReturnType<typeof setTimeout> | undefined;
  function interacted() {
    lastTouch = performance.now();
    awake = true;
    clearTimeout(sleepTimer);
    sleepTimer = setTimeout(() => (awake = false), 10 * 60_000);
  }
  $effect(() => {
    const mode = P.keepScreenOn;
    const on = speech.state !== 'idle' || tools.auto === 'running' || mode === 'always' || (mode === '10min' && awake);
    untrack(() => keepScreenOn(on));
  });

  $effect(() => {
    const b = P.brightness;
    untrack(() => brightness(b));
  });
  $effect(() => {
    speech.followPages = P.readAloudTurnPages;
  });

  // ---- volume keys (setting; never while read-aloud is on) ----------------------------------------------------------

  $effect(() => {
    const on = P.volumeKeys && speech.state === 'idle' && ready;
    untrack(() => volumeKeys(on));
    if (!on) return;
    return onVolumeKey((dir) => {
      interacted();
      void commands.execute(dir === 'down' ? 'reader.nextPage' : 'reader.prevPage');
    });
  });

  // starting auto-scroll from the More menu leaves the chrome up, and the chrome covers the pill
  $effect(() => {
    if (tools.auto === 'running') untrack(() => (r.chrome = false));
  });

  // ---- system bars: immersive while the chrome is hidden (§2.7) ------------------------------------------------------

  $effect(() => {
    const show = r.chrome;
    const keep = P.showStatusBar;
    untrack(() => immersive(!show, keep));
  });

  // ---- back layers: selection, find bar, highlight menu ------------------------------------------------------------

  const layer = (id: string, when: () => boolean, close: () => void) => {
    $effect(() => {
      if (!when()) return;
      return untrack(() => back.push(id, close));
    });
  };
  layer('selection', () => !!session.selection, () => {
    session.engine?.clearSelection();
    window.getSelection()?.removeAllRanges();
  });
  layer('highlight-menu', () => !!r.ctl?.popover && !r.ctl.popover.editing, () => r.ctl && (r.ctl.popover = null));
  layer('find', () => r.findBar || (r.tablet && find.open && r.right !== 'search'), () => {
    r.findBar = false;
    find.close();
  });
  // tablet popovers (Text, View, Theme) and the More menu; phone sheets push their own layers
  layer('popover', () => r.tablet && (!!r.sheet || r.more), () => {
    r.sheet = null;
    r.more = false;
  });

  // ---- commands ----------------------------------------------------------------------------------------------------

  function registerMobileCommands(): () => void {
    const ok = () => session.status === 'ready';
    const contents = (tab: typeof r.tab) => {
      if (r.tablet) {
        if (tab === 'highlights') return void (r.right = r.right === 'notes' ? null : 'notes');
        r.tab = tab;
        r.left = !r.left || r.tab !== tab ? true : false;
        return;
      }
      r.tab = tab;
      r.sheet = r.sheet === 'contents' ? null : 'contents';
    };
    const search = () => {
      const picked = session.selection?.text?.trim();
      find.show(picked && picked.length < 120 ? picked : undefined);
      session.engine?.clearSelection();
      if (r.tablet) r.right = 'search';
      else {
        r.findBar = false;
        r.sheet = 'search';
      }
    };
    const plain = (id: string, title: string, run: () => void, enabled = ok): Command => ({ id, title, category: 'Reading', contexts: ['reader'], run, enabled });
    const sheet = (s: typeof r.sheet) => () => void (r.sheet = r.sheet === s ? null : s);
    return commands.register([
      // the desktop versions open the palette, sidebars or panels: here they open the mobile sheets
      defineCommand('reader.goTo', () => void (r.goTo = true), ok),
      defineCommand('reader.toggleToc', () => contents('contents'), ok),
      defineCommand('reader.toggleThumbnails', () => contents('pages'), () => ok() && !!session.handle?.capabilities.thumbnails),
      defineCommand('reader.find', search, ok),
      defineCommand('reader.findNext', () => (find.open ? find.step(1) : search()), ok),
      defineCommand('reader.findPrev', () => (find.open ? find.step(-1) : search()), ok),
      defineCommand('reader.closeFind', () => {
        r.findBar = false;
        if (r.right === 'search') r.right = null;
        find.close();
      }, () => find.open),
      defineCommand('app.back', () => void back.handle()),
      plain('reader.toggleChrome', 'Show or hide the reader tools', () => (r.chrome = !r.chrome)),
      plain('reader.openContents', 'Contents', () => contents('contents')),
      plain('reader.openNotes', 'Highlights and notes', () => contents('highlights')),
      plain('reader.openText', 'Text settings', sheet('text'), () => ok() && !!session.handle?.capabilities.typography),
      plain('reader.openTheme', 'Theme', sheet('theme')),
      plain('reader.openView', 'View options', sheet('view')),
      plain('reader.lockRotation', 'Lock rotation', () => {
        r.rotationLocked = !r.rotationLocked;
        lockOrientation(r.rotationLocked);
        flashPill(r.rotationLocked ? 'Rotation locked' : 'Rotation unlocked');
      }),
      plain('reader.lineGuide', 'Line guide', () => void (tools.ruler = !tools.ruler)),
    ]);
  }

  let pillTimer: ReturnType<typeof setTimeout> | undefined;
  function flashPill(text: string) {
    r.pill = text;
    clearTimeout(pillTimer);
    pillTimer = setTimeout(() => (r.pill = null), 2000);
  }

  // ---- annotations (the desktop Annotator; mobile menus) -----------------------------------------------------------

  function installAnnotations(): () => void {
    const ctl = new Annotator(session);
    r.ctl = ctl;
    const e = session.engine!;
    const hasSel = () => library && !!session.selection;
    const color = (c: 'yellow' | 'green' | 'blue' | 'pink') => () => void (ctl.highlight(c) && haptic('confirm'));
    const offs = [
      commands.register([
        defineCommand('annotate.highlightYellow', color('yellow'), hasSel),
        defineCommand('annotate.highlightGreen', color('green'), hasSel),
        defineCommand('annotate.highlightBlue', color('blue'), hasSel),
        defineCommand('annotate.highlightPink', color('pink'), hasSel),
        defineCommand('annotate.note', () => {
          if (session.selection) {
            const a = ctl.highlight(ctl.lastColor);
            if (a) r.noteFor = a.id;
          } else if (ctl.popover) r.noteFor = ctl.popover.id;
          ctl.popover = null;
        }, () => hasSel() || !!ctl.popover),
        defineCommand('annotate.bookmark', async () => {
          const had = !!ctl.here;
          await ctl.toggleBookmark();
          if (!had) haptic('confirm');
        }, () => library && !!session.location),
        defineCommand('annotate.togglePanel', () => void commands.execute('reader.openNotes')),
        defineCommand('annotate.exportMarkdown', () => exportHighlights(ctl), () => ctl.store.items.length > 0),
        defineCommand('annotate.copyQuote', () => ctl.copyQuote(), () => hasSel() || !!ctl.popover),
      ]),
      registerUndoSource('reader', { canUndo: () => ctl.store.canUndo, canRedo: () => ctl.store.canRedo, undo: () => ctl.undo(), redo: () => ctl.redo() }),
      e.on('decorationclick', (d) => {
        if (d.layer === 'annotations') ctl.openPopover(d.id, ctl.toViewport(d.rect));
      }),
      e.on('tap', (t) => {
        if (t.hit !== 'page' || session.kind !== 'comic') return; // reflow and pdf report decorationclick
        const st = stage?.getBoundingClientRect();
        if (!st) return;
        void ctl.hitTest(t.x * st.width, t.y * st.height).then((h) => h && ctl.openPopover(h.id, ctl.toViewport(h.rect)), () => {});
      }),
    ];
    const stop = $effect.root(() => {
      $effect(() => {
        void ctl.store.items;
        void ctl.store.orphans;
        void ctl.verified;
        untrack(() => session.decorate('annotations', ctl.decorations()));
      });
    });
    if (coreMode() === 'fake') (globalThis as Record<string, unknown>).__QUIRE_ANNOTATIONS__ = ctl;
    if (library) void ctl.store.load().then(() => void ctl.reanchorAll(), (err) => console.warn('[annotations] load failed', err));
    return () => {
      stop();
      offs.forEach((f) => f());
      ctl.dispose();
      r.ctl = null;
      if ((globalThis as Record<string, unknown>).__QUIRE_ANNOTATIONS__ === ctl) delete (globalThis as Record<string, unknown>).__QUIRE_ANNOTATIONS__;
    };
  }

  async function exportHighlights(ctl: Annotator) {
    if (!platform.android) return ctl.exportMarkdown();
    const { share } = await import('./native');
    await share({ text: ctl.markdown(), title: `${ctl.title} — highlights`, mime: 'text/markdown' });
  }

  // ---- read-aloud + lookup ----------------------------------------------------------------------------------------

  function installSpeechAndLookup(): () => void {
    const lang = () => session.handle?.metadata.language ?? null;
    void speech.init();
    const offs = [
      registerSpeechCommands(() => session.engine ?? null, () => ({ lang: lang() })),
      registerLookupCommands(() => {
        const s = session.selection;
        return s ? { text: s.text, rect: readerApi.selectionRect() ?? undefined, lang: lang() } : null;
      }),
    ];
    return () => {
      offs.forEach((f) => f());
      lookupPopover.close();
      speech.error = null;
    };
  }
  $effect(() => {
    if (speech.state === 'idle') return;
    const t = r.title;
    const c = r.chapter;
    untrack(() => setReadAloudMeta(t, c));
  });

  // ---- lifecycle ---------------------------------------------------------------------------------------------------

  onMount(() => {
    readerApi.session = session;
    readerApi.stage = stage ?? null;
    setReadingActive(true);
    interacted();
    const flush = () => void session.flush();
    const onVis = () => document.visibilityState === 'hidden' && flush();
    window.addEventListener('pagehide', flush);
    document.addEventListener('visibilitychange', onVis);
    const desktop = registerReaderCommands({ session, find, tools, ui, stage: () => stage ?? null });
    const mine = registerMobileCommands(); // after: replaces the palette/sidebar versions and app.back
    const offs = [
      provideReader({
        bookId,
        here: () => (session.location ? ($state.snapshot(session.location.locator) as Locator) : null),
        syncJump: (to) => session.syncJump(to),
        jump: (to) => session.jump(to),
      }),
      () => window.removeEventListener('pagehide', flush),
      () => document.removeEventListener('visibilitychange', onVis),
    ];
    let annotations: (() => void) | null = null;
    let speechOff: (() => void) | null = null;
    const whenReady = $effect.root(() => {
      $effect(() => {
        if (session.status !== 'ready' || annotations) return;
        untrack(() => {
          annotations = installAnnotations();
          speechOff = installSpeechAndLookup();
        });
      });
    });
    if (import.meta.env.DEV || !isTauri()) (globalThis as Record<string, unknown>).__QUIRE_READER__ = { session, find, tools, ui, readerApi, core, r };
    void start();
    return () => {
      whenReady();
      speechOff?.();
      annotations?.();
      cleanups.forEach((f) => f());
      offs.forEach((f) => f());
      mine(); // mine first: the desktop cleanup then puts the shell's app.back back
      desktop();
      find.cancel();
      tools.dispose();
      session.dispose();
      setReadingActive(false);
      clearTimeout(sleepTimer);
      clearTimeout(hudTimer);
      clearTimeout(pillTimer);
      keepScreenOn(false);
      volumeKeys(false);
      immersive(false, false);
      brightness(null);
      speech.followPages = true;
      if (r.rotationLocked) lockOrientation(false);
      if (readerApi.session === session) {
        readerApi.session = null;
        readerApi.stage = null;
      }
    };
  });

  $effect(() => {
    void session.engine;
    session.applyPresentation();
  });
  $effect(() => {
    const on = settings.value.pageAnimations;
    untrack(() => session.engine?.setOptions?.({ animatePageTurns: on }));
  });

  // Tablet landscape: a PDF of portrait pages opens as a paged two-page spread unless the book says otherwise (§5.4.6).
  // Not saved per book: rotating back to portrait returns to the book's own layout.
  $effect(() => {
    const e = session.engine;
    if (!ready || !e || session.kind !== 'pdf') return;
    const spread = r.tablet && r.landscape && P.twoPagesLandscape && !session.bookSettings.flow && !session.bookSettings.spread;
    untrack(() => {
      if (spread) e.setPresentation({ flow: 'paginated', spread: 'double', fit: 'page' });
      else e.setPresentation({ flow: session.flow, spread: session.spread, fit: session.fit });
    });
  });

  // Opened from a library full-text hit (openDocument(path, { locator, find })): the in-book search with that query, the
  // hit at the opening place selected (FindState starts at the first hit from the current position) without moving.
  let foundOnce = false;
  $effect(() => {
    const q = book.initialFind;
    if (!ready || !q || foundOnce) return;
    foundOnce = true;
    untrack(() => {
      find.show(q);
      if (r.tablet) r.right = 'search';
      else r.findBar = true;
    });
  });

  // Settings › Comics default direction: a comic that says nothing about its direction opens in it. Saved for the book
  // (the desktop session reads the book's setting); the View sheet changes it per book as before.
  $effect(() => {
    if (!ready || session.kind !== 'comic') return;
    untrack(() => {
      if (P.comicDirection === 'rtl' && !session.bookSettings.direction && !session.handle?.metadata.direction) session.setBookSetting({ direction: 'rtl' });
    });
  });

  // Snackbars ride above the status line, the mini player or the find bar (§5.8)
  $effect(() => {
    const lift = r.findBar ? 72 : speech.state !== 'idle' || tools.auto !== 'off' ? 112 : 44;
    document.documentElement.style.setProperty('--snackbar-reader-lift', `${lift}px`);
    return () => document.documentElement.style.removeProperty('--snackbar-reader-lift');
  });
</script>

<div
  class="reader"
  class:tablet={r.tablet}
  class:ready
  class:fixed={r.fixed}
  class:focus={tools.focus}
  data-testid="mobile-reader"
  data-status={session.status}
  data-chrome={r.chrome ? 'shown' : 'hidden'}
  data-book-id={bookId}
  data-open-ms={session.openMs || undefined}
  style:--page-top="{latched.top}px"
  style:--page-left="{latched.left}px"
  style:--page-right="{latched.right}px"
  aria-label="Reader: {r.title}"
  onpointerdowncapture={interacted}
>
  <div class="row">
    {#if r.tablet && ready}<TabletPanels {r} side="left" />{/if}
    <div class="area">
      <div class="stage" bind:this={stage} data-testid="reader-stage"></div>
      {#if slow && !ready}
        <div class="skeleton" aria-hidden="true">
          <div class="sheet">
            <Skeleton width="38%" height="14px" />
            <Skeleton lines={6} height="10px" />
            <Skeleton lines={5} height="10px" />
          </div>
        </div>
      {/if}
      {#if ready}
        <StatusLine {r} />
        {#if tools.ruler}<Ruler {tools} />{/if}
        {#if r.tablet}<TabletChrome {r} />{/if}
        <ReadAloudPill {r} />
        <AutoScrollPill {r} />
      {/if}
    </div>
    {#if r.tablet && ready}<TabletPanels {r} side="right" />{/if}
  </div>

  {#if ready}
    {#if !r.tablet}
      <PhoneChrome {r} />
      <LookupSheet {r} />
    {:else}
      <LookupPopover />
    {/if}
    {#if ui.footnote}<FootnoteSheet {r} />{/if}
    {#if library && r.ctl}
      <SelectionMenu {r} ctl={r.ctl} />
      {#if r.noteFor}<NoteEditor {r} ctl={r.ctl} id={r.noteFor} />{/if}
    {/if}
    {#if r.goTo}<GoToDialog {r} />{/if}
  {/if}

  {#if r.hud}<div class="hud" role="status" data-testid="text-size-hud">{r.hud}</div>{/if}
  {#if r.pill}<div class="pill" role="status" data-testid="reader-pill">{r.pill}</div>{/if}
  {#if !ready}<span class="sr-only" role="status">Opening {book.title}</span>{/if}
</div>

{#if password}
  <PasswordDialog
    retry={password.retry}
    title={book.title}
    onsubmit={(v) => {
      password?.resolve(v);
      password = null;
    }}
  />
{/if}

<style>
  .reader {
    position: relative;
    height: 100%;
    background: var(--bg);
    color: var(--text);
    overflow: hidden;
    /* the status line's band at the bottom (§5.4.2) */
    --status-h: 40px;
  }
  .row {
    position: absolute;
    inset: 0;
    display: flex;
  }
  .area {
    position: relative;
    flex: 1;
    min-width: 0;
  }
  /* Reflowed text starts under the (latched) status bar height and ends above the status line, so nothing re-lays
     out when the bars or the chrome come and go. Fixed layouts fill the screen down to the status line. */
  .stage {
    position: absolute;
    inset: var(--page-top) var(--page-right) var(--status-h) var(--page-left);
    opacity: 0;
    transition: opacity var(--dur-base) var(--ease-out);
  }
  .fixed .stage { top: 0; }
  .ready .stage { opacity: 1; }
  .focus .stage { bottom: 8px; }
  .skeleton {
    position: absolute;
    inset: 0;
    display: grid;
    place-items: center;
  }
  .sheet {
    width: min(62ch, 80%);
    display: grid;
    gap: var(--space-6);
  }
  .hud,
  .pill {
    position: absolute;
    left: 50%;
    translate: -50% -50%;
    z-index: var(--z-modal);
    background: var(--flyout-bg);
    color: var(--text);
    border: 1px solid var(--border);
    box-shadow: var(--shadow-3);
    pointer-events: none;
    animation: pop 160ms var(--ease-out);
  }
  .hud {
    top: 50%;
    min-width: 88px;
    padding: 14px 20px;
    border-radius: var(--radius-lg);
    font: 600 34px/1 var(--font-serif, 'Literata Variable', serif);
    text-align: center;
    font-variant-numeric: tabular-nums;
  }
  .pill {
    top: 42%;
    padding: 10px 18px;
    border-radius: var(--radius-full);
    font-size: var(--text-sm);
    white-space: nowrap;
    max-width: calc(100% - 32px);
    overflow: hidden;
    text-overflow: ellipsis;
  }
  @keyframes pop {
    from { opacity: 0; scale: 0.98; }
  }
  /* PDF spoken word / sentence (the engine draws boxes inline): the reflow engines' soft accent wash */
  :global(.q-d.q-d-speech-word) {
    background: color-mix(in srgb, var(--accent) 26%, transparent) !important;
    border-radius: 3px;
    box-shadow: inset 0 -2px 0 color-mix(in srgb, var(--accent) 85%, transparent);
  }
  :global(.q-d.q-d-speech-sentence) {
    background: color-mix(in srgb, var(--accent) 9%, transparent) !important;
    border-radius: 3px;
  }
</style>
