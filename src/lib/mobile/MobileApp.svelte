<script lang="ts">
  // The mobile shell (phone + tablet), chosen at boot by main.ts instead of App.svelte. DESIGN.md §3.
  // Phone (and any compact window): bottom navigation, Settings and Sync are pushed screens.
  // Tablet medium/expanded: navigation rail, Settings is a destination. The reader is a full-screen layer over the
  // still-mounted tabs. Stores, commands, theme manager, toasts and error handling are the desktop ones.
  import './mobile.css';
  import { onMount, untrack, type Component } from 'svelte';
  import { cubicInOut } from 'svelte/easing';
  import { haptic, installPlatform, installSystemBars, platform, back, wide } from '../platform';
  import { installPairLinks } from './sync/pairPrefill.svelte';
  import { core, coreMode } from '../core/core';
  import { commands, contextStack, defineCommand, keymap } from '../commands';
  import { engineKindFor } from '../engines/sniff';
  import { ToastHost } from '../ui';
  import { app, closeBook, openDocument } from '../stores/app.svelte';
  import { RESUME_KEY } from './resume';
  import { settings } from '../stores/settings.svelte';
  import ErrorDialog from '../shell/ErrorDialog.svelte';
  import { installThemeManager } from '../shell/theme.svelte';
  import { registerGlobalCommands, registerThemeCommands } from '../shell/globalCommands';
  import { bootOpen, installDragDrop, setFileInput, SUPPORTED_EXTENSIONS } from '../shell/window.svelte';
  import { reportError } from '../shell/errors.svelte';
  import { installSync, sync, takeSettingsSection } from '../sync/sync.svelte';
  import { reducedMotion } from '../design/motion';
  import { adaptToLayout, nav, openSettings, openSync, peekFor, pushScreen, READER, rootBack, setTab, type Tab } from './nav.svelte';
  import { BottomNav, NavRail, type RailItem } from './ui';
  import LibraryScreen from './library/LibraryScreen.svelte';

  installPlatform(); // data-form/-window/-orientation, insets and Back, before the first paint

  type Loader = () => Promise<{ default: Component<any> }>; // eslint-disable-line @typescript-eslint/no-explicit-any
  const TABS: Record<Exclude<Tab, 'library'>, Loader> = {
    highlights: () => import('./highlights/HighlightsScreen.svelte'),
    search: () => import('./search/SearchScreen.svelte'),
    settings: () => import('./settings/SettingsScreen.svelte'),
  };
  const loadReader: Loader = () => import('./reader/MobileReader.svelte');

  const isWide = $derived(wide());
  const reading = $derived(app.view === 'reader' && !!app.book);
  const covered = $derived(reading || (!isWide && nav.screens.length > 0));
  const barHidden = $derived(nav.hideBar || nav.barScrolledAway);

  // tabs are mounted on first visit and kept (each keeps its scroll position and state)
  const visited = $state<Record<string, boolean>>({ library: true });
  $effect(() => {
    visited[nav.tab] = true;
  });

  const navItems = [
    { id: 'library', label: 'Library', icon: 'library' as const },
    { id: 'highlights', label: 'Highlights', icon: 'highlight' as const },
    { id: 'search', label: 'Search', icon: 'search' as const },
  ];
  const syncItem = $derived.by((): RailItem | null => {
    const s = sync.status?.state;
    if (!s || s === 'off') return null;
    if (s === 'syncing') return { id: 'sync', label: 'Syncing', icon: 'sync' };
    if (s === 'offline') return { id: 'sync', label: 'Offline', icon: 'cloud-off' };
    if (s === 'error' || s === 'revoked') return { id: 'sync', label: 'Sync error', icon: 'warning', tone: 'danger' };
    return { id: 'sync', label: 'Synced', icon: 'cloud-check' };
  });
  const railFooter = $derived([...(syncItem ? [syncItem] : []), { id: 'settings', label: 'Settings', icon: 'settings' as const }]);

  function select(id: string) {
    if (id === 'sync') return openSync();
    setTab(id as Tab);
  }

  // key context follows the view, as on the desktop (hardware keyboards hit the same keymap)
  $effect(() => {
    const f = app.book?.format;
    if (!reading || !f) return contextStack.setBase('library');
    const kind = engineKindFor(f);
    contextStack.setBase(kind === 'pdf' ? 'reader.fixed' : kind === 'comic' ? 'comic' : 'reader.reflow');
  });

  // the reader is a back layer: Back closes the book (§3.5 #8)
  $effect(() => {
    if (!reading) return;
    return untrack(() => back.push('reader', () => closeBook(), { gesture: peekFor(READER) }));
  });

  // Settings moves between pushed screen and rail destination when the layout flips
  $effect(() => {
    const w = isWide;
    untrack(() => adaptToLayout(w));
  });

  $effect(() => {
    void settings.value.customThemes;
    return untrack(registerThemeCommands);
  });

  $effect(() => {
    const id = app.book?.id ?? null;
    void core.windowSetBook(id).catch(() => {});
  });

  // phone: the bottom navigation slides away on scroll down and returns on scroll up or near the top (§3.2)
  const lastTop = new WeakMap<EventTarget, number>();
  function onScroll(e: Event) {
    const t = e.target as HTMLElement;
    if (!(t instanceof HTMLElement) || t.scrollHeight <= t.clientHeight) return;
    const prev = lastTop.get(t) ?? 0;
    const top = t.scrollTop;
    lastTop.set(t, top);
    if (top < 24) nav.barScrolledAway = false;
    else if (top - prev > 4) nav.barScrolledAway = true;
    else if (prev - top > 4) nav.barScrolledAway = false;
  }

  // Process death while reading (DESIGN 6.3): the book id outlives the process, the library reopens it (LibraryScreen.openLastBook).
  $effect(() => {
    const id = app.view === 'reader' ? app.book?.id : null;
    try {
      if (id && !/^(file|path):/.test(id)) localStorage.setItem(RESUME_KEY, id);
      else localStorage.removeItem(RESUME_KEY);
    } catch {
      /* storage blocked: no restore */
    }
  });

  let fileInput: HTMLInputElement | undefined = $state();
  $effect(() => setFileInput(fileInput ?? null));
  function pickFile(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const f = input.files?.[0];
    if (f) void openDocument(f);
    input.value = '';
  }
  const accept = SUPPORTED_EXTENSIONS.map((x) => `.${x}`).join(',');

  onMount(() => {
    const offs: (() => void)[] = [];
    void core.appVersion().then((v) => (app.version = v), () => {});
    offs.push(installThemeManager());
    offs.push(installSystemBars()); // window background + bar icons per theme, nav bar under open sheets
    offs.push(registerGlobalCommands());
    // mobile versions of the shell commands (registered after, so they replace the desktop ones)
    offs.push(
      commands.register([
        defineCommand('app.back', () => void back.handle()), // Esc = Back (§3.6); it never leaves the app
        defineCommand('app.settings', () => openSettings(takeSettingsSection())),
        defineCommand('app.openPalette', () => {}, () => false), // no palette UI on mobile
        defineCommand('app.cheatSheet', () => {}, () => false),
        defineCommand('app.toggleFullscreen', () => {}, () => false),
      ]),
    );
    offs.push(installPairLinks()); // quire://pair deep links (QR from the server's Devices page): prefill only
    offs.push(installDragDrop()); // also "open with" / share intents while running (onOpenFiles)
    offs.push(commands.onError((err, cmd) => reportError(err, cmd ? `Couldn’t ${cmd.title.toLowerCase()}.` : undefined)));
    back.setRoot(rootBack, () => nav.tab !== 'library');
    offs.push(() => back.setRoot(null));

    const onError = (e: ErrorEvent) => void (/ResizeObserver loop/.test(e.message) || reportError(e.error ?? e.message));
    const onRejection = (e: PromiseRejectionEvent) => reportError(e.reason);
    window.addEventListener('error', onError);
    window.addEventListener('unhandledrejection', onRejection);
    offs.push(() => window.removeEventListener('error', onError), () => window.removeEventListener('unhandledrejection', onRejection));

    // Android pauses the WebView without unloading it: save on the way to the background too
    const flush = () => void settings.flush();
    const onHide = () => document.visibilityState === 'hidden' && flush();
    window.addEventListener('pagehide', flush);
    document.addEventListener('visibilitychange', onHide);
    offs.push(() => window.removeEventListener('pagehide', flush), () => document.removeEventListener('visibilitychange', onHide));

    installSync();
    void bootOpen();

    if (coreMode() === 'fake') {
      const g = globalThis as Record<string, unknown>;
      g.__QUIRE__ = { commands, keymap, settings, app, contextStack, openDocument, closeBook };
      g.__QUIRE_MOBILE__ = { platform, back, nav, setTab, openSettings, openSync, haptic };
      if (new URLSearchParams(location.search).has('primitives')) pushScreen('primitives', () => import('./ui/Gallery.svelte'));
    }
    return () => offs.forEach((f) => f());
  });

  // Predictive back (§3.5): a pushed screen peeks 32 dp right and lets what's under it show; the reader shrinks to 0.92
  // with rounded corners over the library. Cancel springs back; a commit closes from where the finger left it.
  const peekOf = (key: number) => (nav.peek.key === key ? nav.peek : { p: 0, settling: nav.peek.key === null });
  const screenPeek = (p: number) => (p ? `transform:translateX(${32 * p}px);opacity:${1 - 0.3 * p}` : '');
  const readerPeek = (p: number) => (p ? `transform:scale(${1 - 0.08 * p});border-radius:${24 * p}px;overflow:hidden` : '');
  $effect(() => {
    // the layer that was peeking closed (commit) or the peek ended: forget it
    if (nav.peek.key === null) return;
    const alive = nav.peek.key === READER ? reading : nav.screens.some((s) => s.key === nav.peek.key);
    if (!alive) untrack(() => (nav.peek = { key: null, p: 0, settling: false }));
  });

  // screen push/pop: shared axis X, 32 dp + fade (§2.9)
  function axis(_n: Element, { dir = 1 }: { dir?: number } = {}) {
    return { duration: reducedMotion() ? 0 : 240, easing: cubicInOut, css: (t: number, u: number) => `opacity:${t};transform:translateX(${dir * u * 32}px)` };
  }
