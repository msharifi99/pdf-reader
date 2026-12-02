<script lang="ts">
  // PLACEHOLDER (M2). Owner: M3 (library + search). DESIGN.md §5.2: search field app bar, recent queries, grouped
  // results (books, highlights, in books), index status. Re-tapping the tab focuses the field: use onReselect('search').
  import { onMount } from 'svelte';
  import { onReselect } from '../nav.svelte';
  import { AppBar } from '../ui';
  import EmptyState from '../../ui/EmptyState.svelte';

  let el: HTMLElement | undefined = $state();
  onMount(() => onReselect('search', () => el?.scrollTo({ top: 0 })));
</script>

<section class="screen" bind:this={el} data-testid="mobile-search">
  <AppBar title="Search" />
  <div class="empty">
    <EmptyState icon="search" title="Search" description="Titles, authors, highlights and text." />
  </div>
</section>

<style>
  .screen { height: 100%; overflow-y: auto; padding-bottom: var(--content-bottom, 0px); }
  .empty { padding: var(--space-10) var(--gutter); }
</style>
