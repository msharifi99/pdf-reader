<script lang="ts">
  // Settings search results: every section's rows, filtered by the search context; a section shows its name above
  // its matching rows and disappears when none match. CSS does the hiding (rows set `hidden` themselves).
  import EmptyState from '../../ui/EmptyState.svelte';
  import type { SectionInfo } from './sections';

  let { sections }: { sections: SectionInfo[] } = $props();
</script>

<div class="results" data-testid="settings-results">
  {#each sections as sec (sec.id)}
    <section class="sec" data-section={sec.id}>
      <h2 class="head">{sec.label}</h2>
      {#await sec.load() then m}<m.default />{/await}
    </section>
  {/each}
  <div class="none">
    <EmptyState icon="search" title="No settings match" description="Try another word, like “theme”, “font” or “sync”." />
  </div>
</div>

<style>
  .sec { padding-bottom: var(--space-4); }
  .sec:not(:has(:global(.m-row:not([hidden])), :global([data-always]:not([hidden])))) { display: none; }
  .head { margin: var(--space-4) 0 0; font-size: var(--text-lg); font-weight: 600; color: var(--text); }
  /* inside results the section's own groups keep their caps labels; the first one sits close to the name */
  .sec :global(.group:first-of-type) { padding-top: var(--space-2); }
  .results:has(:global(.m-row:not([hidden])), :global([data-always]:not([hidden]))) .none { display: none; }
  .none { padding-top: var(--space-10); }
</style>
