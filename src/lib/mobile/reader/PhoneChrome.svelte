<script lang="ts">
  // Phone chrome (DESIGN.md §5.4.4, mockup phone-reader-epub): a top bar with Back, the title and two rare actions, and
  // everything used often within thumb reach at the bottom: chapter row, scrubber, labels, tool row. Both bars are
  // opaque (`--bg`) so page text never shows through, and they overlay the page: it never re-lays out when they
  // appear. Sheets (Contents, Text, Theme, View, Search) and the find bar live here too.
  import { commands } from '../../commands';
  import { closeBook } from '../../stores/app.svelte';
  import { IconButton, ActionSheet } from '../ui';
  import Icon from '../../ui/Icon.svelte';
  import type { MenuItem } from '../../ui/menu';
  import type { IconName } from '../../ui/icons';
  import type { ReaderCtx, Sheet } from './state.svelte';
  import { moreItems } from './more';
  import Scrubber from './Scrubber.svelte';
  import HistoryChip from './HistoryChip.svelte';
  import ContentsSheet from './ContentsSheet.svelte';
  import TextSheet from './TextSheet.svelte';
  import ThemeSheet from './ThemeSheet.svelte';
  import ViewSheet from './ViewSheet.svelte';
  import SearchSheet from './SearchSheet.svelte';
  import FindBar from './FindBar.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  const caps = $derived(s.handle?.capabilities);
  const marked = $derived(!!r.ctl?.here);
  const run = (id: string) => () => void commands.execute(id);
  const items: MenuItem[] = $derived(moreItems(r));

  function tool(sheet: Sheet, then?: () => void) {
    return () => {
      r.chrome = false;
      if (then) return then();
      r.sheet = r.sheet === sheet ? null : sheet;
    };
  }
  const tools = $derived<{ id: string; label: string; icon: IconName; on: boolean; run: () => void }[]>([
    { id: 'contents', label: 'Contents', icon: 'toc', on: r.sheet === 'contents' && r.tab !== 'highlights', run: tool('contents', () => ((r.tab = 'contents'), (r.sheet = 'contents'))) },
    caps?.typography
      ? { id: 'text', label: 'Text', icon: 'text-size', on: r.sheet === 'text', run: tool('text') }
      : { id: 'view', label: 'View', icon: 'spread', on: r.sheet === 'view', run: tool('view') },
    { id: 'theme', label: 'Theme', icon: 'theme', on: r.sheet === 'theme', run: tool('theme') },
    { id: 'listen', label: 'Listen', icon: 'speaker', on: false, run: tool(null, run('reader.readAloud')) },
    { id: 'notes', label: 'Notes', icon: 'annotations', on: r.sheet === 'contents' && r.tab === 'highlights', run: tool('contents', () => ((r.tab = 'highlights'), (r.sheet = 'contents'))) },
  ]);
</script>

