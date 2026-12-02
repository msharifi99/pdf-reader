<script lang="ts">
  // A titled group of settings rows (caps label). Hides itself when a search left none of its rows visible;
  // content that should never hide (a preview, a tile grid) carries `data-always` or is a row itself.
  import type { Snippet } from 'svelte';
  let { title, children, testid }: { title?: string; children: Snippet; testid?: string } = $props();
</script>

<section class="group" data-testid={testid}>
  {#if title}<h3 class="m-caps">{title}</h3>{/if}
  {@render children()}
</section>

<style>
  .group { padding-top: var(--space-6); }
  .group:first-child { padding-top: var(--space-2); }
  .group:not(:has(:global(.m-row:not([hidden])), :global([data-always]:not([hidden])))) { display: none; }
  h3 { margin: 0 0 var(--space-1); }
</style>
