<script lang="ts">
  // Pull to sync (DESIGN.md §4 PullToSync): the scrolling element itself. At the top, a pull down shows the `sync`
  // icon turning with the distance; released past 72 dp it runs `onrefresh` and keeps turning until that settles.
  // No Material spinner. With `enabled` false it is a plain scroller.
  import type { Snippet } from 'svelte';
  import Icon from '../../ui/Icon.svelte';
  import { drag } from './gestures';
  import { reducedMotion } from '../../design/motion';

  interface Props {
    enabled?: boolean;
    onrefresh: () => unknown;
    children: Snippet;
    /** Bind to read the scroller (AppBar, scroll restore). */
    el?: HTMLElement;
    testid?: string;
  }
  let { enabled = true, onrefresh, children, el = $bindable(), testid = 'pull-scroller' }: Props = $props();

  const THRESHOLD = 72;
  let pull = $state(0);
  let busy = $state(false);
  let settling = $state(false);
  let atTop = $state(true);

  const opts = $derived({
    axis: 'y' as const,
    disabled: !enabled || busy,
    start: ({ dy }: { dy: number }) => atTop && dy > 0,
    move: ({ dy }: { dy: number }) => {
      settling = false;
      pull = Math.max(0, Math.min(THRESHOLD * 1.6, dy * 0.5));
    },
    end: async ({ cancelled }: { cancelled: boolean }) => {
      settling = true;
      if (cancelled || pull < THRESHOLD) return void (pull = 0);
      busy = true;
      pull = THRESHOLD * 0.75;
      try {
        await onrefresh();
      } finally {
        busy = false;
        pull = 0;
      }
    },
  });
</script>

<div
  class="scroller"
  bind:this={el}
  data-testid={testid}
  style:touch-action={enabled && atTop ? 'pan-x pan-down' : 'pan-x pan-y'}
  onscroll={() => (atTop = (el?.scrollTop ?? 0) <= 0)}
  use:drag={opts}
>
  {#if enabled}
    <div
      class="indicator"
      class:busy
      class:settling
      style:transform="translate(-50%, {pull - 44}px)"
      style:opacity={Math.min(1, pull / THRESHOLD)}
      aria-hidden={!busy}
      role="status"
      aria-label={busy ? 'Syncing' : undefined}
    >
      <span style:rotate={reducedMotion() ? '0deg' : `${pull * 4}deg`}><Icon name="sync" size={20} /></span>
    </div>
  {/if}
  {@render children()}
</div>

<style>
  .scroller {
    position: relative;
    height: 100%;
    overflow-y: auto;
    overscroll-behavior-y: contain;
  }
  .indicator {
    position: absolute;
    top: 0;
    left: 50%;
    z-index: 6;
    width: 40px;
    height: 40px;
    display: grid;
    place-items: center;
    border-radius: 50%;
    background: var(--surface);
    color: var(--accent);
    box-shadow: var(--shadow-2);
    pointer-events: none;
  }
  .settling { transition: transform 200ms var(--ease-out), opacity 200ms var(--ease-out); }
  .busy span { animation: spin 1.2s linear infinite; }
  @keyframes spin { to { transform: rotate(360deg); } }
  @media (prefers-reduced-motion: reduce) { .busy span { animation: none; } }
</style>
