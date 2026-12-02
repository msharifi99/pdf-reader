<script lang="ts">
  // Top app bar (DESIGN.md §4): 56 + --inset-top, Back, a title (or a two-line title), trailing icon buttons.
  // `large`: the title also sits at --text-2xl on its own 64 dp row under the bar and scrolls away with the content;
  // the bar's own title cross-fades in over the first 48 dp of scroll. Place it first inside the scrolling element.
  import type { Snippet } from 'svelte';
  import IconButton from './IconButton.svelte';

  interface Props {
    title: string;
    /** Second line (12 muted), e.g. the chapter. */
    subtitle?: string;
    /** Shows the Back button. Usually `() => back.handle()`. */
    onback?: () => void;
    large?: boolean;
    /** Replaces the large title row (library greeting with its own layout). */
    largeTitle?: Snippet;
    /** Trailing icon buttons. */
    actions?: Snippet;
    /** The scrolling element (default: the nearest scrollable ancestor). */
    scroller?: HTMLElement;
    testid?: string;
  }
  let { title, subtitle, onback, large = false, largeTitle, actions, scroller, testid = 'app-bar' }: Props = $props();

  let bar: HTMLElement | undefined = $state();
  let scrolled = $state(0);
  const collapse = $derived(large ? Math.min(1, scrolled / 48) : 1);

  function nearestScroller(el: HTMLElement | null | undefined): HTMLElement | null {
    for (let p = el?.parentElement; p; p = p.parentElement) {
      const o = getComputedStyle(p).overflowY;
      if (o === 'auto' || o === 'scroll') return p;
    }
    return null;
  }

  $effect(() => {
    const s = scroller ?? nearestScroller(bar);
    if (!s) return;
    const on = () => (scrolled = s.scrollTop);
    on();
    s.addEventListener('scroll', on, { passive: true });
    return () => s.removeEventListener('scroll', on);
  });
</script>

<div class="bar" class:edge={collapse >= 1 && scrolled > 0} bind:this={bar} data-testid={testid}>
  {#if onback}<IconButton icon="back" label="Back" strong onclick={onback} data-testid="{testid}-back" />{:else}<span class="pad"></span>{/if}
  <div class="titles" style:opacity={collapse} aria-hidden={large && collapse < 0.5 ? 'true' : undefined}>
    <div class="title">{title}</div>
    {#if subtitle}<div class="sub">{subtitle}</div>{/if}
  </div>
  {#if actions}<div class="actions">{@render actions()}</div>{/if}
</div>
{#if large}
  <div class="large" style:opacity={1 - collapse}>
    {#if largeTitle}{@render largeTitle()}{:else}<h1>{title}</h1>{/if}
  </div>
{/if}

<style>
  .bar {
    position: sticky;
    top: 0;
    z-index: 5;
    height: calc(var(--appbar-h) + var(--inset-top));
    padding: var(--inset-top) calc(4px + var(--inset-right)) 0 calc(4px + var(--inset-left));
    display: flex;
    align-items: center;
    background: var(--bg);
    border-bottom: 1px solid transparent;
    transition: border-color var(--dur-fast) var(--ease-out);
  }
  .bar.edge { border-bottom-color: var(--border-soft); }
  .pad { width: calc(var(--gutter) - 4px); flex: none; }
  .titles { flex: 1; min-width: 0; padding-right: var(--space-2); }
  .title {
    font-size: var(--text-lg);
    font-weight: 600;
    line-height: 1.2;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .titles:has(.sub) .title { font-size: var(--text-md); }
  .sub { font-size: var(--text-xs); color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .actions { display: flex; align-items: center; flex: none; }
  .large { padding: 0 calc(var(--gutter) + var(--inset-right)) 0 calc(var(--gutter) + var(--inset-left)); min-height: 64px; display: flex; align-items: center; }
  h1 { margin: 0; font-size: var(--text-2xl); font-weight: 600; line-height: 1.2; letter-spacing: -0.01em; }
</style>
