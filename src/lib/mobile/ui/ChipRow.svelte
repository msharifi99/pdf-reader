<script lang="ts">
  // A row of chips that scrolls sideways (never wraps), with a 16 dp fade at the trailing edge while more follow.
  import type { Snippet } from 'svelte';
  let { children, label }: { children: Snippet; label?: string } = $props();
  let el: HTMLElement | undefined = $state();
  let more = $state(false);
  const check = () => {
    if (el) more = el.scrollLeft + el.clientWidth < el.scrollWidth - 1;
  };
  $effect(() => {
    if (!el) return;
    check();
    const ro = new ResizeObserver(check);
    ro.observe(el);
    return () => ro.disconnect();
  });
</script>

<div class="row" class:more bind:this={el} onscroll={check} role="group" aria-label={label}>{@render children()}</div>

<style>
  .row {
    display: flex;
    gap: 8px;
    overflow-x: auto;
    overflow-y: hidden;
    padding: 8px var(--gutter);
    scrollbar-width: none;
    overscroll-behavior-x: contain;
  }
  .row::-webkit-scrollbar { display: none; }
  .more { mask-image: linear-gradient(to left, transparent, #000 16px); }
</style>
