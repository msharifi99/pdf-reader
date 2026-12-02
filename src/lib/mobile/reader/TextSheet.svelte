<script lang="ts">
  // Phone Text sheet (DESIGN.md §5.4.15, mockup phone-typography): half height, no scrim, the page above re-lays out
  // live (that is the preview). Font tiles, size stepper, line spacing, margins, alignment, This book only; More
  // expands to full with paragraph spacing, indent, hyphenation, publisher styles and Pages/Scroll.
  import { untrack } from 'svelte';
  import { BottomSheet, Stepper, type Detent } from '../ui';
  import { Menu, SegmentedControl, Slider, Switch } from '../../ui';
  import IconButton from '../ui/IconButton.svelte';
  import { settings, SETTINGS_DEFAULTS } from '../../stores/settings.svelte';
  import { commands } from '../../commands';
  import { bundledFonts, typographyLimits as L } from '../../design/fonts';
  import { setTypography } from '../../reader/commands.svelte';
  import type { PublisherOverride, TypographyProfile } from '../../engines/types';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  let open = $state(false);
  let detent = $state<Detent>('half');
  $effect(() => {
    const want = r.sheet === 'text';
    untrack(() => {
      open = want;
      if (want) detent = 'half';
    });
  });
  $effect(() => {
    if (!open && r.sheet === 'text') r.sheet = null;
  });

  const t = $derived(s.typography);
  const set = (patch: Partial<TypographyProfile>) => setTypography(s, patch);

  const fonts = [
    { id: 'publisher', label: 'Original', stack: "'Inter Variable', sans-serif" },
    ...bundledFonts.filter((f) => f.category !== 'mono').map((f) => ({ id: f.id, label: f.label.replace(/ 4$/, '').replace(' Hyperlegible', ''), stack: f.stack })),
  ];
  const spacings = [1.4, 1.5, 1.6, 1.8];
  // Phone margins are dp (Narrow 14 · Normal 22 · Wide 32, §2.1); the profile stores % of the page width.
  const width = () => Math.max(320, Math.min(innerWidth, innerHeight));
  const margins = [{ id: 'narrow', dp: 14 }, { id: 'normal', dp: 22 }, { id: 'wide', dp: 32 }];
  const pct = (dp: number) => Math.round((dp / width()) * 1000) / 10;
  const marginNow = $derived(margins.reduce((a, m) => (Math.abs(pct(m.dp) - t.marginX) < Math.abs(pct(a.dp) - t.marginX) ? m : a)).id);

  function toggleOverride(on: boolean) {
    if (on) s.setBookSetting({ typography: $state.snapshot(settings.value.typography) as TypographyProfile });
    else s.setBookSetting({ typography: null });
  }
  const profileName = $derived(s.typographyOverride ? 'This book' : (settings.value.typographyProfiles.find((p) => p.id === settings.value.activeTypographyProfile)?.name ?? 'Default'));
  function pickProfile(id: string | null) {
    const p = settings.value.typographyProfiles.find((x) => x.id === id);
    const profile = structuredClone($state.snapshot(p ? p.profile : settings.value.typography)) as TypographyProfile;
    if (s.typographyOverride) s.setBookSetting({ typography: profile });
    else {
      settings.set('activeTypographyProfile', p ? p.id : null);
      if (p) settings.set('typography', profile);
    }
  }
  const profileItems = $derived([
    { id: 'default', label: 'Default', checked: !settings.value.activeTypographyProfile, onselect: () => pickProfile(null) },
    ...settings.value.typographyProfiles.map((p) => ({ id: p.id, label: p.name, checked: settings.value.activeTypographyProfile === p.id, onselect: () => pickProfile(p.id) })),
  ]);
  function reset() {
    const p = settings.value.typographyProfiles.find((x) => x.id === settings.value.activeTypographyProfile);
    set({ ...(p ? ($state.snapshot(p.profile) as TypographyProfile) : SETTINGS_DEFAULTS.typography) }); // the form's defaults (17 on phones), not the desktop's
  }
  const overrides: { value: PublisherOverride; label: string }[] = [
    { value: 'off', label: 'Keep' },
    { value: 'fonts', label: 'Fonts' },
    { value: 'all', label: 'All' },
  ];
  const scrolledOk = $derived(!!s.handle?.capabilities.flows);
</script>

