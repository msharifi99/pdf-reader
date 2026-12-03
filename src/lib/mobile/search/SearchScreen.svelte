<script lang="ts">
  // The Search tab (DESIGN.md §5.2): a search field for an app bar; before typing, recent searches and the index
  // status; while typing, titles/authors and highlights live (150 ms), full text 400 ms after typing stops (and on
  // submit). Results: BOOKS, HIGHLIGHTS, IN BOOKS (grouped by book, snippets open the book at the hit).
  // Tablet expanded: two columns (Books + Highlights | In books).
  import { onMount, tick } from 'svelte';
  import type { AnnotationWithBook, Book } from '../../core/bindings';
  import { core } from '../../core/core';
  import { Icon } from '../../ui';
  import BookCover from '../../library/BookCover.svelte';
  import { lib, openHit, openLibraryBook } from '../../library/library.svelte';
  import { cancelLibrarySearch, librarySearch, type BookHits } from '../../indexing/search';
  import { indexProgress } from '../../indexing/progress.svelte';
  import { asColor, toAnn, whereLabel, type Ann } from '../../annotations/model';
  import { back, platform } from '../../platform';
  import { nav, onReselect, setTab } from '../nav.svelte';
  import { IconButton } from '../ui';
  import BookRow from '../library/BookRow.svelte';
  import BookSheetHost from '../library/BookSheetHost.svelte';
  import LibraryDialogs from '../library/LibraryDialogs.svelte';
  import { installMobileLibrary, isDownloading, isMissing, isQueued, showBook } from '../library/state.svelte';
  import { addRecent, loadRecent, removeRecent } from './recent';
  import { search } from './query.svelte';

  installMobileLibrary();

  let el: HTMLElement | undefined = $state();
  let input: HTMLInputElement | undefined = $state();
  let recent = $state(loadRecent());

  const q = $derived(search.q.trim());
  const twoCols = $derived(platform.form === 'tablet' && platform.window === 'expanded');

  // ---- titles/authors + highlights: live, 150 ms ----
  let books = $state.raw<Book[]>([]);
  let notes = $state.raw<{ ann: Ann; title: string; author: string }[]>([]);
  let quickFor = $state('');
  $effect(() => {
    const text = q;
    if (!text) {
      books = [];
      notes = [];
      quickFor = '';
      return;
    }
    let live = true;
    const t = setTimeout(async () => {
      const [b, n] = await Promise.all([
        core.listBooks({ sort: 'recent', text }).catch(() => [] as Book[]),
        core.listAllAnnotations(text).catch(() => [] as AnnotationWithBook[]),
      ]);
      if (!live) return;
      books = b.filter((x) => !lib.pending.includes(x.id));
      notes = n.filter((r) => r.annotation.type !== 'bookmark' && !r.annotation.deletedAt).map((r) => ({ ann: toAnn(r.annotation), title: r.bookTitle, author: r.bookAuthor }));
      quickFor = text;
    }, 150);
    return () => ((live = false), clearTimeout(t));
  });

  // ---- full text: 400 ms after typing stops, at once on submit ----
  let groups = $state.raw<(BookHits & { book?: Book })[]>([]);
  let textFor = $state('');
  let now = $state(0); // bumped by submit: skip the debounce
  $effect(() => {
    const text = q;
    const immediate = now;
    if (text.length < 2) {
      cancelLibrarySearch();
      groups = [];
      textFor = '';
      return;
    }
    void immediate;
    librarySearch(text, { limit: 200, debounceMs: immediate && text === submitted ? 0 : 400 }).then(
      async (r) => {
        if (!r) return; // superseded
        const withBooks = await Promise.all(r.map(async (g) => ({ ...g, book: lib.books.find((b) => b.id === g.bookId) ?? (await core.getBook(g.bookId).catch(() => undefined)) })));
        if (text !== q) return;
        groups = withBooks;
        textFor = text;
      },
      (err) => console.warn('[search] full-text search failed', err),
    );
  });
  let submitted = '';
  function submit() {
    if (!q) return;
    submitted = q;
    now++;
    recent = addRecent(q);
    input?.blur(); // the IME goes away to show the results
  }

  // ---- expand/collapse ----
  let allBooks = $state(false);
  let open = $state<Record<string, boolean>>({});
  $effect(() => {
    void q;
    allBooks = false;
    open = {};
  });

  const searching = $derived(q.length > 0);
  const settled = $derived(quickFor === q && (q.length < 2 || textFor === q));
  const nothing = $derived(settled && !books.length && !notes.length && !groups.length);
  const hitCount = $derived(groups.reduce((n, g) => n + g.hits.length, 0));
  const indexing = $derived(indexProgress.total > 0 && indexProgress.active);

  // ---- actions ----
  function remember() {
    if (q) recent = addRecent(q);
  }
  function openBook(b: Book) {
    remember();
    if (isMissing(b) || isQueued(b) || isDownloading(b)) return showBook(b, 'search');
    void openLibraryBook(b);
  }
  const long = (b: Book) => showBook(b, 'search');
  async function openNote(n: { ann: Ann }) {
    remember();
    const b = lib.books.find((x) => x.id === n.ann.bookId) ?? (await core.getBook(n.ann.bookId).catch(() => undefined));
    if (b) await openLibraryBook(b, { locator: n.ann.anchor.locator });
  }
  function openTextHit(bookId: string, locator: unknown) {
    remember();
    void openHit(bookId, locator, q);
  }
  function clear() {
    search.q = '';
    input?.focus();
  }

  // Back with text in the field clears it (§3.5 #7), only while this tab is in front
  $effect(() => {
    if (nav.tab !== 'search' || !search.q) return;
    return back.push('search-query', () => (search.q = ''));
  });

  // focus: first visit, re-tapping the tab, the tablet library header's field
  $effect(() => {
    if (search.focus && nav.tab === 'search') {
      search.focus = false;
      void tick().then(() => input?.focus());
    }
  });
  onMount(() => {
    void indexProgress.start().catch(() => {});
    if (nav.tab === 'search') input?.focus();
    return onReselect('search', () => {
      el?.scrollTo({ top: 0 });
      input?.focus();
    });
  });

  const plural = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;
