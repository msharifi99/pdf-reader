<script lang="ts">
  // Library-wide highlights (DESIGN.md §5.5, SPEC 99). Phone and tablet medium: large title + export, a live search
  // over quotes and notes, filter chips (All · Notes · four inks · Book), cards grouped by book, newest first.
  // Tablet expanded: master-detail, books with counts on the left ("All books" first), the cards on the right.
  // Tap opens the book at the passage; long-press: Edit note · Colour · Copy · Share · Delete (with Undo).
  import { onMount, untrack } from 'svelte';
  import type { AnnotationWithBook, Book } from '../../core/bindings';
  import { core } from '../../core/core';
  import { Button, TextField, toast } from '../../ui';
  import EmptyState from '../../ui/EmptyState.svelte';
  import { reportError } from '../../shell/errors.svelte';
  import BookCover from '../../library/BookCover.svelte';
  import { openLibraryBook } from '../../library/library.svelte';
  import { app } from '../../stores/app.svelte';
  import { formatQuote } from '../../annotations/markdown';
  import { asColor, COLOR_LABEL, highlightColors, whereLabel, type Ann, type HighlightColor } from '../../annotations/model';
  import { platform, wide, haptic } from '../../platform';
  import { nav, onReselect } from '../nav.svelte';
  import { ActionSheet, BottomSheet, Chip, ChipRow, IconButton } from '../ui';
  import type { MenuItem } from '../../ui/menu';
  import Field from '../settings/Field.svelte';
  import HighlightCard from './HighlightCard.svelte';
  import { day, group, markdown, type BookGroup, type Filter } from './model';
  import { share, copy } from './share';

  let rows = $state.raw<AnnotationWithBook[]>([]);
  let all = $state(0); // highlights and notes in the library, unfiltered
  let loaded = $state(false);
  let books = $state.raw<Map<string, Book>>(new Map());
  let q = $state('');
  let filter = $state<Filter>('all');
  let bookId = $state<string | null>(null);
  let scroller: HTMLElement | undefined = $state();

  const master = $derived(wide() && platform.window === 'expanded');
  const groups = $derived(group(rows, filter, bookId));
  const allGroups = $derived(group(rows)); // master list: every book with a match, whatever the chips say
  const shown = $derived(groups.reduce((n, g) => n + g.items.length, 0));

  // ---- loading: on first view, whenever the tab is shown again or a book closes, and as the query changes ----
  let seq = 0;
  async function load(text = q.trim()) {
    const mine = ++seq;
    try {
      const r = await core.listAllAnnotations(text || null);
      if (mine !== seq) return;
      rows = r;
      if (!text) all = r.filter((x) => x.annotation.type !== 'bookmark').length;
      loaded = true;
      const missing = [...new Set(r.map((x) => x.annotation.bookId))].filter((id) => !books.has(id));
      if (missing.length) {
        const got = await Promise.all(missing.map((id) => core.getBook(id).catch(() => null)));
        const m = new Map(books);
        for (const b of got) if (b) m.set(b.id, b);
        books = m;
      }
    } catch (err) {
      if (mine === seq) reportError(err, 'Couldn’t load your highlights.');
    }
  }
  $effect(() => {
    const text = q.trim();
    const t = setTimeout(() => void load(text), text ? 120 : 0);
    return () => clearTimeout(t);
  });
  $effect(() => {
    if (nav.tab === 'highlights' && app.view === 'library') untrack(() => void load());
  });
  onMount(() => {
    return onReselect('highlights', () => scroller?.scrollTo({ top: 0, behavior: 'smooth' }));
  });

  // ---- actions ----
  const bookOf = (a: Ann) => books.get(a.bookId);
  const cite = (a: Ann) => {
    const b = bookOf(a);
    return formatQuote(a.anchor.quote.exact, { title: b?.title ?? '', author: b?.author ?? '' }, whereLabel(a.anchor.locator));
  };

  async function open(a: Ann) {
    const b = bookOf(a) ?? (await core.getBook(a.bookId).catch(() => undefined));
    if (b) await openLibraryBook(b, { locator: a.anchor.locator });
  }

  let menuFor = $state<Ann | null>(null);
  const menuOpen = {
    get value() { return menuFor !== null; },
    set value(v: boolean) { if (!v) menuFor = null; },
  };
  function showMenu(a: Ann) {
    haptic('longPress');
    menuFor = a;
  }
  const menuItems = $derived.by((): MenuItem[] => {
    const a = menuFor;
    if (!a) return [];
    return [
      { id: 'note', label: a.note ? 'Edit note' : 'Add a note', icon: 'note' as const, onselect: () => editNote(a) },
      { type: 'label' as const, label: 'Colour' },
      ...highlightColors.map((c) => ({ id: `color-${c}`, label: COLOR_LABEL[c], checked: asColor(a.color) === c, onselect: () => void recolor(a, c) })),
      { type: 'separator' as const },
      { id: 'copy', label: 'Copy', icon: 'copy' as const, onselect: () => void copy(cite(a), 'Quote copied') },
      { id: 'share', label: 'Share', icon: 'share' as const, onselect: () => void share({ text: cite(a), title: bookOf(a)?.title }) },
      { type: 'separator' as const },
      { id: 'delete', label: 'Delete', icon: 'trash' as const, danger: true, onselect: () => void remove(a) },
    ];
  });

  async function recolor(a: Ann, color: HighlightColor) {
    try {
      await core.updateAnnotation(a.id, { color });
      await load();
    } catch (err) {
      reportError(err, 'Couldn’t change the colour.');
    }
  }

  async function remove(a: Ann) {
    rows = rows.filter((r) => r.annotation.id !== a.id);
    all = Math.max(0, all - 1);
    try {
      await core.deleteAnnotation(a.id);
      toast('Highlight deleted', {
        action: {
          label: 'Undo',
          run: () => void core.restoreAnnotation(a.id).then(() => ((all += 1), load()), (err) => reportError(err, 'Couldn’t bring it back.')),
        },
      });
    } catch (err) {
      reportError(err, 'Couldn’t delete that highlight.');
      void load();
    }
  }

  let editing = $state<{ ann: Ann; text: string } | null>(null);
  let noteOpen = $state(false);
  function editNote(a: Ann) {
    editing = { ann: a, text: a.note ?? '' };
    noteOpen = true;
  }
  async function saveNote() {
    const e = editing;
    noteOpen = false;
    if (!e || e.text.trim() === (e.ann.note ?? '').trim()) return;
    try {
      await core.updateAnnotation(e.ann.id, { note: e.text.trim() }); // '' clears it
      await load();
    } catch (err) {
      reportError(err, 'Couldn’t save the note.');
    }
  }

  async function exportMd(list: BookGroup[]) {
    if (!list.length) return void toast('No highlights to export yet.');
    const formats = new Map([...books.values()].map((b) => [b.id, b.format as string]));
    const one = list.length === 1 ? list[0]! : null;
    await share({ text: markdown(list, formats), filename: one ? `${one.title} - highlights.md` : 'Quire highlights.md', mime: 'text/markdown', title: one ? one.title : 'Quire highlights' });
  }

  let bookPicker = $state(false);
  const bookLabel = $derived(bookId ? (allGroups.find((g) => g.bookId === bookId)?.title ?? 'Book') : 'Book');
  const chips: { id: Filter; label: string }[] = [
    { id: 'all', label: 'All' },
    { id: 'notes', label: 'Notes' },
    ...highlightColors.map((c) => ({ id: c, label: `${COLOR_LABEL[c]} highlights` })),
  ];
  const n = (k: number, one: string) => `${k} ${k === 1 ? one : `${one}s`}`;
