<script lang="ts">
  // Tablet chrome (DESIGN.md §5.4.5, mockups tablet-reader-*): every tool in the top bar, like the desktop title bar
  // (Contents · Search | Text or View · Theme · Listen · Notes | Bookmark · More), and a bottom bar with the page,
  // the history chip, the scrubber (with a page thumbnail peek for fixed layouts) and the time left. Opaque bars over
  // the page: it never re-lays out when they come and go. Text, View and Theme are popovers under their tool.
  import { untrack } from 'svelte';
  import { commands } from '../../commands';
  import { closeBook } from '../../stores/app.svelte';
  import { Menu, Popover } from '../../ui';
  import IconButton from '../ui/IconButton.svelte';
  import Icon from '../../ui/Icon.svelte';
  import TypographyPanel from '../../reader/TypographyPanel.svelte';
  import ViewOptions from '../../reader/ViewOptions.svelte';
  import type { ReaderCtx, Sheet } from './state.svelte';
  import { moreItems } from './more';
  import Scrubber from './Scrubber.svelte';
  import HistoryChip from './HistoryChip.svelte';
  import ThemeOptions from './ThemeOptions.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  const caps = $derived(s.handle?.capabilities);
  const marked = $derived(!!r.ctl?.here);
  const run = (id: string) => () => void commands.execute(id);

  // popovers follow r.sheet, so a tap on the page (MobileReader) closes them like it closes phone sheets
  const pop = (id: Sheet) => ({
    get open() {
      return r.sheet === id;
    },
    set open(v: boolean) {
      if (v) r.sheet = id;
      else if (r.sheet === id) r.sheet = null;
    },
  });
  const text = pop('text');
  const view = pop('view');
  const theme = pop('theme');
  // an open popover keeps the chrome (its anchor) up
  $effect(() => {
    if (r.sheet || r.more) untrack(() => (r.chrome = true));
  });

  const pages = $derived.by(() => {
    const p = s.location?.progress.page;
    if (!p) return r.page ? `Page ${r.page[0]}` : `${r.percent}%`;
    const visible = s.spread !== 'single' && r.landscape && p.index + 1 < p.count ? `${p.index + 1}–${p.index + 2}` : `${p.index + 1}`;
    return `Page${visible.includes('–') ? 's' : ''} ${visible}`;
  });
</script>

