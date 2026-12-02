<script lang="ts" module>
  import type { Format } from '../../core/bindings';
  // DESIGN.md §5.1.2: EPUB · PDF · Comics · Other (the desktop's finer groups folded for a phone)
  export const FORMATS: { label: string; formats: Format[] }[] = [
    { label: 'EPUB', formats: ['epub'] },
    { label: 'PDF', formats: ['pdf'] },
    { label: 'Comics', formats: ['cbz', 'cbr'] },
    { label: 'Other', formats: ['mobi', 'azw3', 'fb2', 'fbz', 'image'] },
  ];
</script>

<script lang="ts">
  // Filter (DESIGN.md §5.1.2): Show All · On this phone (when paired), Status, Format and Collection chips. Every change
  // applies live to the desktop's `lib.query`, so the grid behind the sheet updates as you tap.
  import type { Status } from '../../core/bindings';
  import { SegmentedControl } from '../../ui';
  import { lib } from '../../library/library.svelte';
  import { paired } from '../../sync/sync.svelte';
  import { Chip } from '../ui';
  import { device } from './state.svelte';

  const STATUSES: { id: Status; label: string }[] = [
    { id: 'unread', label: 'Unread' },
    { id: 'reading', label: 'Reading' },
    { id: 'finished', label: 'Finished' },
  ];
  const on = (fs: Format[]) => fs.every((f) => lib.query.formats.includes(f));
  function toggle(fs: Format[]) {
    lib.query.formats = on(fs) ? lib.query.formats.filter((f) => !fs.includes(f)) : [...new Set([...lib.query.formats, ...fs])];
  }
</script>

<div class="filter" data-testid="filter-options">
  {#if paired()}
    <section>
      <h3 class="m-caps">Show</h3>
      <SegmentedControl
        label="Show"
        value={lib.query.onDevice ? 'device' : 'all'}
        onchange={(v) => (lib.query.onDevice = v === 'device')}
        options={[
          { value: 'all', label: 'All' },
          { value: 'device', label: `On this ${device()}` },
        ]}
      />
    </section>
  {/if}
  <section>
    <h3 class="m-caps">Status</h3>
    <div class="chips">
      {#each STATUSES as s (s.id)}
        <Chip label={s.label} selected={lib.query.status === s.id} testid="filter-{s.id}" onclick={() => (lib.query.status = lib.query.status === s.id ? null : s.id)} />
      {/each}
    </div>
  </section>
  <section>
    <h3 class="m-caps">Format</h3>
    <div class="chips">
      {#each FORMATS as g (g.label)}
        <Chip label={g.label} selected={on(g.formats)} testid="filter-{g.label.toLowerCase()}" onclick={() => toggle(g.formats)} />
      {/each}
    </div>
  </section>
  {#if lib.collections.length}
    <section>
      <h3 class="m-caps">Collection</h3>
      <div class="chips">
        {#each lib.collections as c (c.id)}
          <Chip label={c.name} count={c.count} selected={lib.query.collection === c.id} onclick={() => (lib.query.collection = lib.query.collection === c.id ? null : c.id)} />
        {/each}
      </div>
    </section>
  {/if}
</div>

<style>
  .filter { display: flex; flex-direction: column; gap: 20px; padding: 4px var(--gutter) 20px; }
  h3 { margin: 0 0 10px; }
  .chips { display: flex; flex-wrap: wrap; gap: 0 8px; }
</style>