</script>

{#snippet bookResults()}
  {#if books.length}
    <section class="group" data-testid="search-books">
      <h2 class="m-caps label">Books · <span class="tabular">{books.length}</span></h2>
      <div class="rows">
        {#each allBooks ? books : books.slice(0, 5) as b (b.id)}
          <BookRow book={b} onopen={openBook} onlong={long} testid="search-book" />
        {/each}
      </div>
      {#if books.length > 5 && !allBooks}<button type="button" class="more" onclick={() => (allBooks = true)}>Show all {books.length}</button>{/if}
    </section>
  {/if}
  {#if notes.length}
    <section class="group" data-testid="search-highlights">
      <h2 class="m-caps label">Highlights · <span class="tabular">{notes.length}</span></h2>
      {#each notes.slice(0, 3) as n (n.ann.id)}
        <button type="button" class="note" style:--ink="var(--ink-{asColor(n.ann.color)})" onclick={() => openNote(n)} data-testid="search-highlight">
          <span class="quote">{n.ann.anchor.quote.exact}</span>
          {#if n.ann.note}<span class="ntext">{n.ann.note}</span>{/if}
          <span class="src">{n.title} · {whereLabel(n.ann.anchor.locator)}</span>
        </button>
      {/each}
      {#if notes.length > 3}<button type="button" class="more" onclick={() => (remember(), setTab('highlights'))}>See all {notes.length}</button>{/if}
    </section>
  {/if}
{/snippet}

{#snippet textResults()}
  {#if groups.length}
    <section class="group" data-testid="search-text">
      <h2 class="m-caps label">In books · <span class="tabular">{hitCount}</span></h2>
      {#each groups as g (g.bookId)}
        {@const all = open[g.bookId]}
        <div class="hits" data-testid="search-text-book">
          <button type="button" class="hhead" onclick={() => g.book && openBook(g.book)}>
            <span class="tiny"><BookCover title={g.title} src={g.book?.coverUrl} bare /></span>
            <span class="htitle">{g.title}</span>
            <span class="hcount tabular">{plural(g.hits.length, 'match', 'matches')}</span>
          </button>
          {#each all ? g.hits : g.hits.slice(0, 3) as h, k (k)}
            <button type="button" class="hit" onclick={() => openTextHit(g.bookId, h.locator)} data-testid="search-hit">
              <span class="where tabular">{whereLabel(h.locator)}</span>
              <span class="snip">{#each h.segments as p, n (n)}{#if p.match}<mark>{p.text}</mark>{:else}{p.text}{/if}{/each}</span>
            </button>
          {/each}
          {#if g.hits.length > 3 && !all}<button type="button" class="more" onclick={() => (open = { ...open, [g.bookId]: true })}>Show all {g.hits.length}</button>{/if}
        </div>
      {/each}
    </section>
  {/if}
{/snippet}

<section class="screen" bind:this={el} data-testid="mobile-search">
  <header class="bar" data-testid="search-bar">
    <label class="field">
      <Icon name="search" size={20} />
      <input
        bind:this={input}
        bind:value={search.q}
        type="search"
        enterkeyhint="search"
        autocomplete="off"
        spellcheck="false"
        placeholder="Titles, authors, highlights and text"
        aria-label="Search titles, authors, highlights and text"
        onkeydown={(e) => e.key === 'Enter' && submit()}
        data-testid="search-field"
      />
      {#if search.q}<IconButton icon="close" label="Clear" size="row" onclick={clear} data-testid="search-clear" />{/if}
    </label>
  </header>

  {#if !searching}
    {#if recent.length}
      <section class="group">
        <h2 class="m-caps label">Recent</h2>
        {#each recent as r (r)}
          <div class="recent">
            <button type="button" class="rq" onclick={() => ((search.q = r), (submitted = r), now++)} data-testid="search-recent">
              <Icon name="history" size={20} /><span>{r}</span>
            </button>
            <IconButton icon="close" label="Remove “{r}”" size="row" onclick={() => (recent = removeRecent(r))} />
          </div>
        {/each}
      </section>
    {/if}
    {#if indexing}<p class="status tabular" data-testid="index-status">Text search covers {indexProgress.done} of {indexProgress.total} books. The rest are being indexed.</p>{/if}
  {:else if nothing}
    <div class="none" data-testid="search-none">
      <h3>No matches for ‘{q}’</h3>
      {#if indexing}<p class="tabular">Text search covers {indexProgress.done} of {indexProgress.total} books. The rest are being indexed.</p>{/if}
    </div>
  {:else if twoCols && groups.length && (books.length || notes.length)}
    <div class="cols">
      <div class="left">{@render bookResults()}</div>
      <div class="right">{@render textResults()}</div>
    </div>
  {:else}
    {@render bookResults()}
    {@render textResults()}
  {/if}
  {#if searching && !settled && !nothing}<p class="status">Searching…</p>{/if}
</section>

<BookSheetHost owner="search" docked={false} />
{#if nav.tab === 'search'}<LibraryDialogs />{/if}

<style>
  .screen { height: 100%; overflow-y: auto; padding-bottom: calc(var(--content-bottom, 0px) + 24px); }
  /* tablets: rows and snippets keep a readable measure instead of running the width of a landscape screen */
  .screen > :global(*) { max-width: 960px; margin-inline: auto; }
  .bar {
    position: sticky;
    top: 0;
    z-index: 5;
    padding: calc(var(--inset-top) + 8px) calc(var(--gutter) + var(--inset-right)) 8px calc(var(--gutter) + var(--inset-left));
    background: var(--bg);
  }
  .field {
    display: flex;
    align-items: center;
    gap: 12px;
    height: var(--control-lg);
    padding: 0 4px 0 16px;
    border-radius: var(--radius-md);
    background: var(--surface-2);
    color: var(--muted);
  }
  .field:focus-within { box-shadow: 0 0 0 2px var(--accent-soft); }
  .field input { flex: 1; min-width: 0; height: 100%; border: 0; background: none; color: var(--text); font: inherit; font-size: var(--text-md); outline: none; }
  .field input::-webkit-search-cancel-button { display: none; }
  .field input::placeholder { color: var(--muted); }
  .field:not(:has(.mib)) { padding-right: 16px; }

  .group { padding: 0 var(--gutter); margin-top: 16px; }
  .label { margin: 0; padding: 12px 0 4px; }
  .rows { display: flex; flex-direction: column; }
  .more { padding: 12px 0; color: var(--accent); font-size: var(--text-sm); font-weight: 600; }

  .recent { display: flex; align-items: center; margin-right: -12px; }
  .rq { flex: 1; min-width: 0; display: flex; align-items: center; gap: 16px; height: var(--row-1); color: var(--text); font-size: var(--text-md); text-align: left; }
  .rq :global(svg) { color: var(--muted); flex: none; }
  .rq span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

  .status { padding: 16px var(--gutter); margin: 0; font-size: var(--text-xs); color: var(--muted); line-height: 1.5; }
  .none { padding: 64px var(--gutter); text-align: center; }
  .none h3 { margin: 0; font-family: var(--font-display); font-size: 22px; font-weight: 600; }
  .none p { margin: 12px 0 0; font-size: var(--text-xs); color: var(--muted); }

  .note {
    display: flex;
    flex-direction: column;
    gap: 6px;
    width: 100%;
    margin: 8px 0;
    padding: 12px 14px 12px 16px;
    border-radius: var(--radius-md);
    background: var(--surface);
    box-shadow: inset 3px 0 0 var(--ink), 0 0 0 1px var(--border-soft);
    text-align: left;
    color: var(--text);
  }
  .quote {
    font-family: var(--font-display);
    font-size: 15px;
    line-height: 1.45;
    display: -webkit-box;
    -webkit-line-clamp: 3;
    line-clamp: 3;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }
  .ntext { font-size: var(--text-sm); color: var(--muted); }
  .src { font-size: var(--text-xs); color: var(--muted); }

  .hits { padding: 4px 0 8px; border-top: 1px solid var(--border-soft); }
  .hits:first-of-type { border-top: 0; }
  .hhead { display: flex; align-items: center; gap: 12px; width: 100%; min-height: 52px; text-align: left; color: var(--text); }
  .tiny { flex: none; width: 24px; }
  .htitle { flex: 1; min-width: 0; font-size: var(--text-sm); font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .hcount { flex: none; font-size: var(--text-xs); color: var(--muted); }
  .hit { display: flex; flex-direction: column; gap: 4px; width: 100%; min-height: var(--row-3); padding: 10px 0 10px 36px; text-align: left; color: var(--text); }
  .hit:active { background: var(--pressed); border-radius: var(--radius-sm); }
  .where { font-size: var(--text-xs); color: var(--muted); }
  .snip {
    font-family: var(--font-display);
    font-size: 15px;
    line-height: 1.45;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }
  mark { background: var(--accent-soft); color: inherit; font-weight: 600; border-radius: 3px; padding: 0 1px; }

  .cols { display: grid; grid-template-columns: 400px minmax(0, 1fr); gap: 16px; }
  .cols .right { border-left: 1px solid var(--border-soft); }
</style>
