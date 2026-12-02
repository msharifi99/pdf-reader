<script lang="ts">
  // One highlight (DESIGN.md §5.5): --surface card, radius 12, a 3 dp ink bar at the left, the quote in Literata
  // 15.5/1.5, the note (14/1.45 with a note icon), meta "p. 207 · 9:12 pm". Tap opens the book there; long-press
  // (or right-click) opens its menu.
  import Icon from '../../ui/Icon.svelte';
  import { asColor, whereLabel, type Ann } from '../../annotations/model';
  import { longpress } from '../ui';
  import { when } from './model';

  let { ann, query = '', onopen, onmenu }: { ann: Ann; query?: string; onopen: () => void; onmenu: () => void } = $props();

  /** bold runs for each searched word */
  function marks(text: string): { t: string; m: boolean }[] {
    const words = query.trim().split(/\s+/).filter(Boolean).map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    if (!words.length) return [{ t: text, m: false }];
    const re = new RegExp(`(${words.join('|')})`, 'gi');
    return text.split(re).filter(Boolean).map((t) => ({ t, m: words.some((w) => new RegExp(`^${w}$`, 'i').test(t)) }));
  }
  const quote = $derived(ann.anchor.quote.exact.replace(/\s+/g, ' ').trim() || '…');
</script>

<button
  class="card"
  style:--c="var(--ink-{asColor(ann.color)})"
  onclick={onopen}
  use:longpress={{ onlongpress: onmenu }}
  data-testid="highlight-card"
  data-id={ann.id}
  aria-label="{quote}{ann.note ? `. Note: ${ann.note}` : ''}. Long-press for options."
>
  <q>{#each marks(quote) as p, i (i)}{#if p.m}<mark>{p.t}</mark>{:else}{p.t}{/if}{/each}</q>
  {#if ann.note}
    <span class="note"><Icon name="note" size={16} /><span>{#each marks(ann.note) as p, i (i)}{#if p.m}<mark>{p.t}</mark>{:else}{p.t}{/if}{/each}</span></span>
  {/if}
  <span class="meta tabular">{whereLabel(ann.anchor.locator)} · {when(ann.createdAt)}</span>
</button>

<style>
  .card {
    position: relative;
    display: flex;
    flex-direction: column;
    width: 100%;
    padding: 12px 14px 12px 16px;
    border-radius: var(--radius-md);
    background: var(--surface);
    border: 1px solid var(--border-soft);
    text-align: left;
    color: var(--text);
    -webkit-touch-callout: none;
    user-select: none;
    transition: scale var(--dur-press) var(--ease-out), background-color var(--dur-press) var(--ease-out);
  }
  .card:active { scale: 0.99; background: color-mix(in oklab, var(--surface), var(--text) 4%); }
  .card::before { content: ''; position: absolute; left: -1px; top: 12px; bottom: 12px; width: 3px; border-radius: 0 2px 2px 0; background: var(--c); }
  q { display: block; font-family: var(--font-serif); font-size: 15.5px; line-height: 1.5; quotes: none; }
  .note { display: flex; gap: 8px; margin-top: 8px; font-size: var(--text-sm); line-height: 1.45; white-space: pre-wrap; }
  .note :global(svg) { flex: none; margin-top: 2px; color: var(--muted); }
  .meta { margin-top: 8px; font-size: var(--text-xs); color: var(--muted); }
  mark { background: none; color: inherit; font-weight: 600; text-decoration: underline; text-decoration-color: var(--accent); text-underline-offset: 3px; }
  @media (forced-colors: active) { .card::before { forced-color-adjust: none; background: CanvasText; } }
</style>
