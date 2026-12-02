<script lang="ts">
  // CoverTile (DESIGN.md §4): the desktop BookCover at mobile radii, with the format badge (top-left), the progress
  // hairline, the state badge (top-right: cloud, download ring, dashed ring when queued, warning) and, in selection
  // mode, the check circle. Size it with the parent's width.
  import type { Book } from '../../core/bindings';
  import { Icon, ProgressRing } from '../../ui';
  import BookCover from '../../library/BookCover.svelte';
  import { FORMAT_LABEL, isDone } from '../../library/format';
  import { tileState } from './state.svelte';

  interface Props {
    book: Book;
    /** format badge + state badge (off for tiny list covers) */
    badges?: boolean;
    /** selection mode: show the check circle */
    selecting?: boolean;
    selected?: boolean;
    radius?: number;
    /** the format badge (off where the card says what it is: Continue reading) */
    format?: boolean;
    /** the progress hairline on the cover's bottom edge */
    hairline?: boolean;
  }
  let { book, badges = true, selecting = false, selected = false, radius = 8, format = true, hairline = true }: Props = $props();
  const st = $derived(tileState(book));
</script>

<span class="tile" class:missing={st.missing} style:--r="{radius}px">
  <BookCover title={book.title} author={book.author} src={book.coverUrl} progress={isDone(book) || !hairline ? null : book.progress} bare={!badges} />
  {#if badges}
    {#if format}<span class="fmt" aria-hidden="true">{FORMAT_LABEL[book.format]}</span>{/if}
    {#if !selecting && st.badge}
      <span class="state" class:warn={st.badge === 'warning'} aria-hidden="true" data-badge={st.badge}>
        {#if st.badge === 'cloud'}<Icon name="cloud" size={16} />
        {:else if st.badge === 'warning'}<Icon name="warning" size={16} />
        {:else if st.badge === 'queued'}<span class="dashed"></span>
        {:else}<ProgressRing value={Math.max(0.04, st.ring)} size={18} stroke={2.5} />{/if}
      </span>
    {/if}
  {/if}
  {#if selecting}
    <span class="sel" class:on={selected} aria-hidden="true">{#if selected}<Icon name="check" size={16} />{/if}</span>
  {/if}
</span>

<style>
  .tile { position: relative; display: block; width: 100%; }
  .tile :global(.cover) { border-radius: var(--r); }
  .missing :global(.cover img), .missing :global(.cover .gen) { opacity: 0.35; filter: grayscale(1); }
  .fmt {
    position: absolute;
    top: 6px;
    left: 6px;
    padding: 2px 5px;
    border-radius: var(--radius-xs);
    background: rgb(18 18 22 / 0.94);
    box-shadow: 0 0 0 1px rgb(255 255 255 / 0.22);
    color: #fff;
    font-size: 9.5px;
    font-weight: 600;
    letter-spacing: 0.06em;
    line-height: 1.3;
  }
  .state, .sel {
    position: absolute;
    top: 6px;
    right: 6px;
    display: grid;
    place-items: center;
    width: 26px;
    height: 26px;
    border-radius: 50%;
    background: color-mix(in oklab, var(--bg) 88%, transparent);
    color: var(--text);
    box-shadow: var(--shadow-2);
  }
  .state.warn { color: var(--text); }
  .state :global(.ring) { color: var(--accent); }
  .dashed { width: 16px; height: 16px; border-radius: 50%; border: 2px dashed var(--muted); }
  .sel {
    width: 24px;
    height: 24px;
    background: var(--chrome-bg-over, color-mix(in oklab, var(--bg) 88%, transparent));
    box-shadow: inset 0 0 0 2px color-mix(in oklab, var(--text) 70%, transparent), var(--shadow-2);
  }
  .sel.on { background: var(--accent); color: var(--on-accent); box-shadow: var(--shadow-2); }
</style>
