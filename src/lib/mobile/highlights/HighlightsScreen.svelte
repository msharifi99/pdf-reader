<script lang="ts">
  // PLACEHOLDER (M2). Owner: M5 (settings + highlights + sync). DESIGN.md §5.5: large title + export, search field,
  // filter chips, cards grouped by book; tablet expanded = master-detail (books 320 + cards).
  import { AppBar } from '../ui';
  import EmptyState from '../../ui/EmptyState.svelte';
</script>

<section class="screen" data-testid="mobile-highlights">
  <AppBar title="Highlights" large />
  <div class="empty">
    <EmptyState icon="highlight" title="No highlights yet" description="Long-press any word to start one." />
  </div>
</section>

<style>
  .screen { height: 100%; overflow-y: auto; padding-bottom: var(--content-bottom, 0px); }
  .empty { padding: var(--space-10) var(--gutter); }
</style>
