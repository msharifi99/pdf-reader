<script lang="ts">
  // Phone in-book search (DESIGN.md §5.4.11): a full-height sheet with the field on top (IME "Search") and the results
  // below. Picking a result goes there and leaves the find bar docked at the bottom (FindBar).
  import { untrack } from 'svelte';
  import { BottomSheet } from '../ui';
  import { SearchField } from '../../ui';
  import type { ReaderCtx } from './state.svelte';
  import SearchResults from './SearchResults.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const f = $derived(r.find);
  let open = $state(false);
  let picked = false;
  $effect(() => {
    const want = r.sheet === 'search';
    untrack(() => {
      open = want;
      if (want) picked = false;
    });
  });
  $effect(() => {
    if (!open && r.sheet === 'search') {
      r.sheet = null;
      if (!picked) f.close(); // closed without picking: the search is over
    }
  });

  // search as you type (FindState debounces and aborts the previous run)
  $effect(() => {
    const q = f.query;
    if (open) untrack(() => void f.run(q));
  });

  function pick(i: number) {
    picked = true;
    r.findBar = true;
    open = false;
    void f.select(i);
  }
</script>

<BottomSheet bind:open detents={['full']} label="Search in book" testid="search-sheet">
  {#snippet header()}
    <div class="field">
      <SearchField bind:value={f.query} label="Search in book" placeholder="Search in book" autofocus onsubmit={() => void f.run(f.query, 0)} />
    </div>
  {/snippet}
  <SearchResults {r} onpick={pick} />
</BottomSheet>

<style>
  .field { padding: 0 var(--gutter) 8px; }
  .field :global(input) { font-size: var(--text-md); }
</style>
