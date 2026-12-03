<script lang="ts">
  // Contents rows for touch (DESIGN.md §5.4.14, mockup phone-contents): 52 dp top-level rows, 44 dp nested ones
  // (+20 indent a level, 3 at most). Nested rows show only under the current chapter and under a chapter whose chevron
  // was tapped. The current chapter is filled, with an accent pill and "You're here"; the list opens with it at 40 %.
  import { onMount, tick } from 'svelte';
  import Icon from '../../ui/Icon.svelte';
  import { chapterIndexAt, type FlatToc } from '../../reader/progress';
  import type { ReaderCtx } from './state.svelte';

  let { r, onpick }: { r: ReaderCtx; onpick?: () => void } = $props();
  const s = $derived(r.session);
  const flat = $derived(s.flat);
  const current = $derived.by(() => {
    const l = s.location;
    if (!l) return -1;
    const i = l.progress.chapter?.index;
    return i !== undefined && i >= 0 && i < flat.length ? i : chapterIndexAt(flat, l.locator, r.pageCount);
  });
  const hasKids = (t: FlatToc) => flat[t.index + 1]?.parent === t.index;
  let opened = $state(new Set<number>());
  /** the current chapter and its ancestors are always open */
  const onPath = $derived.by(() => {
    const set = new Set<number>();
    for (let p = current; p >= 0; p = flat[p]!.parent) set.add(p);
    return set;
  });
  const visible = $derived(flat.filter((t) => {
    for (let p = t.parent; p >= 0; p = flat[p]!.parent) if (!onPath.has(p) && !opened.has(p)) return false;
    return true;
  }));
  const pageOf = (t: FlatToc) => (t.entry.locator.kind === 'fixed' ? (s.handle?.pageLabels?.[t.entry.locator.page] ?? String(t.entry.locator.page + 1)) : '');

  function toggle(t: FlatToc) {
    const o = new Set(opened);
    if (o.has(t.index)) o.delete(t.index);
    else o.add(t.index);
    opened = o;
  }
  function pick(t: FlatToc) {
    onpick?.();
    void s.jump(t.entry.locator);
  }

  let list: HTMLElement | undefined = $state();
  onMount(() => {
    void tick().then(() => {
      const row = list?.querySelector<HTMLElement>('[aria-current="true"]');
      let box = list?.parentElement ?? null;
      while (box && !(box.scrollHeight > box.clientHeight && /(auto|scroll)/.test(getComputedStyle(box).overflowY))) box = box.parentElement;
      if (row && box) box.scrollTop = Math.max(0, row.offsetTop - box.clientHeight * 0.4);
    });
  });
</script>

{#if !flat.length}
  <p class="empty">This book has no table of contents.</p>
{:else}
  <ul bind:this={list} class="toc" data-testid="toc-list">
    {#each visible as t (t.index)}
      {@const here = t.index === current}
      <li class="row" class:top={t.depth === 0} class:here style:--depth={Math.min(3, t.depth)} aria-current={here}>
        <button class="pick" onclick={() => pick(t)} data-testid="toc-row">
          <span class="name">{t.entry.title}</span>
          {#if here}<span class="here-label">You’re here</span>{/if}
          <span class="pg">{pageOf(t)}</span>
        </button>
        {#if hasKids(t) && !onPath.has(t.index)}
          <button class="chev" class:open={opened.has(t.index)} aria-label="{opened.has(t.index) ? 'Hide' : 'Show'} sections of {t.entry.title}" onclick={() => toggle(t)}>
            <Icon name="chevron-down" size={20} />
          </button>
        {/if}
      </li>
    {/each}
  </ul>
{/if}

<style>
  .toc { list-style: none; margin: 0; padding: 8px 0; }
  /* row text on the gutter (like the sheet's title and tabs); the press shape reaches 8 past it (§4) */
  .row { position: relative; display: flex; align-items: center; margin: 0 calc(var(--gutter) - 8px); border-radius: var(--radius-sm); }
  .pick {
    flex: 1;
    min-width: 0;
    min-height: var(--touch);
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 0 8px 0 calc(8px + var(--depth) * 20px);
    font-size: var(--text-sm);
    color: var(--muted);
    text-align: left;
    border-radius: inherit;
  }
  .top .pick { min-height: 52px; font-size: var(--text-md); color: var(--text); }
  .pick:active { background: var(--pressed); }
  .name { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .here { background: var(--selected); }
  .here .pick { color: var(--text); font-weight: 500; }
  .here::before {
    content: '';
    position: absolute;
    left: 1px;
    top: 12px;
    bottom: 12px;
    width: 3px;
    border-radius: 2px;
    background: var(--accent);
  }
  .here-label { flex: none; font-size: var(--text-xs); font-weight: 600; color: var(--accent); }
  .pg { flex: none; margin-left: auto; font-size: var(--text-sm); color: var(--muted); font-variant-numeric: tabular-nums; }
  .here .pg { color: var(--text); }
  .chev { flex: none; width: 40px; height: 44px; display: grid; place-items: center; color: var(--muted); }
  .chev.open :global(.icon) { rotate: 180deg; }
  .empty { padding: 32px 24px; color: var(--muted); text-align: center; }
</style>
