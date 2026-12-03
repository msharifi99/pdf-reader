<script lang="ts">
  // In-book search results (DESIGN.md §5.4.11): "23 results", grouped by chapter, 3-line rows with the page and a
  // 2-line Literata snippet, the match in 600 on --accent-soft. Shared by the phone sheet and the tablet panel.
  import { Spinner } from '../../ui';
  import { chapterIndexAt } from '../../reader/progress';
  import type { ReaderCtx } from './state.svelte';
  import { lead, tail } from './snippet';

  let { r, onpick }: { r: ReaderCtx; onpick?: (i: number) => void } = $props();
  const s = $derived(r.session);
  const f = $derived(r.find);
  const MAX = 500;
  const groups = $derived.by(() => {
    const out: { title: string; rows: number[] }[] = [];
    f.hits.slice(0, MAX).forEach((h, i) => {
      const ci = chapterIndexAt(s.flat, h.locator, r.pageCount);
      const title = h.section ?? (ci >= 0 ? s.flat[ci]!.entry.title : '');
      const last = out[out.length - 1];
      if (last && last.title === title) last.rows.push(i);
      else out.push({ title, rows: [i] });
    });
    return out;
  });
  const searchable = $derived(!!s.handle?.capabilities.search && s.handle?.hasText !== false);
</script>

<div class="results" data-testid="search-results">
  {#if !searchable}
    <p class="note">This PDF has no text to search.</p>
  {:else if f.query.trim()}
    <p class="count" aria-live="polite" data-testid="search-count">
      {#if f.searching}<Spinner size={12} />{/if}
      {f.hits.length ? `${f.hits.length}${f.hits.length >= 2000 ? '+' : ''} result${f.hits.length === 1 ? '' : 's'}` : f.searching ? 'Searching…' : 'No results'}
    </p>
    {#each groups as g, gi (gi)}
      {#if g.title}<h3>{g.title}</h3>{/if}
      <ul>
        {#each g.rows as i (i)}
          {@const h = f.hits[i]!}
          <li>
            <button class="hit" class:current={i === f.index} aria-current={i === f.index} onclick={() => onpick?.(i)} data-testid="search-hit">
              <span class="where">{r.placeLabel(h.locator)}</span>
              <span class="snip">{lead(h.excerpt.before)}<mark>{h.excerpt.match}</mark>{tail(h.excerpt.after)}</span>
            </button>
          </li>
        {/each}
      </ul>
    {/each}
    {#if f.hits.length > MAX}<p class="note">{f.hits.length - MAX} more — refine the search to see them</p>{/if}
  {/if}
</div>

<style>
  .results { padding-bottom: 16px; }
  .count {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 0;
    padding: 8px var(--gutter);
    font-size: var(--text-xs);
    color: var(--muted);
  }
  h3 {
    margin: 12px 0 2px;
    padding: 0 var(--gutter);
    font-size: var(--text-2xs);
    font-weight: 600;
    letter-spacing: var(--tracking-caps, 0.06em);
    text-transform: uppercase;
    color: var(--muted);
  }
  ul { list-style: none; margin: 0; padding: 0; }
  .hit {
    /* text on the gutter like the headings; the press shape reaches 8 past it (§4) */
    width: calc(100% - 2 * (var(--gutter) - 8px));
    margin: 0 calc(var(--gutter) - 8px);
    min-height: var(--row-3, 88px);
    display: grid;
    align-content: center;
    gap: 4px;
    padding: 8px;
    text-align: left;
    border-radius: var(--radius-sm);
  }
  .hit:active { background: var(--pressed); }
  .hit.current { background: var(--selected); }
  .where { font-size: var(--text-xs); color: var(--muted); font-variant-numeric: tabular-nums; }
  .snip {
    font-family: var(--font-serif, 'Literata Variable', serif);
    font-size: 15px;
    line-height: 1.45;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }
  mark { background: var(--accent-soft); color: inherit; font-weight: 600; border-radius: 2px; }
  .note { padding: 24px var(--gutter); color: var(--muted); text-align: center; margin: 0; }
</style>
