<script lang="ts">
  // Phone View sheet for PDFs and comics (DESIGN.md §5.4.6, §5.4.9): layout, fit, direction, page tint, rotate.
  // Everything is remembered per book (the desktop commands write the book's settings).
  import { BottomSheet } from '../ui';
  import { Button, SegmentedControl } from '../../ui';
  import { commands } from '../../commands';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  let open = $state(false);
  $effect(() => void (open = r.sheet === 'view'));
  $effect(() => {
    if (!open && r.sheet === 'view') r.sheet = null;
  });
  const run = (id: string) => void commands.execute(id);
  const comic = $derived(s.kind === 'comic');
  const caps = $derived(s.handle?.capabilities);
  const fit = $derived(s.fit === 'custom' ? '' : s.fit);
</script>

<BottomSheet bind:open title="View" scrim="light" testid="view-sheet">
  <div class="rows">
    {#if comic}
      <div class="row">
        <span>Layout</span>
        <SegmentedControl label="Layout" options={[{ value: 'single', label: 'Pages' }, { value: 'double', label: 'Spread' }, { value: 'webtoon', label: 'Webtoon' }]} value={s.comicMode} onchange={(v) => run(`comic.mode${v[0]!.toUpperCase()}${v.slice(1)}`)} />
      </div>
      <div class="row">
        <span>Fit</span>
        <SegmentedControl label="Fit" options={[{ value: 'page', label: 'Screen' }, { value: 'width', label: 'Width' }, { value: 'height', label: 'Height' }]} value={fit} onchange={(v) => s.setBookSetting({ fit: v as 'page' | 'width' | 'height', zoom: null })} />
      </div>
      <div class="row">
        <span>Direction</span>
        <SegmentedControl label="Direction" options={[{ value: 'ltr', label: 'Left to right' }, { value: 'rtl', label: 'Right to left' }]} value={s.direction} onchange={(v) => v !== s.direction && run('comic.toggleDirection')} />
      </div>
    {:else}
      {#if caps?.flows}
        <div class="row">
          <span>Layout</span>
          <SegmentedControl label="Layout" options={[{ value: 'scrolled', label: 'Scroll' }, { value: 'paginated', label: 'Pages' }]} value={s.flow} onchange={(v) => v !== s.flow && run('reader.toggleFlow')} />
        </div>
      {/if}
      <div class="row">
        <span>Fit</span>
        <SegmentedControl label="Fit" options={[{ value: 'width', label: 'Width' }, { value: 'page', label: 'Page' }]} value={fit} onchange={(v) => run(v === 'width' ? 'reader.fitWidth' : 'reader.fitPage')} />
      </div>
    {/if}
    {#if caps?.pageTint}
      <div class="row">
        <span>Page tint</span>
        <SegmentedControl label="Page tint" options={[{ value: 'smart', label: 'Smart' }, { value: 'invert', label: 'Invert' }, { value: 'original', label: 'Original' }]} value={s.pageTint} onchange={(v) => run(`reader.pageTint.${v}`)} />
      </div>
    {/if}
    {#if s.kind === 'pdf'}
      <div class="row">
        <span>Rotate</span>
        <Button variant="subtle" icon="rotate" onclick={() => run('reader.rotate')}>{s.bookSettings.rotation ?? 0}°</Button>
      </div>
    {/if}
  </div>
</BottomSheet>

<style>
  .rows { display: grid; padding: 0 var(--gutter) 12px; }
  .row {
    min-height: 56px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    font-size: var(--text-md);
  }
</style>