</script>

<div class="app" class:wide={isWide} class:reading data-testid="mobile-shell" data-layout={isWide ? 'rail' : 'bottom-nav'}>
  {#if isWide}
    <div class="rail" inert={reading}>
      <NavRail items={navItems} footer={railFooter} current={nav.tab} onselect={select} />
    </div>
  {/if}

  <main class="tabs" class:has-bar={!isWide && !barHidden} inert={covered} onscrollcapture={isWide ? undefined : onScroll}>
    <div class="pane" class:active={nav.tab === 'library'} inert={nav.tab !== 'library'} data-tab="library">
      <LibraryScreen />
    </div>
    {#each Object.entries(TABS) as [id, load] (id)}
      {#if visited[id]}
        <div class="pane" class:active={nav.tab === id} inert={nav.tab !== id} data-tab={id}>
          {#await load() then m}<m.default />{/await}
        </div>
      {/if}
    {/each}
  </main>

  {#if !isWide}
    <BottomNav items={navItems} current={nav.tab} onselect={select} hidden={barHidden || covered} />
  {/if}

  {#each nav.screens as s, i (s.key)}
    <div class="screen" class:settling={peekOf(s.key).settling} style={screenPeek(peekOf(s.key).p)} inert={i < nav.screens.length - 1} data-screen={s.id} in:axis out:axis>
      {#await s.load() then m}<m.default {...s.props} />{/await}
    </div>
  {/each}

  {#if reading && app.book}
    <!-- keyed: opening another book (Open with, a link) replaces the reader, saving and disposing the old one -->
    <div class="reader" class:settling={peekOf(READER).settling} style={readerPeek(peekOf(READER).p)} inert={nav.screens.length > 0} data-testid="reader-layer">
      {#key app.book.id}
        {#await loadReader() then m}<m.default bookId={app.book.id} />{/await}
      {/key}
    </div>
  {/if}
</div>

<ErrorDialog />
<div class="snackbars" class:wide={isWide} class:reading class:bar={!isWide && !barHidden && !covered}>
  <ToastHost />
</div>
<input bind:this={fileInput} class="sr-only" type="file" {accept} tabindex="-1" aria-hidden="true" data-testid="open-file-input" onchange={pickFile} />

<style>
  .app {
    position: relative;
    height: 100vh;
    height: 100dvh;
    display: flex;
    overflow: clip; /* never scrolled as a whole, not even by scrollIntoView */
    background: var(--bg);
    color: var(--text);
  }
  .rail { flex: none; height: 100%; }
  .tabs {
    position: relative;
    flex: 1;
    min-width: 0;
    height: 100%;
    /* screens pad their scroll content by this so the last row clears the bottom navigation */
    --content-bottom: var(--inset-bottom);
  }
  .tabs.has-bar { --content-bottom: calc(var(--bottomnav-h) + var(--inset-bottom)); }
  /* the rail already pads the left inset */
  .wide .tabs, .wide .screen { --inset-left: 0px; }
  .pane {
    position: absolute;
    inset: 0;
    visibility: hidden;
    content-visibility: hidden; /* kept mounted and scrolled, costs no layout */
  }
  .pane.active { visibility: visible; content-visibility: visible; }
  .screen {
    position: absolute;
    inset: 0;
    z-index: calc(var(--z-sidebar) + 10); /* above the reader: Settings opens from its menu */
    background: var(--bg);
  }
  .wide .screen { left: calc(var(--rail-w) + var(--inset-left, 0px)); }
  .wide.reading .screen { left: 0; --inset-left: unset; } /* the rail is hidden while reading */
  .settling { transition: transform 160ms var(--ease-out), opacity 160ms var(--ease-out), border-radius 160ms var(--ease-out); }
  .reader {
    position: absolute;
    inset: 0;
    z-index: var(--z-sidebar);
    background: var(--bg);
  }

  /* Snackbars (§5.8): above the bottom navigation or the reader's status line; tablet: centred in the content area */
  .snackbars { --snackbar-bottom: calc(var(--inset-bottom) + 12px); }
  .snackbars.bar { --snackbar-bottom: calc(var(--inset-bottom) + var(--bottomnav-h) + 12px); }
  .snackbars.reading { --snackbar-bottom: calc(var(--inset-bottom) + var(--snackbar-reader-lift, 40px)); }
  .snackbars :global(.host) {
    bottom: var(--snackbar-bottom);
    left: 12px;
    right: 12px;
    translate: none;
    align-items: stretch;
    transition: bottom 200ms var(--ease-out);
  }
  .snackbars.wide :global(.host) {
    left: calc(var(--rail-w) + (100vw - var(--rail-w)) / 2);
    right: auto;
    translate: -50% 0;
    bottom: calc(var(--inset-bottom) + 24px);
    align-items: center;
  }
  .snackbars.wide.reading :global(.host) { left: 50%; }
  .snackbars :global(.toast) {
    min-height: 52px;
    max-width: 480px;
    padding: 4px 4px 4px 16px;
    border-radius: var(--radius-md);
  }
  .snackbars:not(.wide) :global(.toast) { max-width: none; }
  .snackbars :global(.toast .msg) { flex: 1; }
  .snackbars :global(.toast .action) { height: 44px; padding: 0 12px; font-size: var(--text-sm); }
  .snackbars :global(.toast .x) { width: 44px; height: 44px; }
</style>
