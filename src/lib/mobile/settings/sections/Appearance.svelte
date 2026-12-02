<script lang="ts">
  // Appearance: theme tiles (+ custom themes and "New theme"), follow the system dark theme with its light/dark
  // choices, page tint for new PDFs and comics, reader brightness, reduce motion. Same settings and theme manager as
  // the desktop section; the theme editor is a pushed screen on phones and a dialog on tablets.
  import { Dialog, SegmentedControl, Slider, Switch } from '../../../ui';
  import Icon from '../../../ui/Icon.svelte';
  import { settings, type CustomThemeSeed, type PageTint } from '../../../stores/settings.svelte';
  import { activeTheme, allThemes, setTheme } from '../../../shell/theme.svelte';
  import type { AppTheme } from '../../../design/themes';
  import ThemeCard from '../../../settings/ThemeCard.svelte';
  import ThemeEditor from '../../../settings/ThemeEditor.svelte';
  import { useSearch } from '../../../settings/search.svelte';
  import { wide } from '../../../platform';
  import { pushScreen } from '../../nav.svelte';
  import Group from '../Group.svelte';
  import Row from '../Row.svelte';
  import Picker from '../Picker.svelte';

  const search = useSearch();
  const s = $derived(settings.value);
  const m = $derived(s.mobile);
  const themes = $derived(allThemes());
  const current = $derived(activeTheme());

  function pick(t: AppTheme) {
    // following the system: a tile fills the light or dark slot instead of switching follow off (as on desktop)
    if (s.followSystem) settings.set(t.dark ? 'darkTheme' : 'lightTheme', t.id);
    else setTheme(t.id);
  }
  const tagFor = (t: AppTheme) => (!s.followSystem ? undefined : t.id === s.lightTheme ? 'Light' : t.id === s.darkTheme ? 'Dark' : undefined);
  const isSelected = (t: AppTheme) => (s.followSystem ? t.id === s.lightTheme || t.id === s.darkTheme : t.id === current.id);

  let dialog = $state<{ base: AppTheme; editing?: CustomThemeSeed } | null>(null);
  const dialogOpen = {
    get value() { return dialog !== null; },
    set value(v: boolean) { if (!v) dialog = null; },
  };
  function edit(base: AppTheme, editing?: CustomThemeSeed) {
    if (wide()) dialog = { base, editing };
    else pushScreen('settings:theme', () => import('../ThemeEditorScreen.svelte'), { base, editing });
  }

  const tints: { value: PageTint; label: string }[] = [
    { value: 'smart', label: 'Smart' },
    { value: 'invert', label: 'Invert' },
    { value: 'original', label: 'Original' },
  ];
  const setMobile = <K extends keyof typeof m>(k: K, v: (typeof m)[K]) => settings.update('mobile', (x) => ({ ...x, [k]: v }));
  // svelte-ignore state_referenced_locally (local slider value; written back on input)
  let level = $state(m.brightness ?? 0.6);
</script>

<Group title="Theme">
  <div class="themes" role="radiogroup" aria-label="Theme" data-always hidden={!search.matches('theme colour color dark light solarized sepia oled black custom new')}>
    {#each themes as t (t.id)}
      <ThemeCard theme={t} selected={isSelected(t)} tag={tagFor(t)} onselect={() => pick(t)} onedit={t.builtin ? undefined : () => edit(t, s.customThemes.find((c) => c.id === t.id))} />
    {/each}
    <button class="new" onclick={() => edit(current)} data-testid="new-theme">
      <span class="plus"><Icon name="plus" size={20} /></span>
      <span class="name">New theme</span>
    </button>
  </div>
  <Row label="Follow the system dark theme" description="Switch between a light and a dark theme with Android’s dark theme." keywords="system auto automatic night day">
    <Switch label="Follow the system dark theme" hideLabel checked={s.followSystem} onchange={(v) => settings.set('followSystem', v)} />
  </Row>
  {#if s.followSystem}
    <Picker label="Light theme" description="While Android is in light mode." keywords="day" options={themes.filter((t) => !t.dark).map((t) => ({ value: t.id, label: t.name }))} value={s.lightTheme} onchange={(v) => settings.set('lightTheme', v)} testid="light-theme" />
    <Picker label="Dark theme" description="While Android’s dark theme is on." keywords="night" options={themes.filter((t) => t.dark).map((t) => ({ value: t.id, label: t.name }))} value={s.darkTheme} onchange={(v) => settings.set('darkTheme', v)} testid="dark-theme" />
  {/if}
</Group>

<Group title="Pages">
  <Row label="Page tint for new PDFs and comics" description="Smart matches the theme but keeps photos natural. Each book can change it." keywords="invert pdf comic recolour" block>
    <SegmentedControl label="Page tint" options={tints} value={s.pageTint} onchange={(v) => settings.set('pageTint', v)} />
  </Row>
  <Row label="Reader brightness" description={m.brightness === null ? 'Follows the system brightness.' : 'Only while a book is open.'} keywords="dim light screen" block>
    <SegmentedControl
      label="Reader brightness"
      options={[{ value: 'system', label: 'System' }, { value: 'custom', label: 'Custom' }]}
      value={m.brightness === null ? 'system' : 'custom'}
      onchange={(v) => setMobile('brightness', v === 'system' ? null : level)}
    />
  </Row>
  {#if m.brightness !== null}
    <div class="slider" data-always hidden={!search.matches('reader brightness dim light screen')}>
      <Icon name="brightness" size={20} />
      <Slider label="Brightness" hideLabel min={0.05} max={1} step={0.01} bind:value={level} oninput={(v) => setMobile('brightness', v)} />
    </div>
  {/if}
</Group>

<Group title="Motion">
  <Row label="Reduce motion" description="Quire also follows Android’s Remove animations." keywords="animation accessibility">
    <Switch label="Reduce motion" hideLabel checked={s.reduceMotion} onchange={(v) => settings.set('reduceMotion', v)} />
  </Row>
</Group>

<Dialog bind:open={dialogOpen.value} size="lg" title={dialog?.editing ? `Edit “${dialog.editing.name}”` : 'New theme'}>
  {#if dialog}<ThemeEditor base={dialog.base} editing={dialog.editing} onclose={() => (dialog = null)} />{/if}
</Dialog>

<style>
  .themes { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--space-5) var(--space-3); padding: var(--space-3) 0 var(--space-4); }
  :global(html[data-form='tablet']:not([data-window='compact'])) .themes { grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--space-5) var(--space-4); }
  .themes[hidden] { display: none; }
  /* touch: a custom theme's edit button is always there (the desktop shows it on hover) */
  .themes :global(.edit) { opacity: 1; width: 32px; height: 32px; }
  .themes :global(.name) { font-size: var(--text-sm); }
  .new { display: flex; flex-direction: column; gap: var(--space-2); text-align: left; }
  .new .plus { display: grid; place-items: center; aspect-ratio: 3 / 2; border-radius: var(--radius-md); border: 1px dashed var(--border-strong); color: var(--muted); }
  .new:active .plus { background: var(--pressed); }
  .new .name { font-size: var(--text-sm); font-weight: 500; color: var(--muted); }
  .slider { display: flex; align-items: center; gap: var(--space-3); padding: 0 0 var(--space-4); color: var(--muted); }
  .slider[hidden] { display: none; }
  .slider > :global(:last-child) { flex: 1; }
</style>
