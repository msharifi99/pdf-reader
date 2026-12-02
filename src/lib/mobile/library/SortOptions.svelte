<script lang="ts" module>
  export const SORTS = [
    { id: 'recent', label: 'Recently read', short: 'Recent' },
    { id: 'added', label: 'Recently added', short: 'Added' },
    { id: 'title', label: 'Title', short: 'Title' },
    { id: 'author', label: 'Author', short: 'Author' },
    { id: 'progress', label: 'Progress', short: 'Progress' },
  ] as const;
</script>

<script lang="ts">
  // "Sort by" (DESIGN.md §5.1.2): radio rows; choosing applies immediately (the caller closes the sheet / popover).
  import { Icon } from '../../ui';
  import { setPrefs } from '../../library/library.svelte';
  import { settings } from '../../stores/settings.svelte';
  import { ListRow } from '../ui';

  let { onpick }: { onpick?: () => void } = $props();
  const current = $derived(settings.value.library.sort);
</script>

<div role="radiogroup" aria-label="Sort by" data-testid="sort-options">
  {#each SORTS as s (s.id)}
    <ListRow label={s.label} testid="sort-{s.id}" onclick={() => (setPrefs({ sort: s.id, reverse: false }), onpick?.())}>
      {#snippet trailing()}<span class="check" role="radio" aria-checked={current === s.id}>{#if current === s.id}<Icon name="check" size={20} />{/if}</span>{/snippet}
    </ListRow>
  {/each}
</div>

<style>
  .check { display: grid; width: 20px; color: var(--accent); }
</style>