<div class="chrome" class:shown={r.chrome} inert={!r.chrome} data-testid="reader-chrome">
  <header class="top" data-testid="reader-topbar">
    <button class="lib" onclick={() => closeBook()} data-testid="reader-close"><Icon name="back" size={24} /><span>Library</span></button>
    <div class="title"><strong>{r.title}</strong>{#if r.chapter}<span>{' · '}{r.chapter}</span>{/if}</div>
    <div class="tools" role="toolbar" aria-label="Reader tools">
      <IconButton icon="toc" label="Contents" pressed={r.left} onclick={run('reader.openContents')} data-testid="tool-contents" />
      {#if caps?.search}<IconButton icon="search" label="Search in book" pressed={r.right === 'search'} onclick={run('reader.find')} data-testid="reader-search" />{/if}
      <span class="sep" aria-hidden="true"></span>
      {#if caps?.typography}
        <Popover label="Text settings" bind:open={text.open} placement="bottom-end">
          {#snippet trigger(attrs)}<IconButton {...attrs} icon="text-size" label="Text settings" pressed={text.open} data-testid="tool-text" />{/snippet}
          <TypographyPanel session={s} />
        </Popover>
      {:else if s.handle}
        <Popover label="View options" bind:open={view.open} placement="bottom-end">
          {#snippet trigger(attrs)}<IconButton {...attrs} icon="spread" label="View options" pressed={view.open} data-testid="tool-view" />{/snippet}
          <ViewOptions session={s} tools={r.tools} handle={s.handle} />
        </Popover>
      {/if}
      <Popover label="Theme" bind:open={theme.open} placement="bottom-end">
        {#snippet trigger(attrs)}<IconButton {...attrs} icon="theme" label="Theme" pressed={theme.open} data-testid="tool-theme" />{/snippet}
        <div class="theme-pop"><ThemeOptions {r} wrap /></div>
      </Popover>
      <IconButton icon="speaker" label="Listen" onclick={run('reader.readAloud')} data-testid="tool-listen" />
      <IconButton icon="annotations" label="Notes" pressed={r.right === 'notes'} onclick={run('reader.openNotes')} data-testid="tool-notes" />
      <span class="sep" aria-hidden="true"></span>
      <IconButton icon={marked ? 'bookmark-filled' : 'bookmark'} label={marked ? 'Remove bookmark' : 'Bookmark this page'} pressed={marked} onclick={run('annotate.bookmark')} data-testid="reader-bookmark" />
      <Menu label="More" items={moreItems(r)} placement="bottom-end" bind:open={r.more}>
        {#snippet trigger(attrs)}<IconButton {...attrs} icon="more-vertical" label="More" data-testid="reader-more" />{/snippet}
      </Menu>
    </div>
  </header>

  <div class="bottom" data-testid="reader-bottombar">
    <button class="pages" onclick={() => (r.goTo = true)} data-testid="reader-page-label">{pages}{#if r.page}<span>{' of '}{r.page[1]}</span>{/if}</button>
    <HistoryChip {r} />
    <Scrubber {r} peek />
    <span class="left">{[r.chapterLeft, `${r.percent}%`].filter(Boolean).join(' · ')}</span>
  </div>
</div>

<style>
  .chrome { position: absolute; inset: 0; z-index: var(--z-chrome); pointer-events: none; }
  .top,
  .bottom {
    position: absolute;
    left: 0;
    right: 0;
    display: flex;
    align-items: center;
    background: var(--bg);
    pointer-events: auto;
    opacity: 0;
    visibility: hidden;
    transition: opacity 160ms var(--ease-in), translate 160ms var(--ease-in), visibility 0s 160ms;
  }
  .top {
    top: 0;
    height: calc(var(--appbar-h) + var(--inset-top));
    padding: var(--inset-top) calc(8px + var(--inset-right)) 0 calc(8px + var(--inset-left));
    border-bottom: 1px solid var(--border-soft);
    translate: 0 -8px;
  }
  .bottom {
    bottom: 0;
    height: calc(64px + var(--inset-bottom));
    gap: 20px;
    padding: 0 calc(28px + var(--inset-right)) var(--inset-bottom) calc(28px + var(--inset-left));
    border-top: 1px solid var(--border-soft);
    translate: 0 8px;
  }
  .shown .top,
  .shown .bottom {
    opacity: 1;
    visibility: visible;
    translate: 0 0;
    transition: opacity 120ms var(--ease-out), translate 120ms var(--ease-out), visibility 0s;
  }
  .lib {
    display: inline-flex;
    align-items: center;
    gap: 10px;
    height: 48px;
    padding: 0 12px;
    font-size: var(--text-sm);
    font-weight: 500;
    color: var(--text);
    border-radius: var(--radius-full);
  }
  .lib:active { background: var(--pressed); }
  .title {
    flex: 1;
    min-width: 0;
    font-size: var(--text-sm);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .title strong { font-weight: 600; }
  .title span { color: var(--muted); }
  .tools { display: flex; align-items: center; flex: none; }
  .sep { width: 1px; height: 24px; margin: 0 4px; background: var(--border-soft); }
  .pages { flex: none; font-size: var(--text-sm); font-variant-numeric: tabular-nums; height: 48px; }
  .pages span { color: var(--muted); }
  .left { flex: none; font-size: var(--text-xs); color: var(--muted); font-variant-numeric: tabular-nums; white-space: nowrap; }
  .theme-pop { width: 400px; padding-top: 12px; }
</style>
