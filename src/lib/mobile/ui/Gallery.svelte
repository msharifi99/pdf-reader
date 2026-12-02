<script lang="ts">
  // The mobile primitives on one screen (fake core: `/?form=phone&primitives`). A living reference for M3–M5 and the
  // e2e back-stack specs. Not reachable in the app.
  import { back, haptic, wide } from '../../platform';
  import { toast } from '../../ui';
  import SegmentedControl from '../../ui/SegmentedControl.svelte';
  import Switch from '../../ui/Switch.svelte';
  import { ActionSheet, BottomSheet, Chip, ChipRow, ListRow, Screen, SidePanel, Stepper, IconButton, longpress } from '.';

  let autoOpen = $state(false);
  let tallOpen = $state(false);
  let menuOpen = $state(false);
  let panelOpen = $state(false);
  let chip = $state('all');
  let size = $state(17);
  let seg = $state<'slide' | 'fade' | 'none'>('slide');
  let on = $state(true);
</script>

<Screen title="Primitives" large onback={() => back.handle()} testid="primitives">
  {#snippet actions()}<IconButton icon="more-vertical" label="More" onclick={() => (menuOpen = true)} data-testid="open-menu" />{/snippet}
  <div class="m-caps label">Sheets</div>
  <ListRow label="Auto-height sheet" description="Sort by" icon="sort" chevron onclick={() => (autoOpen = true)} testid="open-auto-sheet" />
  <ListRow label="Half / full sheet" description="Contents, with a long list" icon="toc" chevron onclick={() => (tallOpen = true)} testid="open-tall-sheet" />
  <ListRow label="Side panel" description={wide() ? 'Docked in landscape, floating in portrait' : 'Tablet only'} icon="sidebar" chevron onclick={() => (panelOpen = true)} testid="open-panel" />
  <div class="m-caps label">Controls</div>
  <ChipRow label="Collections">
    {#each ['all', 'fiction', 'comics', 'classics', 'poetry', 'reference'] as c, i (c)}
      <Chip label={c[0]!.toUpperCase() + c.slice(1)} count={42 - i * 7} selected={chip === c} onclick={() => (chip = c)} />
    {/each}
  </ChipRow>
  <ListRow label="Text size" description="Long-press repeats">
    {#snippet trailing()}<Stepper label="Text size" bind:value={size} min={12} max={32} />{/snippet}
  </ListRow>
  <ListRow label="Keep on this phone" description="Never removed to free space" icon="lock">
    {#snippet trailing()}<Switch bind:checked={on} label="Keep on this phone" hideLabel />{/snippet}
  </ListRow>
  <div class="pad"><SegmentedControl label="Page turn" options={[{ value: 'slide', label: 'Slide' }, { value: 'fade', label: 'Fade' }, { value: 'none', label: 'None' }]} bind:value={seg} /></div>
  <ListRow label="Show a snackbar" icon="undo" onclick={() => toast('Removed ‘Dune’', { action: { label: 'Undo', run: () => {} } })} testid="show-toast" />
  <div class="press" use:longpress={{ onlongpress: () => (menuOpen = true) }}>Long-press here</div>
  <ListRow label="Remove from library…" icon="trash" danger onclick={() => haptic('reject')} />
</Screen>

<BottomSheet bind:open={autoOpen} title="Sort by" testid="auto-sheet">
  {#each ['Recently read', 'Recently added', 'Title', 'Author', 'Progress'] as s (s)}
    <ListRow label={s} onclick={() => (autoOpen = false)} />
  {/each}
</BottomSheet>

<BottomSheet bind:open={tallOpen} title="Contents" detents={['half', 'full']} testid="tall-sheet">
  {#each Array.from({ length: 40 }, (_, i) => i + 1) as n (n)}
    <ListRow label="Chapter {n}" value="p. {n * 12}" />
  {/each}
</BottomSheet>

<ActionSheet
  bind:open={menuOpen}
  items={[
    { id: 'goto', label: 'Go to page…', icon: 'hash' },
    { id: 'details', label: 'Book details', icon: 'info' },
    { id: 'focus', label: 'Focus mode', icon: 'focus', checked: true },
    { type: 'separator' },
    { id: 'remove', label: 'Remove from library…', icon: 'trash', danger: true },
  ]}
/>

<SidePanel bind:open={panelOpen} title="Notes" testid="panel">
  {#each Array.from({ length: 12 }, (_, i) => i + 1) as n (n)}<ListRow label="Highlight {n}" description="Chapter {n}" />{/each}
</SidePanel>

<style>
  .label { padding: var(--space-5) var(--gutter) var(--space-1); }
  .pad { padding: var(--space-3) var(--gutter); }
  .press { margin: var(--space-3) var(--gutter); padding: var(--space-5); border: 1px dashed var(--border-strong); border-radius: var(--radius-md); color: var(--muted); text-align: center; }
</style>
