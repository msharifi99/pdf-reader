<script lang="ts">
  // The library as a cover grid or a list (DESIGN.md §5.1), virtualised against the screen's scroller: only the rows
  // near the viewport exist, so 1,000+ books scroll at 60 fps and covers load lazily as they appear.
  // Phone: 3 columns portrait (auto-fill 112 in landscape), gaps 14 × 20. Tablet: auto-fill 150, gaps 24 × 28.
  import { onMount } from 'svelte';
  import type { Book } from '../../core/bindings';
  import { Icon } from '../../ui';
  import { platform } from '../../platform';
  import { longpress } from '../ui';
    import BookRow from './BookRow.svelte';
  import CoverTile from './CoverTile.svelte';
  import { tileState, ui } from './state.svelte';

  interface Props {
    books: Book[];
    view: 'grid' | 'list';
    scroller: HTMLElement;
    onopen: (b: Book) => void;
    onlong: (b: Book) => void;
  }
  let { books, view, scroller, onopen, onlong }: Props = $props();

  const tablet = $derived(platform.form === 'tablet' && platform.window !== 'compact');
  const COL_GAP = $derived(tablet ? 24 : 14);
  const ROW_GAP = $derived(tablet ? 28 : 20);
  const CAPTION = $derived(tablet ? 50 : 46); // 8 + title line + meta line
  const LIST_ROW = 72;

  let el: HTMLElement | undefined = $state();
  let width = $state(380);
  let scrollTop = $state(0);
  let viewH = $state(900);
  let top = $state(0);

  const cols = $derived.by(() => {
    if (view === 'list') return 1;
    if (!tablet && platform.orientation === 'portrait') return 3;
    const min = tablet ? 150 : 112;
    return Math.max(2, Math.floor((width + COL_GAP) / (min + COL_GAP)));
  });
  const cardW = $derived(view === 'list' ? width : (width - COL_GAP * (cols - 1)) / cols);
  const rowH = $derived(view === 'list' ? LIST_ROW : Math.round(cardW * 1.5 + CAPTION + ROW_GAP));
  const rows = $derived(Math.ceil(books.length / cols));
  const height = $derived(view === 'list' ? rows * rowH : Math.max(0, rows * rowH - ROW_GAP));
  const range = $derived.by(() => {
    const from = Math.max(0, Math.floor((scrollTop - top) / rowH) - 2);
    const to = Math.min(rows, Math.ceil((scrollTop - top + viewH) / rowH) + 2);
    return { from: from * cols, to: Math.min(books.length, to * cols) };
  });
  const shown = $derived(books.slice(range.from, range.to));

  function measure() {
    if (!el) return;
    top = el.getBoundingClientRect().top - scroller.getBoundingClientRect().top + scroller.scrollTop;
    scrollTop = scroller.scrollTop;
    viewH = scroller.clientHeight;
  }
  onMount(() => {
    let raf = 0;
    const onScroll = () => {
      if (raf) return;
      raf = requestAnimationFrame(() => {
        raf = 0;
        scrollTop = scroller.scrollTop;
      });
    };
    scroller.addEventListener('scroll', onScroll, { passive: true });
    const ro = new ResizeObserver(() => measure());
    ro.observe(scroller);
    for (const c of scroller.children) ro.observe(c);
    measure();
    return () => {
      cancelAnimationFrame(raf);
      scroller.removeEventListener('scroll', onScroll);
      ro.disconnect();
    };
  });
  // anything above (continue reading, chips) changing size moves the grid
  $effect(() => {
    void books.length;
    void view;
    void width;
    queueMicrotask(measure);
  });

  const pos = (i: number) =>
    view === 'list'
      ? `transform:translateY(${i * rowH}px)`
      : `transform:translate(${(i % cols) * (cardW + COL_GAP)}px, ${Math.floor(i / cols) * rowH}px);width:${cardW}px`;

</script>

<div bind:this={el} bind:clientWidth={width} class="grid {view}" class:tablet style:height="{height}px" role="list" aria-label="Books" data-testid="book-grid" data-view={view} data-cols={cols}>
  {#each shown as b, j (b.id)}
    {@const i = range.from + j}
    {@const st = tileState(b)}
    {@const sel = ui.selecting && ui.selected.includes(b.id)}
    <div class="item" role="listitem" style={pos(i)}>
      {#if view === 'list'}
        <BookRow book={b} {onopen} {onlong} />
      {:else}
        <button
          type="button"
          class="book"
          data-book-id={b.id}
          data-testid="library-book"
          aria-label={[b.title, b.author, st.check ? 'finished' : st.meta].filter(Boolean).join(', ')}
          aria-pressed={ui.selecting ? sel : undefined}
          onclick={() => onopen(b)}
          use:longpress={{ onlongpress: () => onlong(b) }}
        >
          <CoverTile book={b} selecting={ui.selecting} selected={sel} radius={tablet ? 8 : 6} />
          <span class="title">{b.title}</span>
          <span class="meta">
            <span class="author">{st.missing ? st.meta : b.author}</span>
            {#if !st.missing}
              {#if st.check}<Icon name="check" size={14} class="done" />{:else if st.meta}<span class="st tabular">{st.meta}</span>{/if}
            {/if}
          </span>
        </button>
      {/if}
    </div>
  {/each}
</div>

<style>
  .grid { position: relative; contain: layout; }
  .item { position: absolute; top: 0; left: 0; will-change: auto; }
  .list .item { right: 0; height: 72px; }
  .book {
    display: flex;
    flex-direction: column;
    width: 100%;
    min-width: 0;
    text-align: left;
    color: var(--text);
    -webkit-touch-callout: none;
    user-select: none;
    transition: scale 120ms var(--ease-out);
  }
  .book:active { scale: 0.97; transition-duration: var(--dur-press); }
  .title {
    width: 100%;
    min-width: 0;
    max-width: 100%;
    margin-top: 8px;
    font-size: 13px;
    font-weight: 500;
    line-height: 18px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .tablet .title { font-size: 14px; line-height: 20px; }
  .meta { width: 100%; min-width: 0; overflow: hidden; display: flex; align-items: center; gap: 8px; margin-top: 2px; font-size: var(--text-xs); line-height: 16px; color: var(--muted); }
  .meta .author { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .st { flex: none; display: inline-flex; align-items: center; gap: 4px; }
  .book :global(.done) { flex: none; color: var(--muted); }

</style>
