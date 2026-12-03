<script lang="ts">
  // Auto-scroll mini player (DESIGN.md §5.4.18): slower · speed · faster · close (a touch on the page pauses it). The desktop ReadingTools
  // does the scrolling; a touch on the page pauses it for a moment.
  import IconButton from '../ui/IconButton.svelte';
  import { commands } from '../../commands';
  import { settings } from '../../stores/settings.svelte';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const t = $derived(r.tools);
  const run = (id: string) => () => void commands.execute(id);
  const label = $derived(t.scrolled ? `${settings.value.reader.autoScrollSpeed}` : `${settings.value.reader.autoTurnSeconds} s`);
</script>

{#if t.auto !== 'off'}
  <div class="pill" role="group" aria-label="Auto-scroll" data-testid="auto-scroll-pill">
    <IconButton icon="minus" label="Slower" strong onclick={run('reader.autoScrollSlower')} />
    <span class="v">{label}</span>
    <IconButton icon="plus" label="Faster" strong onclick={run('reader.autoScrollFaster')} />
    <IconButton icon="close" label="Stop auto-scroll" onclick={run('reader.toggleAutoScroll')} />
  </div>
{/if}

<style>
  .pill {
    position: absolute;
    left: 50%;
    bottom: calc(var(--status-h) + 16px);
    translate: -50% 0;
    z-index: var(--z-chrome);
    display: flex;
    align-items: center;
    height: 56px;
    padding: 0 4px;
    background: var(--flyout-bg); /* opaque: it floats over text, which must not ghost through (§5.4.17) */
    border: 1px solid var(--border);
    border-radius: var(--radius-full);
    box-shadow: var(--shadow-3);
  }
  .v { min-width: 40px; text-align: center; font-size: var(--text-sm); font-weight: 600; font-variant-numeric: tabular-nums; }
</style>
