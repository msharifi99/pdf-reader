<script lang="ts">
  // Quire's own selection menu (DESIGN.md §5.4.12, mockup phone-selection): four colours, Note, Copy, Look up, More.
  // It appears 120 ms after the selection settles, ABOVE the selection with an 8 dp gap and a caret (below it when
  // there is less than 72 dp above), and never over the selected lines themselves. Tapping a highlight opens the
  // same menu in edit mode: recolour, Note / Edit note, Copy, Delete.
  import { untrack } from 'svelte';
  import { commands } from '../../commands';
  import { platform } from '../../platform';
  import { ActionSheet } from '../ui';
  import type { MenuItem } from '../../ui/menu';
  import { Icon, toast } from '../../ui';
  import { lookupPopover } from '../../lookup';
  import { speech } from '../../speech';
  import { readerApi } from '../../reader/slots.svelte';
  import { highlightColors, type HighlightColor } from '../../annotations/model';
  import type { Annotator } from '../../annotations/controller.svelte';
  import type { Rect } from '../../engines/types';
  import type { ReaderCtx } from './state.svelte';
  import { share } from './native';

  let { r, ctl }: { r: ReaderCtx; ctl: Annotator } = $props();
  const s = $derived(r.session);
  const GAP = 12;
  const CARET = 8;
  const H = 56;

  const edit = $derived(ctl.popover && !ctl.popover.editing ? ctl.store.get(ctl.popover.id) : undefined);
  /** the selection after it has held still for 120 ms (handles being dragged keep it moving) */
  let settled = $state.raw<{ text: string; rect: Rect } | null>(null);
  let timer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    const sel = s.selection;
    clearTimeout(timer);
    settled = null;
    if (!sel?.text.trim()) return;
    timer = setTimeout(() => {
      const rect = untrack(() => readerApi.selectionRect());
      if (rect) settled = { text: sel.text, rect };
    }, 120);
    return () => clearTimeout(timer);
  });
  const target = $derived(edit && ctl.popover ? { rect: ctl.popover.rect, text: edit.anchor.quote.exact } : settled);
  let more = $state(false);
  const visible = $derived(!!target && !lookupPopover.open && !more && !r.noteFor);

  let vw = $state(innerWidth);
  let vh = $state(innerHeight);
  const width = $derived(Math.min(r.tablet ? 420 : vw - 32, vw - 32));
  const pos = $derived.by(() => {
    if (!target) return null;
    const a = target.rect;
    const topLimit = Math.max(platform.insets.top, 0) + 8;
    const above = a.y - GAP - CARET - H >= Math.max(72, topLimit);
    const top = above ? a.y - GAP - CARET - H : Math.min(vh - H - 8 - platform.insets.bottom, a.y + a.height + GAP + CARET + 24); // below: clear the end handle
    const cx = a.x + a.width / 2;
    const left = Math.round(Math.max(16, Math.min(vw - width - 16, cx - width / 2)));
    return { top: Math.round(top), left, above, caret: Math.round(Math.max(20, Math.min(width - 20, cx - left))) };
  });

  function clear() {
    s.engine?.clearSelection();
    window.getSelection()?.removeAllRanges();
  }
  const cmd: Record<HighlightColor, string> = { yellow: 'annotate.highlightYellow', green: 'annotate.highlightGreen', blue: 'annotate.highlightBlue', pink: 'annotate.highlightPink' };
  function swatch(c: HighlightColor) {
    if (edit) return ctl.recolor(edit.id, c);
    void commands.execute(cmd[c]);
  }
  async function copy() {
    const text = target?.text ?? '';
    await navigator.clipboard?.writeText(text).catch(() => {});
    if (!platform.android) toast('Copied', { duration: 1800 }); // Android 13+ shows its own clipboard preview
    if (edit) ctl.popover = null;
    else clear();
  }
  function lookUp() {
    const t = target;
    if (!t) return;
    void lookupPopover.show(t.text, { lang: s.handle?.metadata.language, rect: t.rect });
    if (edit) ctl.popover = null;
  }
  const lang = () => s.handle?.metadata.language;
  const moreItems: MenuItem[] = $derived([
    { id: 'share', label: 'Share', icon: 'share' as const, onselect: () => {
      const t = target;
      if (!t) return;
      const loc = edit?.anchor.locator ?? s.selection?.anchor.locator;
      void share({ text: loc ? ctl.quoteFor(t.text, loc) : t.text, title: r.title });
    } },
    { id: 'find', label: 'Search in book', icon: 'search' as const, onselect: () => void commands.execute('reader.find') },
    { id: 'wiki', label: 'Wikipedia', icon: 'globe' as const, onselect: () => {
      const t = target;
      if (t) void lookupPopover.show(t.text, { lang: lang(), rect: t.rect }).then(() => lookupPopover.askWikipedia());
    } },
    { id: 'listen', label: 'Read aloud from here', icon: 'speaker' as const, onselect: () => {
      const e = s.engine;
      const from = edit?.anchor.locator ?? s.selection?.anchor.locator;
      if (e) speech.start(e, { from, lang: lang() });
      clear();
    } },
    { id: 'bookmark', label: ctl.here ? 'Remove bookmark' : 'Bookmark this page', icon: 'bookmark' as const, onselect: () => void commands.execute('annotate.bookmark') },
  ]);
