<script lang="ts" module>
  import { installMobileLibrary } from './state.svelte';
  installMobileLibrary();
</script>

<script lang="ts">
  import { boot } from '../resume';
  // The Library tab (DESIGN.md §5.1). Phone: greeting header (collapses to "Library"), Continue reading carousel,
  // toolbar + collection chips, 3-column grid, Book sheet, pull to sync. Tablet (rail): 88 dp header with the search
  // field, view, Sort / Filter popovers and Add; a row of Continue tiles; chips beside the label; a 150 dp grid; book
  // details in a side panel (docked in landscape). Data, filters and actions are the desktop library's.
  import { onMount, untrack } from 'svelte';
  import type { Book, Collection } from '../../core/bindings';
  import { commands } from '../../commands';
  import { core } from '../../core/core';
  import { app } from '../../stores/app.svelte';
  import { perfMarkAfterPaint } from '../../core/perf';
  import { Button, Icon, Popover, ProgressBar, SegmentedControl, type MenuItem } from '../../ui';
  import { greeting } from '../../library/format';
  import { filtersActive, lib, openLibraryBook, reload, setPrefs, startCoverPassNow, visibleBooks } from '../../library/library.svelte';
  import { paired } from '../../sync/sync.svelte';
  import { settings } from '../../stores/settings.svelte';
  import { platform, wide } from '../../platform';
  import { nav, onReselect, openSettings, pushScreen, setTab } from '../nav.svelte';
  import { ActionSheet, BottomSheet, Chip, IconButton, PullToRefresh, longpress } from '../ui';
  import { search } from '../search/query.svelte';
  import BookGrid from './BookGrid.svelte';
  import ContinueRow from './ContinueRow.svelte';
  import EmptyLibrary from './EmptyLibrary.svelte';
  import BookSheetHost from './BookSheetHost.svelte';
  import LibraryDialogs from './LibraryDialogs.svelte';
  import SortOptions, { SORTS } from './SortOptions.svelte';
  import FilterOptions from './FilterOptions.svelte';
  import AddOptions from './AddOptions.svelte';
  import SyncButton from './SyncButton.svelte';
  import {
    askRemove, cloudOnly, deleteCollection, endSelect, forSelected, isMissing, isQueued, isDownloading, setKeepOffline, showBook, syncNow, toggleSelect, ui,
  } from './state.svelte';

  const tablet = $derived(wide());
  const prefs = $derived(settings.value.library);
  const books = $derived(visibleBooks());
  const narrowed = $derived(filtersActive() || lib.query.onDevice || !!lib.query.text.trim());
  const showContinue = $derived(!narrowed && lib.continuing.length > 0 && settings.value.mobile.showContinueReading);
  const empty = $derived(lib.loaded && !narrowed && books.length === 0 && lib.collections.length === 0 && !lib.query.collection);
  const filterDot = $derived(!!(lib.query.status || lib.query.formats.length || lib.query.onDevice));

  // the library tab never filters by text (that is the Search tab's job)
  lib.query.text = '';

  // "All 42": the library's size, remembered while a collection or filter narrows the grid
  let allCount = $state(0);
  $effect(() => {
    if (lib.loaded && !narrowed && !lib.query.collection) allCount = books.length;
  });

  // re-query whenever what is asked for changes (as on the desktop)
  $effect(() => {
    void lib.query.formats.length;
    void lib.query.status;
    void lib.query.collection;
    void lib.query.onDevice;
    void prefs.sort;
    void prefs.reverse;
    void reload();
  });
  $effect(() => {
    if (lib.loaded) perfMarkAfterPaint('library-interactive');
  });

  // phone: Edit details is a pushed full-screen editor (tablet: the desktop dialog, in LibraryDialogs)
  $effect(() => {
    const b = lib.editing;
    if (!b || tablet) return;
    untrack(() => {
      lib.editing = null;
      pushScreen('edit-book', () => import('./EditBook.svelte'), { bookId: b.id });
    });
  });

  let scroller: HTMLElement | undefined = $state();
  let scrolled = $state(0);
  const collapse = $derived(Math.min(1, scrolled / 48));

  $effect(() => {
    const s = scroller;
    if (!s) return;
    let raf = 0;
    const on = () => {
      if (!raf) raf = requestAnimationFrame(() => ((raf = 0), (scrolled = s.scrollTop)));
    };
    s.addEventListener('scroll', on, { passive: true });
    return () => (s.removeEventListener('scroll', on), cancelAnimationFrame(raf));
  });

  onMount(() => {
    startCoverPassNow();
    void openLastBook();
    return onReselect('library', () => scroller?.scrollTo({ top: 0, behavior: 'smooth' }));
  });

  /** "Open the last book when Quire starts" (Settings › Reading): once per cold start, unless something else opened. */
  async function openLastBook() {
    await settings.ready;
    if (app.view !== 'library' || app.opening) return;
    // The process died (or was swiped away) in the reader: go back to that book, whatever the setting says.
    const resume = boot.resume;
    boot.resume = null; // once per process
    if (resume) {
      const b = (await core.getBook(resume).catch(() => null)) as Book | null;
      if (b && app.view === 'library' && !app.opening) return void openLibraryBook(b);
    }
    if (!settings.value.mobile.openLastBook) return;
    const [last] = await core.continueReading(1).catch(() => [] as Book[]);
    if (last && app.view === 'library' && !app.opening) void openLibraryBook(last);
  }

  function open(b: Book) {
    if (ui.selecting) return toggleSelect(b.id);
    if (isMissing(b) || isQueued(b) || isDownloading(b)) return showBook(b);
    void openLibraryBook(b);
  }
  const long = (b: Book) => (ui.selecting ? toggleSelect(b.id) : showBook(b));

  // ---- sheets (phone) / popovers (tablet) ----
  let sortOpen = $state(false);
  let filterOpen = $state(false);
  let addOpen = $state(false);
  const sortShort = $derived(SORTS.find((s) => s.id === prefs.sort)?.short ?? 'Sort');
  function resetFilters() {
    lib.query.status = null;
    lib.query.formats = [];
    lib.query.collection = null;
    lib.query.onDevice = false;
  }

  // collection chip long-press menu
  let collMenu = $state<Collection | null>(null);
  let collMenuOpen = $state(false);
  const collItems = $derived<MenuItem[]>(
    collMenu
      ? [
          { id: 'rename', label: 'Rename…', icon: 'edit', onselect: () => (lib.collectionDialog = { rename: collMenu! }) },
          ...(paired() ? [{ id: 'offline', label: `Keep offline on this ${platform.form === 'tablet' ? 'tablet' : 'phone'}`, icon: 'download' as const, checked: collMenu.keepOffline, onselect: () => void setKeepOffline(collMenu!) }] : []),
          { type: 'separator' },
          { id: 'delete', label: 'Delete collection', icon: 'trash', danger: true, onselect: () => void deleteCollection(collMenu!) },
        ]
      : [],
  );
  function chipMenu(c: Collection) {
    collMenu = c;
    collMenuOpen = true;
  }

  // ---- selection mode ----
  const selBooks = $derived(ui.selected.map((id) => books.find((b) => b.id === id)).filter((b): b is Book => !!b));
  let selMoreOpen = $state(false);
  let selCollOpen = $state(false);
  const selMore = $derived<MenuItem[]>([
    { id: 'finished', label: 'Mark as finished', icon: 'check-circle', onselect: () => void forSelected('library.markFinished') },
    { id: 'unread', label: 'Mark as unread', icon: 'undo', onselect: () => void forSelected('library.markUnread') },
    ...(selBooks.some((b) => b.synced && b.available && !b.kept) ? [{ id: 'rmdl', label: 'Remove download', icon: 'download' as const, onselect: () => void forSelected('library.removeDownload') }] : []),
    ...(paired() && selBooks.some((b) => !b.synced) ? [{ id: 'remote', label: 'Add to Library', icon: 'cloud' as const, onselect: () => void forSelected('library.addToRemote') }] : []),
    { type: 'separator' },
    { id: 'remove', label: 'Remove from library…', icon: 'trash', danger: true, onselect: () => askRemove(selBooks) },
  ]);
  const selColl = $derived<MenuItem[]>([
    ...lib.collections.map((c) => ({
      id: c.id,
      label: c.name,
      icon: 'collection' as const,
      onselect: async () => {
        const ids = selBooks.filter((b) => !b.collections.includes(c.id)).map((b) => b.id);
        endSelect();
        for (const bookId of ids) await commands.execute('library.toggleCollection', { bookId, collectionId: c.id });
      },
    })),
    { id: 'new', label: 'New collection…', icon: 'plus', onselect: () => void commands.execute('library.newCollection') },
  ]);

  function toSearch() {
    setTab('search');
    search.focus = true;
  }