<BottomSheet bind:open bind:detent detents={['half', 'full']} scrim="none" label="Text" testid="text-sheet">
  {#snippet header()}
    <div class="head">
      <h2>Text</h2>
      <Menu label="Typography profile" items={profileItems} placement="bottom-end">
        {#snippet trigger(attrs)}
          <button {...attrs} class="profile" data-testid="profile-pill">{profileName}<svg viewBox="0 0 20 20" width="16" height="16" aria-hidden="true"><path d="M5 8l5 5 5-5" fill="none" stroke="currentColor" stroke-width="1.5" /></svg></button>
        {/snippet}
      </Menu>
      <IconButton icon="undo" label="Reset text settings" size="row" onclick={reset} />
    </div>
  {/snippet}

  <div class="fonts" role="radiogroup" aria-label="Font" data-no-sheet-drag>
    {#each fonts as f (f.id)}
      <button class="font" role="radio" aria-checked={t.fontFamily === f.id} onclick={() => set({ fontFamily: f.id })} data-font={f.id}>
        <span class="aa" style:font-family={f.stack}>Aa</span>
        <span class="name">{f.label}</span>
      </button>
    {/each}
  </div>

  <div class="rows">
    <div class="row">
      <span>Size</span>
      <Stepper value={t.fontSize} min={L.fontSize.min} max={32} label="Text size" onchange={(v) => set({ fontSize: v })} testid="text-size" />
    </div>
    <div class="row">
      <span>Line spacing</span>
      <div class="seg" role="radiogroup" aria-label="Line spacing">
        {#each spacings as v, i (v)}
          <button role="radio" aria-checked={Math.abs(t.lineHeight - v) < 0.05} aria-label="Line spacing {v}" onclick={() => set({ lineHeight: v })}>
            <svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true">
              {#each [0, 1, 2] as k (k)}<line x1="4" x2={k === 2 ? 15 : 20} y1={12 + (k - 1) * (3 + i)} y2={12 + (k - 1) * (3 + i)} stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />{/each}
            </svg>
          </button>
        {/each}
      </div>
    </div>
    <div class="row">
      <span>Margins</span>
      <div class="seg" role="radiogroup" aria-label="Margins">
        {#each margins as m, i (m.id)}
          <button role="radio" aria-checked={marginNow === m.id} aria-label="{m.id} margins" onclick={() => set({ marginX: pct(m.dp) })}>
            <svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true">
              <rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.5" />
              {#each [9, 12, 15] as y (y)}<line x1={6 + i * 1.5} x2={18 - i * 1.5} y1={y} y2={y} stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />{/each}
            </svg>
          </button>
        {/each}
      </div>
    </div>
    <div class="row">
      <span>Alignment</span>
      <SegmentedControl label="Alignment" options={[{ value: 'start', label: 'Left' }, { value: 'justify', label: 'Justified' }]} value={t.textAlign} onchange={(v) => set({ textAlign: v as 'start' | 'justify' })} />
    </div>
  </div>

  <div class="book">
    <Switch label="This book only" description={s.typographyOverride ? 'On: only this book changes' : 'Off: changes apply to every book'} checked={s.typographyOverride} onchange={toggleOverride} />
    <IconButton icon="more" label="More text settings" size="row" pressed={detent === 'full'} onclick={() => (detent = detent === 'full' ? 'half' : 'full')} data-testid="text-more" />
  </div>

  {#if detent === 'full'}
    <div class="rows more">
      <Slider label="Paragraph spacing" {...L.paragraphSpacing} max={1.5} value={t.paragraphSpacing} format={(v) => `${v.toFixed(1)} em`} oninput={(v) => set({ paragraphSpacing: v })} />
      <div class="row"><Switch label="Indent paragraphs" checked={t.textIndent > 0} onchange={(v) => set({ textIndent: v ? 1.4 : 0 })} /></div>
      <div class="row"><Switch label="Hyphenation" checked={t.hyphenation} onchange={(v) => set({ hyphenation: v })} /></div>
      <div class="row">
        <span>Publisher styles</span>
        <SegmentedControl label="Publisher styles" options={overrides} value={t.overridePublisher} onchange={(v) => set({ overridePublisher: v })} />
      </div>
      {#if scrolledOk}
        <div class="row">
          <span>Layout</span>
          <SegmentedControl
            label="Layout"
            options={[{ value: 'paginated', label: 'Pages' }, { value: 'scrolled', label: 'Scroll' }]}
            value={s.flow}
            onchange={(v) => v !== s.flow && void commands.execute('reader.toggleFlow')}
          />
        </div>
      {/if}
    </div>
  {/if}
</BottomSheet>

<style>
  .head {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 0 8px 8px var(--gutter);
  }
  h2 { flex: 1; margin: 0; font-size: var(--text-lg); font-weight: 600; }
  .profile {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    height: 36px;
    padding: 0 12px 0 16px;
    border: 1px solid var(--border);
    border-radius: var(--radius-full);
    font-size: var(--text-sm);
    font-weight: 500;
  }
  .fonts {
    display: flex;
    gap: 10px;
    overflow-x: auto;
    padding: 4px var(--gutter) 12px;
    scrollbar-width: none;
    touch-action: pan-x;
  }
  .font {
    flex: none;
    width: 84px;
    height: 76px;
    display: grid;
    place-items: center;
    align-content: center;
    gap: 2px;
    border: 1px solid var(--border);
    border-radius: var(--radius-md);
    color: var(--text);
  }
  .font[aria-checked='true'] { border: 2px solid var(--accent); background: var(--accent-soft); }
  .aa { font-size: 26px; line-height: 1.1; }
  .name { font-size: 11px; color: var(--muted); }
  .font[aria-checked='true'] .name { color: var(--text); }
  .rows { display: grid; padding: 0 var(--gutter); }
  .row {
    min-height: 56px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    font-size: var(--text-md);
  }
  .row > :global(label), .row > :global(.switch) { flex: 1; }
  .seg {
    display: flex;
    gap: 2px;
    padding: 2px;
    border-radius: var(--radius-md);
    background: var(--surface-2);
  }
  .seg button {
    width: 44px;
    height: 36px;
    display: grid;
    place-items: center;
    border-radius: 10px;
    color: var(--muted);
  }
  .seg button[aria-checked='true'] { background: var(--selected, var(--hover)); color: var(--text); box-shadow: var(--shadow-1); }
  .book {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-top: 8px;
    padding: 8px 4px 8px var(--gutter);
    border-top: 1px solid var(--border-soft);
  }
  .book > :global(*:first-child) { flex: 1; }
  .more { padding-top: 8px; padding-bottom: 16px; gap: 4px; }
</style>
