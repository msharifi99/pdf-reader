<script lang="ts">
  // A book as a 72 dp list row (DESIGN.md §5.1 list view, §5.2 "BOOKS"): cover 36 × 54, title 16/500 + author 14
  // muted, the status on the right (and a 48 dp progress bar under it for started books). Tap / long-press.
  import type { Book } from '../../core/bindings';
  import { Icon } from '../../ui';
  import { isDone } from '../../library/format';
  import { longpress } from '../ui';
  import CoverTile from './CoverTile.svelte';
  import { tileState, ui } from './state.svelte';

  interface Props {
    book: Book;
    onopen: (b: Book) => void;
    onlong: (b: Book) => void;
    testid?: string;
  }
  let { book: b, onopen, onlong, testid = 'library-book' }: Props = $props();
  const st = $derived(tileState(b));
  const sel = $derived(ui.selecting && ui.selected.includes(b.id));
</script>

<button
  type="button"
  class="row"
  data-book-id={b.id}
  data-testid={testid}
  aria-label={[b.title, b.author, st.check ? 'finished' : st.meta].filter(Boolean).join(', ')}
  aria-pressed={ui.selecting ? sel : undefined}
  onclick={() => onopen(b)}
  use:longpress={{ onlongpress: () => onlong(b) }}
>
  <span class="mini"><CoverTile book={b} badges={false} selecting={ui.selecting} selected={sel} radius={4} /></span>
  <span class="text">
    <span class="title">{b.title}</span>
    <span class="author">{st.missing ? st.meta : b.author}</span>
  </span>
  <span class="right">
    {#if st.check}<Icon name="check" size={16} />
    {:else if st.badge === 'cloud'}<span class="st"><Icon name="cloud" size={16} />{st.meta}</span>
    {:else if st.badge === 'warning'}<Icon name="warning" size={16} />
    {:else if st.meta}<span class="st tabular">{st.meta}</span>{/if}
    {#if b.progress && !isDone(b) && !st.badge}<span class="bar"><span style:width="{Math.max(3, b.progress * 100)}%"></span></span>{/if}
  </span>
</button>

<style>
  .row {
    position: relative;
    display: flex;
    align-items: center;
    gap: 16px;
    width: 100%;
    height: var(--row-2);
    text-align: left;
    color: var(--text);
    -webkit-touch-callout: none;
    user-select: none;
    isolation: isolate;
  }
  .row::before {
    content: '';
    position: absolute;
    inset: 0 -8px;
    border-radius: var(--radius-sm);
    background: var(--pressed);
    opacity: 0;
    transition: opacity 120ms var(--ease-out);
    z-index: -1;
  }
  .row:active::before { opacity: 1; transition-duration: var(--dur-press); }
  .mini { flex: none; width: 36px; }
  .text { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
  .title { font-size: var(--text-md); font-weight: 500; line-height: 1.3; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .author { font-size: var(--text-sm); color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .right { flex: none; display: flex; flex-direction: column; align-items: flex-end; gap: 6px; font-size: var(--text-xs); color: var(--muted); }
  .st { display: inline-flex; align-items: center; gap: 4px; }
  .bar { width: 48px; height: 3px; border-radius: 2px; background: var(--track, var(--border)); overflow: hidden; }
  .bar span { display: block; height: 100%; background: var(--accent); }
</style>