</script>

{#snippet sortButton(attrs?: Record<string, unknown>)}
  <button type="button" class="tool text" {...attrs} onclick={tablet ? undefined : () => (sortOpen = true)} data-testid="sort-button" aria-label="Sort: {sortShort}">
    <Icon name="sort" size={tablet ? 20 : 24} /><span>{sortShort}</span>
  </button>
{/snippet}
{#snippet viewToggle()}
  <IconButton icon={prefs.view === 'grid' ? 'list' : 'grid'} label={prefs.view === 'grid' ? 'Show as list' : 'Show as grid'} onclick={() => commands.execute('library.toggleView')} data-testid="view-toggle" />
{/snippet}

{#snippet header()}
  {#if ui.selecting}
    <header class="head select" data-testid="app-bar">
      <IconButton icon="close" label="Leave selection" strong onclick={endSelect} data-testid="select-close" />
      <h1 class="count tabular" data-testid="select-count">{ui.selected.length} selected</h1>
      {#if selBooks.some(cloudOnly)}<IconButton icon="download" label="Download" onclick={() => void forSelected('library.download')} data-testid="select-download" />{/if}
      <IconButton icon="collection" label="Add to collection" onclick={() => (selCollOpen = true)} data-testid="select-collection" />
      <IconButton icon="more-vertical" label="More" onclick={() => (selMoreOpen = true)} data-testid="select-more" />
    </header>
  {:else if !tablet}
    <header class="head phone" data-testid="app-bar" style:--k={collapse}>
      <div class="titles">
        <h1 class="greet">{greeting()}</h1>
        <span class="small" aria-hidden="true">Library</span>
      </div>
      {#if paired()}<SyncButton />{/if}
      {#if !empty}<IconButton icon="plus" label="Add books" onclick={() => (addOpen = true)} data-testid="add-books" />{/if}
      <IconButton icon="settings" label="Settings" data-testid="open-settings" onclick={() => openSettings()} />
    </header>
  {:else}
    <header class="head tab" data-testid="app-bar">
      <h1 class="greet">{greeting()}</h1>
      {#if !empty}
        <div class="field">
          <Icon name="search" size={20} />
          <input
            type="search"
            enterkeyhint="search"
            placeholder="Titles, authors and text"
            aria-label="Search titles, authors and text"
            bind:value={search.q}
            onfocus={toSearch}
            data-testid="library-search"
          />
        </div>
        <div class="seg">
          <SegmentedControl
            size="sm"
            label="View"
            value={prefs.view}
            onchange={(v) => setPrefs({ view: v })}
            options={[
              { value: 'grid', label: 'Cover grid', icon: 'grid', iconOnly: true },
              { value: 'list', label: 'List', icon: 'list', iconOnly: true },
            ]}
          />
        </div>
        <div class="sort">
          <Popover bind:open={sortOpen} label="Sort by" placement="bottom-end" size="sm">
            {#snippet trigger(attrs)}{@render sortButton(attrs)}{/snippet}
            <div class="pop"><SortOptions onpick={() => (sortOpen = false)} /></div>
          </Popover>
        </div>
        <div class="filt">
          <Popover bind:open={filterOpen} label="Filter" placement="bottom-end" size="sm">
            {#snippet trigger(attrs)}
              <button type="button" class="tool text" class:dot={filterDot} {...attrs} data-testid="filter-button"><Icon name="filter" size={20} /><span>Filter</span></button>
            {/snippet}
            <div class="pop">
              <div class="pop-head">
                <span>Filter · {books.length} {books.length === 1 ? 'book' : 'books'}</span>
                {#if narrowed || lib.query.collection}<button type="button" class="reset" onclick={resetFilters}>Reset</button>{/if}
              </div>
              <FilterOptions />
            </div>
          </Popover>
        </div>
      {/if}
      {#if !empty}<div class="add">
        <Popover bind:open={addOpen} label="Add books" placement="bottom-end" size="sm">
          {#snippet trigger(attrs)}<Button {...attrs} variant="secondary" icon="plus" data-testid="add-books">Add</Button>{/snippet}
          <div class="pop wide"><AddOptions onpick={() => (addOpen = false)} /></div>
        </Popover>
      </div>{/if}
    </header>
  {/if}
{/snippet}

<section class="lib" class:tablet data-testid="mobile-library">
  <div class="row">
    <div class="main">
      <PullToRefresh bind:el={scroller} enabled={paired() && !ui.selecting} onrefresh={syncNow} testid="library-scroller">
        <div class="content">
          {@render header()}
          {#if lib.ingest && !empty}
            <div class="ingest" role="status" data-testid="ingest">
              <span>Adding books from your folders · <span class="tabular">{lib.ingest.done} of {lib.ingest.total}</span></span>
              <div class="ingest-bar"><ProgressBar value={lib.ingest.total ? lib.ingest.done / lib.ingest.total : undefined} label="Scanning folders" /></div>
            </div>
          {/if}
          {#if empty}
            <EmptyLibrary />
          {:else if lib.loaded}
            {#if showContinue}
              <ContinueRow books={lib.continuing} {tablet} onopen={open} onlong={long} />
            {/if}

            <div class="toolbar">
              <h2 class="m-caps label" data-testid="shelf-heading">Library · <span class="tabular">{books.length}</span></h2>
              {#if !tablet}
                <div class="tools">
                  {@render sortButton()}
                  {@render viewToggle()}
                  <IconButton icon="filter" label="Filter" dot={filterDot} onclick={() => (filterOpen = true)} data-testid="filter-button" />
                </div>
              {/if}
              {#if tablet}{@render chips()}{/if}
            </div>
            {#if !tablet}{@render chips()}{/if}

            {#if books.length && scroller}
              <div class="shelf"><BookGrid {books} view={prefs.view} {scroller} onopen={open} onlong={long} /></div>
            {:else if !books.length}
              <div class="none" data-testid="library-no-match">
                <h3>Nothing matches</h3>
                <p>{lib.query.collection && !filtersActive() ? 'Long-press a book and choose Collections to add it here.' : 'No books match these filters.'}</p>
                <Button variant="secondary" onclick={resetFilters}>Clear filters</Button>
              </div>
            {/if}
          {/if}
        </div>
      </PullToRefresh>
    </div>
    {#if tablet}<BookSheetHost owner="library" />{/if}
  </div>
  {#if !tablet}<BookSheetHost owner="library" />{/if}

  {#if !tablet}
    <BottomSheet bind:open={sortOpen} title="Sort by" testid="sort-sheet">
      <SortOptions onpick={() => (sortOpen = false)} />
    </BottomSheet>
    <BottomSheet bind:open={filterOpen} title="Filter · {books.length} {books.length === 1 ? 'book' : 'books'}" detents={['half', 'full']} testid="filter-sheet">
      {#snippet actions()}
        {#if narrowed || lib.query.collection}<Button variant="ghost" onclick={resetFilters} data-testid="filter-reset">Reset</Button>{/if}
      {/snippet}
      <FilterOptions />
    </BottomSheet>
    <BottomSheet bind:open={addOpen} title="Add books" testid="add-sheet">
      <AddOptions onpick={() => (addOpen = false)} />
    </BottomSheet>
  {/if}
  <ActionSheet bind:open={collMenuOpen} title={collMenu?.name} items={collItems} testid="collection-menu" />
  <ActionSheet bind:open={selMoreOpen} items={selMore} testid="select-menu" />
  <ActionSheet bind:open={selCollOpen} title="Add to collection" items={selColl} testid="select-collections" />
  {#if nav.tab === 'library'}<LibraryDialogs />{/if}
</section>

{#snippet chips()}
  <div class="chips" role="toolbar" aria-label="Collections" data-testid="collections">
    {#if lib.query.onDevice}
      <Chip label="On this {platform.form === 'tablet' ? 'tablet' : 'phone'}" selected removable onclick={() => (lib.query.onDevice = false)} testid="chip-on-device" />
    {/if}
    <Chip label="All" count={allCount || undefined} selected={!lib.query.collection} onclick={() => (lib.query.collection = null)} testid="chip-all" />
    {#each lib.collections as c (c.id)}
      <span class="hold" use:longpress={{ onlongpress: () => chipMenu(c) }}>
        <Chip label={c.name} count={c.count} selected={lib.query.collection === c.id} onclick={() => (lib.query.collection = lib.query.collection === c.id ? null : c.id)} testid="chip-collection" />
      </span>
    {/each}
    <button type="button" class="newc" aria-label="New collection" onclick={() => commands.execute('library.newCollection')} data-testid="chip-new"><Icon name="plus" size={18} /></button>
  </div>
{/snippet}

<style>
  .lib { height: 100%; }
  .row { display: flex; height: 100%; }
  .main { flex: 1; min-width: 0; height: 100%; container: library / inline-size; }
  .content { padding-bottom: calc(var(--content-bottom, 0px) + 24px); min-height: 100%; }

  /* ---- phone header: greeting row (64), collapsing into a 56 dp "Library" bar ---- */
  .head {
    position: sticky;
    top: 0;
    z-index: 5;
    display: flex;
    align-items: center;
    padding: var(--inset-top) calc(4px + var(--inset-right)) 0 calc(var(--gutter) + var(--inset-left));
    background: var(--bg);
    border-bottom: 1px solid transparent;
  }
  .phone { height: calc(var(--inset-top) + 64px - 8px * var(--k)); }
  .phone { border-bottom-color: color-mix(in oklab, var(--border-soft) calc(var(--k) * 100%), transparent); }
  .titles { position: relative; flex: 1; min-width: 0; height: 40px; display: flex; align-items: center; }
  .greet {
    margin: 0;
    font-family: var(--font-display);
    font-size: var(--text-2xl);
    font-weight: 600;
    line-height: 1.15;
    letter-spacing: -0.01em;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .phone .greet { opacity: calc(1 - var(--k)); transform: translateY(calc(var(--k) * -6px)); }
  .small { position: absolute; left: 0; font-size: var(--text-lg); font-weight: 600; opacity: var(--k); }
  .head :global(.mib) { color: var(--muted); }

  .select { height: calc(var(--inset-top) + 56px); padding-left: calc(4px + var(--inset-left)); border-bottom-color: var(--border-soft); }
  .count { flex: 1; margin: 0 0 0 4px; font-size: var(--text-lg); font-weight: 600; }
  .select :global(.mib) { color: var(--text); }

  /* ---- tablet header (88): greeting · field · view · sort · filter · Add; portrait wraps ---- */
  .tab {
    position: relative;
    display: grid;
    grid-template-columns: auto 1fr auto auto auto auto;
    grid-template-areas: 'greet field seg sort filt add';
    align-items: center;
    column-gap: 8px;
    min-height: calc(var(--inset-top) + 88px);
    padding: var(--inset-top) var(--gutter) 0;
  }
  .tab .greet { grid-area: greet; margin-right: 24px; }
  .field { grid-area: field; justify-self: end; width: 340px; }
  .seg { grid-area: seg; }
  .sort { grid-area: sort; }
  .filt { grid-area: filt; }
  .add { grid-area: add; margin-left: 4px; }
  /* narrower than ~1000 (portrait, or landscape with the details panel docked): the header wraps */
  @container library (max-width: 999px) {
    .tab {
      grid-template-columns: 1fr auto auto auto;
      grid-template-areas: 'greet greet greet add' 'field seg sort filt';
      row-gap: 12px;
      padding-bottom: 12px;
    }
    /* the air above the greeting row sits inside the bar, so its top padding stays exactly --inset-top */
    .tab .greet, .add { margin-top: 20px; }
    .field { width: auto; justify-self: stretch; }
  }
  .field {
    display: flex;
    align-items: center;
    gap: 10px;
    height: 44px;
    padding: 0 14px;
    border-radius: var(--radius-md);
    background: var(--surface-2);
    color: var(--muted);
  }
  .field input { flex: 1; min-width: 0; height: 100%; border: 0; background: none; color: var(--text); font: inherit; font-size: var(--text-sm); outline: none; }
  .field input::placeholder { color: var(--faint, var(--muted)); }
  .field input::-webkit-search-cancel-button { display: none; }
  .seg :global([role='radiogroup']) { height: 44px; }
  .add :global(.btn) { height: 44px; }

  .tool { display: inline-flex; align-items: center; gap: 8px; height: 48px; padding: 0 10px; border-radius: var(--radius-md); color: var(--muted); font-size: var(--text-md); position: relative; }
  .tool span { color: var(--text); }
  .tablet .tool { height: 44px; font-size: var(--text-sm); font-weight: 500; }
  .tool:active { background: var(--pressed); }
  .tool.dot::after { content: ''; position: absolute; top: 10px; left: 24px; width: 6px; height: 6px; border-radius: 50%; background: var(--accent); }

  .pop { width: 340px; margin: -4px; }
  .pop.wide { width: 360px; }
  .pop-head { display: flex; align-items: center; justify-content: space-between; padding: 12px var(--gutter) 8px; font-size: var(--text-md); font-weight: 600; }
  .reset { color: var(--accent); font-size: var(--text-sm); font-weight: 600; padding: 8px; margin: -8px; }

  .ingest { display: flex; align-items: center; gap: 12px; padding: 4px var(--gutter) 12px; font-size: var(--text-xs); color: var(--muted); }
  .ingest-bar { width: 120px; }

  /* ---- toolbar + chips ---- */
  .toolbar { display: flex; align-items: center; gap: 8px; min-height: 48px; padding: 24px calc(var(--gutter) - 8px) 0 var(--gutter); }
  .label { flex: 1; margin: 0; white-space: nowrap; }
  .tools { display: flex; align-items: center; }
  .tools :global(.mib) { color: var(--muted); }
  .chips {
    display: flex;
    align-items: center;
    gap: 8px;
    overflow-x: auto;
    scrollbar-width: none;
    padding: 4px var(--gutter);
    mask-image: linear-gradient(90deg, #000 calc(100% - 16px), transparent);
  }
  .chips::-webkit-scrollbar { display: none; }
  .chips > :global(*) { flex: none; }
  .hold { display: contents; }
  .newc { width: 32px; height: 32px; margin: 8px 0; display: grid; place-items: center; border-radius: 50%; border: 1px solid var(--border); color: var(--muted); }
  .shelf { padding: 16px var(--gutter) 0; }

  .tablet .toolbar { padding: 28px var(--gutter) 0; gap: 24px; }
  .tablet .label { flex: none; }
  .tablet .chips { flex: 1; min-width: 0; padding: 0; justify-content: flex-start; }
  .tablet .chips > :global(:first-child) { margin-left: auto; }
  .tablet .shelf { padding-top: 20px; }

  .none { display: flex; flex-direction: column; align-items: center; text-align: center; gap: 10px; padding: 48px var(--gutter); }
  .none h3 { margin: 0; font-family: var(--font-display); font-size: 22px; font-weight: 600; }
  .none p { margin: 0 0 8px; color: var(--muted); font-size: var(--text-sm); }
</style>
