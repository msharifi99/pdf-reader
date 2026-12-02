<script lang="ts">
  // Tablet side panels (DESIGN.md §5.4.5): Contents (left) and Notes or Search (right). SidePanel docks them in an
  // expanded window, where they sit in the reader's row and the page re-lays out around them, and floats them as side
  // sheets in a medium (portrait) one.
  import { SidePanel, IconButton } from '../ui';
  import { SearchField, Tabs } from '../../ui';
  import { commands } from '../../commands';
  import Thumbnails from '../../reader/Thumbnails.svelte';
  import AnnotationsPanel from '../../annotations/AnnotationsPanel.svelte';
  import type { ContentsTab, ReaderCtx } from './state.svelte';
  import TocList from './TocList.svelte';
  import BookmarkList from './BookmarkList.svelte';
  import SearchResults from './SearchResults.svelte';

  let { r, side }: { r: ReaderCtx; side: 'left' | 'right' } = $props();
  const s = $derived(r.session);
  const f = $derived(r.find);
  // a floating panel closes after a pick (the page is under it); a docked one stays
  const docked = $derived(r.landscape);
  const picked = () => {
    if (!docked) r.left = false;
  };

  const tabs = $derived<{ id: ContentsTab; label: string }[]>([
    { id: 'contents', label: 'Contents' },
    ...(s.handle?.capabilities.thumbnails ? [{ id: 'pages' as const, label: 'Pages' }] : []),
    ...(r.ctl ? [{ id: 'bookmarks' as const, label: 'Bookmarks' }] : []),
  ]);
  $effect(() => {
    if (r.tab === 'highlights') r.tab = 'contents';
  });

  const rightOpen = {
    get open() {
      return r.right !== null;
    },
    set open(v: boolean) {
      if (!v) {
        if (r.right === 'search') f.close();
        r.right = null;
      }
    },
  };
  $effect(() => {
    const q = f.query;
    if (r.right === 'search') void f.run(q);
  });
  function pickHit(i: number) {
    void f.select(i);
    if (!docked) r.right = null;
  }
</script>

{#if side === 'left'}
  <SidePanel bind:open={r.left} side="left" title="Contents" docked={docked} testid="contents-panel">
    {#snippet actions()}<IconButton icon="hash" label="Go to page" onclick={() => (r.goTo = true)} />{/snippet}
    <div class="tabs"><Tabs {tabs} label="Contents" bind:value={r.tab} /></div>
    <div class="content" data-testid="contents-{r.tab}">
      {#if r.tab === 'pages' && s.handle}
        <div class="pages"><Thumbnails session={s} handle={s.handle} focusRev={0} /></div>
      {:else if r.tab === 'bookmarks' && r.ctl}
        <BookmarkList ctl={r.ctl} onpick={picked} />
      {:else}
        <TocList {r} onpick={picked} />
      {/if}
    </div>
  </SidePanel>
{:else}
  <SidePanel bind:open={rightOpen.open} side="right" title={r.right === 'search' ? 'Search' : 'Notes'} docked={docked} testid="{r.right ?? 'notes'}-panel">
    {#if r.right === 'search'}
      {#snippet actions()}
        <IconButton icon="chevron-up" label="Previous result" disabled={!f.hits.length} onclick={() => void commands.execute('reader.findPrev')} />
        <IconButton icon="chevron-down" label="Next result" disabled={!f.hits.length} onclick={() => void commands.execute('reader.findNext')} />
      {/snippet}
      <div class="field"><SearchField bind:value={f.query} label="Search in book" placeholder="Search in book" autofocus onsubmit={() => void f.run(f.query, 0)} /></div>
      <SearchResults {r} onpick={pickHit} />
    {:else if r.ctl}
      <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions (closing after a jump; the rows are buttons) -->
      <div class="notes" onclick={(e) => !docked && (e.target as HTMLElement).closest('[data-testid="annotation-item"] > button') && (r.right = null)}>
        <AnnotationsPanel ctl={r.ctl} />
      </div>
    {/if}
  </SidePanel>
{/if}

<style>
  .tabs { padding: 0 var(--gutter); border-bottom: 1px solid var(--border-soft); }
  .pages { height: calc(100vh - 160px); }
  .field { padding: 0 var(--gutter) 8px; }
  .notes { height: 100%; }
  .notes :global([data-testid='annotations-panel'] > header) { display: none; }
</style>
