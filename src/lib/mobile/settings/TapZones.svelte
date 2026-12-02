<script lang="ts">
  // Tap-zone layouts as small page diagrams (DESIGN.md §5.6 Reading, mockup tablet-settings): back / next areas,
  // the dashed centre that shows the chrome. A radio group; `mirror` swaps the sides in the pictures too.
  import Icon from '../../ui/Icon.svelte';
  import type { MobilePrefs } from '../../stores/settings.svelte';

  type Zones = MobilePrefs['tapZones'];
  let { value, mirror = false, onchange }: { value: Zones; mirror?: boolean; onchange: (v: Zones) => void } = $props();

  const layouts: { id: Zones; label: string }[] = [
    { id: 'edges', label: 'Edges' },
    { id: 'halves', label: 'Halves' },
    { id: 'topBottom', label: 'Top / bottom' },
    { id: 'forward', label: 'Forward only' },
  ];
</script>

<div class="zones" role="radiogroup" aria-label="Tap zones" data-testid="tap-zones">
  {#each layouts as l (l.id)}
    <button class="zone {l.id}" class:mirror role="radio" aria-checked={value === l.id} onclick={() => onchange(l.id)} data-zone={l.id}>
      <span class="d" aria-hidden="true">
        {#if l.id === 'topBottom'}
          <span class="p" style="inset: 0 0 50% 0"><Icon name="chevron-up" size={16} /></span>
          <span class="n" style="inset: 50% 0 0 0"><Icon name="chevron-down" size={16} /></span>
          <span class="c" style="left: 22%; right: 22%; top: 40%; bottom: 40%"></span>
        {:else if l.id === 'forward'}
          <span class="n" style="inset: 0"><Icon name="chevron-right" size={16} /></span>
          <span class="c" style="left: 22%; right: 40%; top: 36%; bottom: 36%"></span>
        {:else}
          {@const w = l.id === 'edges' ? 30 : 50}
          <span class="p" style="inset: 0 {100 - w}% 0 0"><Icon name="chevron-left" size={16} /></span>
          <span class="n" style="inset: 0 0 0 {w}%"><Icon name="chevron-right" size={16} /></span>
          <span class="c" style="left: {l.id === 'edges' ? 30 : 28}%; right: {l.id === 'edges' ? 22 : 28}%; top: 36%; bottom: 36%"></span>
        {/if}
      </span>
      <span class="label">{l.label}</span>
    </button>
  {/each}
</div>

<style>
  .zones { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--space-3); padding: var(--space-3) 0 var(--space-4); }
  :global(html[data-form='tablet']:not([data-window='compact'])) .zones { grid-template-columns: repeat(4, 96px); gap: 14px; }
  .zone { display: flex; flex-direction: column; align-items: stretch; gap: var(--space-2); font-size: var(--text-xs); color: var(--muted); text-align: center; }
  .zone[aria-checked='true'] { color: var(--text); font-weight: 500; }
  .d {
    position: relative;
    aspect-ratio: 96 / 124;
    border-radius: 10px;
    border: 1px solid var(--border);
    background: var(--surface);
    overflow: hidden;
    transition: scale var(--dur-press) var(--ease-out);
  }
  .zone:active .d { scale: 0.97; }
  .zone[aria-checked='true'] .d { border: 2px solid var(--accent); }
  .p, .n { position: absolute; display: grid; place-items: center; color: var(--muted); }
  .p { background: color-mix(in oklab, var(--text) 9%, transparent); }
  .edges .n { padding-left: 40%; }
  .forward .n { padding-left: 50%; }
  .mirror .d { scale: -1 1; }
  .mirror:active .d { scale: -0.97 0.97; }
  .topBottom.mirror .d { scale: 1; }
  .c { position: absolute; border-radius: 6px; border: 1px dashed var(--border-strong); }
</style>
