<script lang="ts">
  // Theme tiles, "Follow system", and Page Tint for PDFs and comics (DESIGN.md §5.4.16). Phone: inside the Theme
  // sheet; tablet: inside the Theme popover. Theme changes cross-fade (the theme manager), the page included.
  import { Switch, SegmentedControl } from '../../ui';
  import ThemeCard from '../../settings/ThemeCard.svelte';
  import { settings } from '../../stores/settings.svelte';
  import { activeTheme, allThemes, setTheme } from '../../shell/theme.svelte';
  import { commands } from '../../commands';
  import type { PageTint } from '../../engines/types';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  const themes = $derived(allThemes());
  const current = $derived(activeTheme());
  const follow = $derived(settings.value.followSystem);
  const name = (id: string) => themes.find((t) => t.id === id)?.name ?? id;

  function pick(id: string) {
    if (follow) settings.set('followSystem', false); // picking a tile is a choice: stop following (§5.4.16)
    setTheme(id);
  }
  const tints: { value: PageTint; label: string }[] = [
    { value: 'smart', label: 'Smart' },
    { value: 'invert', label: 'Invert' },
    { value: 'original', label: 'Original' },
  ];
</script>

<div class="theme" data-testid="theme-options">
  <div class="tiles" role="radiogroup" aria-label="Theme" data-no-sheet-drag>
    {#each themes as t (t.id)}
      <div class="tile"><ThemeCard theme={t} selected={t.id === current.id} onselect={() => pick(t.id)} /></div>
    {/each}
  </div>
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
</style>
