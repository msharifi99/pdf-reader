<script lang="ts">
  // Theme tiles, "Follow system", and Page Tint for PDFs and comics (DESIGN.md §5.4.16). Phone: inside the Theme
  // sheet; tablet: inside the Theme popover. Theme changes cross-fade (the theme manager), the page included.
  import { Switch, SegmentedControl, Slider } from '../../ui';
  import Icon from '../../ui/Icon.svelte';
  import { platform } from '../../platform';
  import { prefs, setPref } from './native';
  import ThemeCard from '../../settings/ThemeCard.svelte';
  import { settings } from '../../stores/settings.svelte';
  import { activeTheme, allThemes, setTheme } from '../../shell/theme.svelte';
  import { commands } from '../../commands';
  import type { PageTint } from '../../engines/types';
  import type { ReaderCtx } from './state.svelte';

  // wrap: the tablet popover lays the tiles out in a grid (no sideways scrolling in a 400 dp popover)
  let { r, wrap = false }: { r: ReaderCtx; wrap?: boolean } = $props();
  const s = $derived(r.session);
  const themes = $derived(allThemes());
  const current = $derived(activeTheme());
  const follow = $derived(settings.value.followSystem);
  const name = (id: string) => themes.find((t) => t.id === id)?.name ?? id;

  function pick(id: string) {
    if (follow) settings.set('followSystem', false); // picking a tile is a choice: stop following (§5.4.16)
    setTheme(id);
  }
  const bright = $derived(prefs().brightness);
  let level = $state(prefs().brightness ?? 0.6);
  const tints: { value: PageTint; label: string }[] = [
    { value: 'smart', label: 'Smart' },
    { value: 'invert', label: 'Invert' },
    { value: 'original', label: 'Original' },
  ];
</script>

<div class="theme" data-testid="theme-options">
  <div class="tiles" class:wrap role="radiogroup" aria-label="Theme" data-no-sheet-drag>
    {#each themes as t (t.id)}
      <div class="tile"><ThemeCard theme={t} selected={t.id === current.id} onselect={() => pick(t.id)} /></div>
    {/each}
  </div>
  {#if platform.form !== 'desktop'}
    <div class="row bright" class:auto={bright === null} data-testid="reader-brightness">
      <Icon name="brightness" size={20} />
      <Slider label="Brightness" hideLabel showValue={false} min={0.05} max={1} step={0.01} format={(v) => `${Math.round(v * 100)}%`} bind:value={level} oninput={(v) => setPref('brightness', v)} />
      <button class="sys" type="button" aria-pressed={bright === null} onclick={() => setPref('brightness', null)}>Auto</button>
    </div>
  {/if}
  <div class="row">
    <Switch
      label="Follow system"
      description="Light: {name(settings.value.lightTheme)} · Dark: {name(settings.value.darkTheme)}"
      checked={follow}
      onchange={(v) => settings.set('followSystem', v)}
    />
  </div>
  {#if s.handle?.capabilities.pageTint}
    <div class="row">
      <span>Page tint</span>
      <SegmentedControl label="Page tint" options={tints} value={s.pageTint} onchange={(v) => void commands.execute(`reader.pageTint.${v}`)} />
    </div>
  {/if}
</div>

<style>
  .theme { display: grid; gap: 4px; padding-bottom: 12px; }
  .tiles {
    display: flex;
    gap: 12px;
    overflow-x: auto;
    padding: 4px var(--gutter) 12px;
    scrollbar-width: none;
    touch-action: pan-x;
  }
  .tile { flex: none; width: 112px; }
  .tiles.wrap { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); row-gap: 16px; overflow: visible; touch-action: auto; }
  .wrap .tile { width: auto; }
  .row {
    min-height: 56px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    padding: 0 var(--gutter);
    font-size: var(--text-md);
  }
  .row > :global(*:first-child) { flex: 1; }
  /* brightness: a 20 dp glyph, the slider takes the line, Auto at the end */
  .bright { gap: 12px; }
  .bright > :global(svg:first-child) { flex: none; color: var(--muted); }
  .bright > :global(.slider) { flex: 1; min-width: 0; transition: opacity var(--dur-fast) var(--ease-out); }
  .auto > :global(.slider) { opacity: 0.5; } /* the system is in charge until the slider moves */
  /* a chip (§4): 32 tall, 48 hit, accent-soft when it is the one in charge */
  .sys { flex: none; position: relative; height: var(--control-sm); padding: 0 14px; border-radius: var(--radius-full); box-shadow: inset 0 0 0 1px var(--border); font-size: var(--text-sm); font-weight: 500; color: var(--muted); }
  .sys::before { content: ''; position: absolute; inset: -8px 0; }
  .sys[aria-pressed='true'] { background: var(--accent-soft); box-shadow: none; color: var(--text); }
</style>
