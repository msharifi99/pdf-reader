<script lang="ts">
  // Phone: one sheet for Contents, Pages, Bookmarks and Highlights (DESIGN.md §5.4.14, mockup phone-contents), opened
  // at full height from the Contents or Notes tool. A tap on an entry jumps and closes the sheet.
  import { BottomSheet, IconButton } from '../ui';
  import { Tabs } from '../../ui';
  import { coverUrl } from '../../core/core';
  import Thumbnails from '../../reader/Thumbnails.svelte';
  import AnnotationsPanel from '../../annotations/AnnotationsPanel.svelte';
  import type { ContentsTab, ReaderCtx } from './state.svelte';
  import TocList from './TocList.svelte';
  import BookmarkList from './BookmarkList.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  let open = $state(false);
  $effect(() => void (open = r.sheet === 'contents'));
  $effect(() => {
    if (!open && r.sheet === 'contents') r.sheet = null;
  });

  const marks = $derived(r.ctl?.store.items ?? []);
  const nBookmarks = $derived(marks.filter((a) => a.type === 'bookmark').length);
  const nHighlights = $derived(marks.length - nBookmarks);
  const tabs = $derived<{ id: ContentsTab; label: string }[]>([
    { id: 'contents', label: 'Contents' },
    ...(s.handle?.capabilities.thumbnails ? [{ id: 'pages' as const, label: 'Pages' }] : []),
    ...(r.ctl ? [{ id: 'bookmarks' as const, label: nBookmarks ? `Bookmarks ${nBookmarks}` : 'Bookmarks' }, { id: 'highlights' as const, label: nHighlights ? `Highlights ${nHighlights}` : 'Highlights' }] : []),
  ]);
  const chapters = $derived(s.flat.filter((t) => t.depth === 0).length);
  let coverOk = $state(true);
  const close = () => (open = false);
</script>

<BottomSheet bind:open detents={['full']} label="Contents" testid="contents-sheet">
  {#snippet header()}
    <div class="head">
      <div class="book">
        {#if coverOk}<img class="cover" src={coverUrl(s.book.id)} alt="" onerror={() => (coverOk = false)} />{/if}
        <div class="meta">
          <strong>{r.title}</strong>
          <span>{chapters ? `${chapters} chapters · ` : ''}{r.percent}% read</span>
        </div>
        <IconButton icon="hash" label="Go to page" onclick={() => ((r.goTo = true), close())} />
      </div>
      <div class="tabs"><Tabs {tabs} label="Contents" bind:value={r.tab} /></div>
    </div>
  {/snippet}
  <div class="content" data-testid="contents-{r.tab}">
    {#if r.tab === 'pages' && s.handle}
      <div class="pages"><Thumbnails session={s} handle={s.handle} focusRev={0} /></div>
    {:else if r.tab === 'bookmarks' && r.ctl}
      <BookmarkList ctl={r.ctl} onpick={close} />
    {:else if r.tab === 'highlights' && r.ctl}
      <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions (closing after a jump; the rows are buttons) -->
      <div class="notes" onclick={(e) => (e.target as HTMLElement).closest('[data-testid="annotation-item"] > button') && close()}>
        <AnnotationsPanel ctl={r.ctl} />
      </div>
    {:else}
      <TocList {r} onpick={close} />
    {/if}
  </div>
</BottomSheet>

<style>
  .head { padding: 0 0 0 0; }
  .book {
    display: flex;
    align-items: center;
    gap: 14px;
    padding: 4px 8px 12px var(--gutter);
  }
  .cover {
    width: 36px;
    height: 54px;
    object-fit: cover;
    border-radius: 3px;
    box-shadow: var(--shadow-cover, var(--shadow-2));
  }
  .meta { flex: 1; min-width: 0; display: grid; gap: 2px; }
  .meta strong {
    font-family: var(--font-serif, 'Literata Variable', serif);
    font-size: var(--text-lg);
    font-weight: 600;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .meta span { font-size: var(--text-sm); color: var(--muted); }
  .tabs { padding: 0 var(--gutter); border-bottom: 1px solid var(--border-soft); }
  .content { min-height: 50vh; }
  .pages { height: 70vh; }
  .notes { min-height: 60vh; }
  /* the sheet's tabs already say where we are */
  .notes :global([data-testid='annotations-panel'] > header) { display: none; }
</style>