<div class="chrome" class:shown={r.chrome} inert={!r.chrome} data-testid="reader-chrome">
  <header class="top" data-testid="reader-topbar">
    <IconButton icon="back" label="Close book" strong onclick={() => closeBook()} data-testid="reader-close" />
    <div class="title">
      <strong>{r.title}</strong>
      {#if r.chapter}<span>{r.chapter}</span>{/if}
    </div>
    {#if caps?.search}<IconButton icon="search" label="Search in book" onclick={run('reader.find')} data-testid="reader-search" />{/if}
    <IconButton icon={marked ? 'bookmark-filled' : 'bookmark'} label={marked ? 'Remove bookmark' : 'Bookmark this page'} pressed={marked} onclick={run('annotate.bookmark')} data-testid="reader-bookmark" />
    <IconButton icon="more-vertical" label="More" onclick={() => (r.more = true)} data-testid="reader-more" />
  </header>

  <div class="bottom" data-testid="reader-bottombar">
    <div class="chapter-row">
      <span class="chapter">{r.chapter || r.title}</span>
      {#if r.chapterLeft}<span class="muted">{r.chapterLeft}</span>{/if}
    </div>
    <div class="scrub-row">
      <IconButton icon="skip-back" label="Previous chapter" onclick={run('reader.prevChapter')} disabled={!s.flat.length} />
      <Scrubber {r} />
      <IconButton icon="skip-forward" label="Next chapter" onclick={run('reader.nextChapter')} disabled={!s.flat.length} />
    </div>
    <div class="labels">
      {#if r.backTo}
        <HistoryChip {r} />
      {:else if r.page}
        <button class="page" onclick={() => (r.goTo = true)} data-testid="reader-page-label">Page {r.pageLabel} of {r.page[1]}</button>
      {:else}<span></span>{/if}
      <span class="muted tabular" data-testid="reader-progress-label">{r.percent}%{r.bookLeft ? ` · ${r.bookLeft}` : ''}</span>
    </div>
    <nav class="tools" aria-label="Reader tools" data-testid="reader-tools">
      {#each tools as t (t.id)}
        <button class="tool" class:on={t.on} aria-pressed={t.on} onclick={t.run} data-testid="tool-{t.id}">
          <Icon name={t.icon} size={24} />
          <span>{t.label}</span>
        </button>
      {/each}
    </nav>
  </div>
</div>

<ContentsSheet {r} />
<TextSheet {r} />
<ThemeSheet {r} />
<ViewSheet {r} />
<SearchSheet {r} />
{#if r.findBar}<FindBar {r} />{/if}
<ActionSheet bind:open={r.more} {items} testid="reader-more-sheet" />

<style>
  .chrome {
    position: absolute;
    inset: 0;
    z-index: var(--z-chrome);
    pointer-events: none;
  }
  .top,
  .bottom {
    position: absolute;
    left: 0;
    right: 0;
    background: var(--bg);
    pointer-events: auto;
    opacity: 0;
    visibility: hidden;
    transition: opacity 160ms var(--ease-in), translate 160ms var(--ease-in), visibility 0s 160ms;
  }
  .top {
    top: 0;
    translate: 0 -8px;
    padding: var(--inset-top) var(--inset-right) 0 var(--inset-left);
    height: calc(var(--appbar-h) + var(--inset-top));
    display: flex;
    align-items: center;
    padding-left: calc(var(--inset-left) + 4px);
    border-bottom: 1px solid var(--border-soft);
  }
  .bottom {
    bottom: 0;
    translate: 0 8px;
    padding: 0 var(--inset-right) var(--inset-bottom) var(--inset-left);
    border-top: 1px solid var(--border-soft);
  }
  .shown .top,
  .shown .bottom {
    opacity: 1;
    visibility: visible;
    translate: 0 0;
    transition: opacity 120ms var(--ease-out), translate 120ms var(--ease-out), visibility 0s;
  }
  .title {
    flex: 1;
    min-width: 0;
    display: grid;
    padding: 0 4px;
    line-height: 1.25;
  }
  .title strong,
  .title span,
  .chapter {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .title strong { font-size: var(--text-md); font-weight: 600; }
  .title span { font-size: var(--text-xs); color: var(--muted); }
  .chapter-row {
    height: 36px;
    display: flex;
    align-items: flex-end;
    justify-content: space-between;
    gap: 12px;
    padding: 0 20px;
  }
  .chapter { font-size: var(--text-sm); font-weight: 500; min-width: 0; }
  .muted { color: var(--muted); font-size: var(--text-xs); white-space: nowrap; }
  .tabular { font-variant-numeric: tabular-nums; }
  .scrub-row {
    height: 48px;
    display: flex;
    align-items: center;
    gap: 4px;
    padding: 0 4px;
  }
  .labels {
    height: 28px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 0 20px 4px;
    font-size: var(--text-xs);
  }
  .page {
    color: var(--muted);
    font-size: var(--text-xs);
    font-variant-numeric: tabular-nums;
    height: 28px;
  }
  .tools {
    height: var(--reader-tools-h);
    display: flex;
    border-top: 1px solid var(--border-soft);
  }
  .tool {
    flex: 1;
    display: grid;
    place-items: center;
    align-content: center;
    gap: 4px;
    color: var(--muted);
    font-size: 11px;
    font-weight: 500;
  }
  .tool:active { color: var(--text); }
  .tool.on { color: var(--accent); }
  /* Landscape (§5.4.10): 412 dp of height can't spare 236 for the bottom bar. The chapter row goes (the top bar's
     subtitle already names the chapter) and the tools put their labels beside the icon: 124 dp instead of 180. */
  :global(html[data-orientation='landscape']) .chapter-row { display: none; }
  :global(html[data-orientation='landscape']) .tools { height: var(--touch); }
  :global(html[data-orientation='landscape']) .tool { grid-auto-flow: column; justify-content: center; gap: 8px; font-size: var(--text-sm); }
</style>
