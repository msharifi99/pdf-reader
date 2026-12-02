<script lang="ts">
  // Continue reading (DESIGN.md §5.1): phone — a snapping carousel of 324 dp cards, the next one peeking; the whole card
  // opens the book, long-press opens its sheet. Tablet — the desktop layout: 3 tiles in a row (2 in portrait).
  import type { Book } from '../../core/bindings';
  import { longpress } from '../ui';
  import { formatLeft, minutesLeft, percent } from '../../library/format';
  import { lib } from '../../library/library.svelte';
  import CoverTile from './CoverTile.svelte';

  interface Props {
    books: Book[];
    tablet: boolean;
    onopen: (b: Book) => void;
    onlong: (b: Book) => void;
  }
  let { books, tablet, onopen, onlong }: Props = $props();
</script>

<section class="continue" class:tablet aria-labelledby="continue-h">
  <h2 id="continue-h" class="m-caps label">Continue reading</h2>
  <div class="row" data-testid="continue-reading">
    {#each books as b (b.id)}
      {@const left = formatLeft(minutesLeft(b, lib.speed))}
      <button
        type="button"
        class="card"
        data-book-id={b.id}
        aria-label="Resume {b.title}{b.author ? `, ${b.author}` : ''}, {percent(b.progress)} read{left ? `, ${left}` : ''}"
        onclick={() => onopen(b)}
        use:longpress={{ onlongpress: () => onlong(b) }}
      >
        <span class="art"><CoverTile book={b} radius={tablet ? 8 : 6} format={false} hairline={false} /></span>
        <span class="info">
          <span class="title">{b.title}</span>
          {#if b.author}<span class="author">{b.author}</span>{/if}
          <span class="progress">
            <span class="bar"><span style:width="{Math.max(2, (b.progress ?? 0) * 100)}%"></span></span>
            <span class="pct tabular">{percent(b.progress)}</span>
          </span>
          <span class="left tabular">{left ?? (b.available ? 'Pick up where you left off' : 'Not on this device')}</span>
        </span>
      </button>
    {/each}
  </div>
</section>

<style>
  .continue { padding-top: 8px; }
  .label { padding: 8px var(--gutter) 16px; }
  .row {
    display: flex;
    gap: 16px;
    overflow-x: auto;
    scroll-snap-type: x mandatory;
    scroll-padding: 0 var(--gutter);
    padding: 0 var(--gutter) 8px;
    scrollbar-width: none;
    overscroll-behavior-x: contain;
  }
  .row::-webkit-scrollbar { display: none; }
  .card {
    flex: none;
    width: 324px;
    display: flex;
    gap: 16px;
    align-items: stretch;
    text-align: left;
    color: var(--text);
    scroll-snap-align: start;
    -webkit-touch-callout: none;
    user-select: none;
    transition: scale 120ms var(--ease-out);
  }
  .card:active { scale: 0.98; transition-duration: var(--dur-press); }
  .art { flex: none; width: 92px; }
  .info { flex: 1; min-width: 0; display: flex; flex-direction: column; padding: 4px 0 2px; }
  .title {
    font-family: var(--font-display);
    font-size: 19px;
    font-weight: 600;
    line-height: 1.2;
    letter-spacing: -0.005em;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }
  .author { margin-top: 4px; font-size: var(--text-sm); color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .progress { display: flex; align-items: center; gap: 10px; margin-top: auto; }
  .bar { flex: 1; height: 3px; border-radius: 2px; background: var(--track, var(--border)); overflow: hidden; }
  .bar span { display: block; height: 100%; background: var(--accent); border-radius: 0 2px 2px 0; }
  .pct { font-size: var(--text-xs); color: var(--muted); }
  .left { margin-top: 8px; font-size: var(--text-xs); color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }

  /* tablet: no carousel; 3 in a row (2 in portrait), desktop proportions */
  .tablet .label { padding: 8px var(--gutter) 16px; }
  .tablet .row { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 24px; overflow: visible; padding-bottom: 0; }
  :global(:root[data-window='medium']) .tablet .row { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  :global(:root[data-window='medium']) .tablet .card:nth-child(n + 3) { display: none; }
  .tablet .card { width: auto; gap: 18px; }
  .tablet .art { width: 100px; }
  .tablet .info { padding: 10px 0 6px; }
  .tablet .title { font-size: 19px; }
</style>
