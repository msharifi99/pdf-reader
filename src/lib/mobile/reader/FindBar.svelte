<script lang="ts">
  // Phone find bar (DESIGN.md §5.4.11): docked at the bottom while you read the results: previous · "3 of 23" · next ·
  // the query (tap: the results again) · close. A back layer (MobileReader pushes it).
  import { IconButton } from '../ui';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const f = $derived(r.find);
  function close() {
    r.findBar = false;
    f.close();
  }
</script>

<div class="bar" role="search" aria-label="Find in book" data-testid="find-bar">
  <IconButton icon="chevron-left" label="Previous match" disabled={!f.hits.length} onclick={() => f.step(-1)} />
  <span class="count" aria-live="polite" data-testid="find-count">{f.hits.length ? `${f.index + 1} of ${f.hits.length}` : '0 of 0'}</span>
  <IconButton icon="chevron-right" label="Next match" disabled={!f.hits.length} onclick={() => f.step(1)} />
  <button class="query" onclick={() => ((r.findBar = false), (r.sheet = 'search'))} data-testid="find-query">{f.query}</button>
  <IconButton icon="close" label="Close search" onclick={close} />
</div>

<style>
  .bar {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    z-index: var(--z-chrome);
    display: flex;
    align-items: center;
    height: calc(56px + var(--inset-bottom));
    padding: 0 calc(4px + var(--inset-right)) var(--inset-bottom) calc(4px + var(--inset-left));
    background: var(--bg);
    border-top: 1px solid var(--border-soft);
    animation: in 160ms var(--ease-out);
  }
  @keyframes in {
    from { opacity: 0; translate: 0 8px; }
  }
  .count { min-width: 64px; text-align: center; font-size: var(--text-sm); font-variant-numeric: tabular-nums; }
  .query {
    flex: 1;
    min-width: 0;
    height: 48px;
    padding: 0 8px;
    text-align: left;
    color: var(--muted);
    font-size: var(--text-sm);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
</style>