</script>

{#snippet search()}
  <Field
    label="Search highlights and notes"
    hideLabel
    icon="search"
    type="search"
    placeholder={all ? `Search ${all === 1 ? '1 highlight' : `${all.toLocaleString()} highlights`} and notes` : 'Search highlights and notes'}
    enterkeyhint="search"
    autocomplete="off"
    clearable
    bind:value={q}
    testid="highlights-search"
  />
{/snippet}

{#snippet filters(withBook: boolean)}
  <ChipRow label="Filter highlights">
    {#each chips as c (c.id)}
      {#if c.id === 'all' || c.id === 'notes'}
        <Chip label={c.label} icon={c.id === 'notes' ? 'note' : undefined} selected={filter === c.id} onclick={() => (filter = c.id)} testid="filter-{c.id}" />
      {:else}
        <Chip label={c.label} hideLabel dot="var(--ink-{c.id})" selected={filter === c.id} onclick={() => (filter = filter === c.id ? 'all' : c.id)} testid="filter-{c.id}" />
      {/if}
    {/each}
    {#if withBook}
      <Chip label="{bookLabel} ⌄" selected={!!bookId} onclick={() => (bookPicker = true)} testid="filter-book" />
    {/if}
  </ChipRow>
{/snippet}

{#snippet cards(list: BookGroup[], headers: boolean)}
  {#each list as g (g.bookId)}
    {@const b = books.get(g.bookId)}
    {#if headers}
      <div class="book" data-testid="highlights-book">
        <div class="cover"><BookCover title={g.title} author={g.author} src={b?.coverUrl} bare /></div>
        <div class="bt">
          <b>{g.title}</b>
          <span>{n(g.highlights, 'highlight')}{g.notes ? ` · ${n(g.notes, 'note')}` : ''} · {day(g.latest)}</span>
        </div>
      </div>
    {/if}
    <ul class="cards">
      {#each g.items as a (a.id)}
        <li><HighlightCard ann={a} query={q} onopen={() => open(a)} onmenu={() => showMenu(a)} /></li>
      {/each}
    </ul>
  {/each}
{/snippet}

{#snippet empty()}
  {#if loaded && !groups.length}
    <div class="empty">
      {#if q.trim() || filter !== 'all' || bookId}
        <EmptyState icon="search" title="Nothing matches" description="Try fewer words, or another filter." />
      {:else}
        <EmptyState icon="highlight" title="No highlights yet" description="Long-press any word to start one." />
      {/if}
    </div>
  {/if}
{/snippet}

{#if master}
  <div class="md" data-testid="mobile-highlights">
    <nav class="master" aria-label="Books with highlights">
      <h1>Highlights</h1>
      <button class="bk" class:on={!bookId} onclick={() => (bookId = null)} data-testid="highlights-all-books">
        <span class="bt"><b>All books</b><span>{n(all, 'highlight')}</span></span>
      </button>
      {#each allGroups as g (g.bookId)}
        {@const b = books.get(g.bookId)}
        <button class="bk" class:on={bookId === g.bookId} onclick={() => (bookId = g.bookId)} data-testid="highlights-master-book">
          <span class="cover"><BookCover title={g.title} author={g.author} src={b?.coverUrl} bare /></span>
          <span class="bt"><b>{g.title}</b><span>{n(g.highlights, 'highlight')}{g.notes ? ` · ${n(g.notes, 'note')}` : ''}</span></span>
        </button>
      {/each}
    </nav>
    <section class="detail" bind:this={scroller}>
      <header class="dh">
        <h2>{bookId ? bookLabel : 'All books'}</h2>
        <Button variant="secondary" icon="export" onclick={() => exportMd(groups)} data-testid="highlights-export">Export</Button>
      </header>
      <div class="pad">{@render search()}</div>
      {@render filters(false)}
      <div class="list">
        {@render cards(groups, !bookId)}
        {@render empty()}
      </div>
    </section>
  </div>
{:else}
  <section class="screen" class:centred={wide()} bind:this={scroller} data-testid="mobile-highlights">
    <div class="col">
      <header class="head">
        <h1>Highlights</h1>
        <IconButton icon="export" label="Export all highlights" onclick={() => exportMd(allGroups)} data-testid="highlights-export" />
      </header>
      <div class="pad">{@render search()}</div>
      {@render filters(true)}
      <div class="list">
        {@render cards(groups, true)}
        {@render empty()}
      </div>
      {#if loaded && shown}<p class="count tabular">{n(shown, 'highlight')}</p>{/if}
    </div>
  </section>
{/if}

<ActionSheet bind:open={menuOpen.value} title={menuFor ? bookOf(menuFor)?.title : undefined} items={menuItems} testid="highlight-menu" />

<ActionSheet
  bind:open={bookPicker}
  title="Show highlights from"
  testid="book-picker"
  items={[
    { id: 'all', label: 'All books', checked: !bookId, onselect: () => (bookId = null) },
    { type: 'separator' },
    ...allGroups.map((g) => ({ id: g.bookId, label: g.title, checked: bookId === g.bookId, onselect: () => (bookId = g.bookId) })),
  ]}
/>

<BottomSheet bind:open={noteOpen} title={editing?.ann.note ? 'Edit note' : 'Add a note'} testid="note-sheet">
  {#if editing}
    <div class="note-edit">
      <q>{editing.ann.anchor.quote.exact.replace(/\s+/g, ' ').trim()}</q>
      <TextField label="Note" hideLabel multiline bind:value={editing.text} placeholder="Write a note…" autofocus data-testid="note-text" />
      <div class="note-actions">
        <Button variant="subtle" onclick={() => (noteOpen = false)}>Cancel</Button>
        <Button variant="primary" onclick={saveNote} data-testid="note-save">Save</Button>
      </div>
    </div>
  {/if}
</BottomSheet>

<style>
  .screen { height: 100%; overflow-y: auto; overscroll-behavior: contain; padding-top: var(--inset-top); padding-bottom: calc(var(--content-bottom, 0px) + var(--space-6)); }
  .centred .col { max-width: 720px; margin: 0 auto; }
  .head { display: flex; align-items: center; height: 64px; padding: 0 calc(4px + var(--inset-right)) 0 calc(var(--gutter) + var(--inset-left)); }
  h1 { flex: 1; margin: 0; font-size: var(--text-2xl); font-weight: 600; line-height: 1.2; letter-spacing: -0.01em; }
  .pad { padding: 0 var(--gutter) var(--space-1); }
  .list { padding: 0 var(--gutter); }
  .book { display: flex; align-items: center; gap: 12px; padding: 20px 0 8px; }
  .book .cover { width: 32px; flex: none; }
  .bt { min-width: 0; display: flex; flex-direction: column; gap: 2px; text-align: left; }
  .bt b { font-size: var(--text-md); font-weight: 600; line-height: 1.3; overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-line-clamp: 2; line-clamp: 2; -webkit-box-orient: vertical; }
  .bt span { font-size: var(--text-xs); color: var(--muted); }
  .cards { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
  .book + .cards { padding-top: 0; }
  .empty { padding: var(--space-12) 0; }
  .count { margin: var(--space-6) 0 0; text-align: center; font-size: var(--text-xs); color: var(--faint); }

  .md { height: 100%; display: flex; }
  .master { flex: none; width: 320px; height: 100%; overflow-y: auto; padding: calc(var(--inset-top) + var(--space-4)) var(--space-3) var(--space-6); border-right: 1px solid var(--border-soft); }
  .master h1 { padding: var(--space-2) var(--space-3) var(--space-4); font-size: var(--text-xl); }
  .bk { position: relative; display: flex; align-items: center; gap: 12px; width: 100%; min-height: 56px; padding: 8px 12px; border-radius: var(--radius-sm); color: var(--text); }
  .bk:active { background: var(--pressed); }
  .bk.on { background: var(--selected); }
  .bk.on::before { content: ''; position: absolute; left: 2px; top: 50%; height: 20px; margin-top: -10px; width: 3px; border-radius: 2px; background: var(--accent); }
  .bk .cover { width: 28px; flex: none; }
  .detail { flex: 1; min-width: 0; height: 100%; overflow-y: auto; overscroll-behavior: contain; padding: calc(var(--inset-top) + 20px) 0 calc(var(--space-10) + var(--inset-bottom)); }
  .detail > * { max-width: 784px; }
  .dh { display: flex; align-items: center; gap: var(--space-4); padding: 0 var(--gutter) var(--space-4); }
  h2 { flex: 1; min-width: 0; margin: 0; font-size: var(--text-xl); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

  .note-edit { display: flex; flex-direction: column; gap: var(--space-3); padding: 0 var(--gutter) var(--space-4); }
  .note-edit q { font-family: var(--font-serif); font-size: var(--text-sm); line-height: 1.5; color: var(--muted); quotes: none; display: -webkit-box; -webkit-line-clamp: 3; line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
  .note-edit :global(textarea) { font-size: var(--text-md); min-height: 120px; }
  .note-actions { display: flex; justify-content: flex-end; gap: var(--space-2); }
</style>