</script>

<svelte:window bind:innerWidth={vw} bind:innerHeight={vh} />

{#if visible && pos}
  <div
    class="menu"
    class:below={!pos.above}
    role="toolbar"
    aria-label={edit ? 'Highlight' : 'Selection'}
    style:top="{pos.top}px"
    style:left="{pos.left}px"
    style:width="{width}px"
    style:--caret="{pos.caret}px"
    data-testid={edit ? 'highlight-menu' : 'selection-menu'}
  >
    <div class="swatches">
      {#each highlightColors as c (c)}
        <button
          class="sw"
          class:ring={edit ? edit.color === c : ctl.lastColor === c}
          style:--c="var(--ink-{c})"
          aria-label="{edit ? 'Make' : 'Highlight'} {c}"
          aria-pressed={edit ? edit.color === c : undefined}
          onclick={() => swatch(c)}
          data-color={c}
        ></button>
      {/each}
    </div>
    <span class="sep" aria-hidden="true"></span>
    <button class="act" aria-label={edit?.note ? 'Edit note' : 'Note'} onclick={() => void commands.execute('annotate.note')} data-testid="menu-note"><Icon name="note" size={24} /></button>
    <button class="act" aria-label="Copy" onclick={copy} data-testid="menu-copy"><Icon name="copy" size={24} /></button>
    {#if edit}
      <button class="act" aria-label="Delete highlight" onclick={() => ctl.remove(edit.id)} data-testid="menu-delete"><Icon name="trash" size={24} /></button>
    {:else}
      <button class="act" aria-label="Look up" onclick={lookUp} data-testid="menu-lookup"><Icon name="dictionary" size={24} /></button>
      <button class="act" aria-label="More" onclick={() => (more = true)} data-testid="menu-more"><Icon name="more" size={24} /></button>
    {/if}
  </div>
{/if}

<ActionSheet bind:open={more} items={moreItems} testid="selection-more" />

<style>
  .menu {
    position: fixed;
    z-index: var(--z-modal);
    height: 56px;
    display: flex;
    align-items: center;
    padding: 0 4px 0 8px;
    background: var(--flyout-bg);
    color: var(--text);
    border: 1px solid var(--border);
    border-radius: var(--radius-lg);
    box-shadow: var(--shadow-3);
    animation: in 160ms var(--ease-out);
  }
  @keyframes in {
    from { opacity: 0; scale: 0.98; translate: 0 4px; }
  }
  .below { animation-name: in-below; }
  @keyframes in-below {
    from { opacity: 0; scale: 0.98; translate: 0 -4px; }
  }
  /* the caret points at the selection */
  .menu::after {
    content: '';
    position: absolute;
    left: calc(var(--caret) - 7px);
    bottom: -7px;
    width: 12px;
    height: 12px;
    background: var(--flyout-bg);
    border: 1px solid var(--border);
    border-width: 0 1px 1px 0;
    rotate: 45deg;
  }
  .below::after { bottom: auto; top: -7px; border-width: 1px 0 0 1px; }
  .swatches { display: flex; }
  .sw {
    width: 40px;
    height: 48px;
    display: grid;
    place-items: center;
  }
  .sw::before {
    content: '';
    width: 24px;
    height: 24px;
    border-radius: 50%;
    background: var(--c);
  }
  .sw.ring::before { box-shadow: 0 0 0 2px var(--flyout-bg), 0 0 0 4px var(--text); }
  .sep { width: 1px; height: 28px; margin: 0 6px; background: var(--border); }
  .act {
    flex: 1;
    min-width: 40px;
    height: 48px;
    display: grid;
    place-items: center;
    color: var(--muted);
    border-radius: var(--radius-md);
  }
  .act:active { background: var(--pressed); color: var(--text); }
</style>
