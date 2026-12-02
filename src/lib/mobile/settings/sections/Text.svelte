<script lang="ts">
  // Text (DESIGN.md §5.6): the default Typography Profile with a live preview at the top, then named profiles.
  // Same settings (`typography`, `typographyProfiles`, `activeTypographyProfile`) and rules as the desktop section:
  // editing while a named profile is active keeps that profile in step.
  import { Button, Dialog, SegmentedControl, Slider, Switch, TextField } from '../../../ui';
  import Icon from '../../../ui/Icon.svelte';
  import { bundledFonts, typographyLimits as L, typographyStyle } from '../../../design/fonts';
  import type { PublisherOverride, TypographyProfile } from '../../../engines/types';
  import { settings, SETTINGS_DEFAULTS } from '../../../stores/settings.svelte';
  import { useSearch } from '../../../settings/search.svelte';
  import { wide } from '../../../platform';
  import { Stepper } from '../../ui';
  import Group from '../Group.svelte';
  import Row from '../Row.svelte';
  import Picker from '../Picker.svelte';

  const search = useSearch();
  const s = $derived(settings.value);
  const t = $derived(s.typography);
  const active = $derived(s.typographyProfiles.find((p) => p.id === s.activeTypographyProfile) ?? null);

  function set<K extends keyof TypographyProfile>(key: K, v: TypographyProfile[K]) {
    const next = { ...$state.snapshot(settings.value.typography), [key]: v };
    settings.set('typography', next);
    const id = settings.value.activeTypographyProfile;
    if (id) settings.update('typographyProfiles', (list) => list.map((p) => (p.id === id ? { ...p, profile: next } : p)));
  }
  function switchTo(id: string | null) {
    const p = s.typographyProfiles.find((x) => x.id === id);
    settings.set('activeTypographyProfile', p ? p.id : null);
    settings.set('typography', structuredClone(p ? $state.snapshot(p.profile) : SETTINGS_DEFAULTS.typography));
  }

  let naming = $state<{ mode: 'new' | 'rename'; name: string } | null>(null);
  let confirmDelete = $state(false);
  const namingOpen = {
    get value() { return naming !== null; },
    set value(v: boolean) { if (!v) naming = null; },
  };
  function commitName() {
    const name = naming?.name.trim();
    if (!naming || !name) return;
    if (naming.mode === 'new') {
      const id = `tp-${Date.now().toString(36)}`;
      settings.update('typographyProfiles', (l) => [...l, { id, name, profile: $state.snapshot(settings.value.typography) }]);
      settings.set('activeTypographyProfile', id);
    } else if (active) {
      const id = active.id;
      settings.update('typographyProfiles', (l) => l.map((p) => (p.id === id ? { ...p, name } : p)));
    }
    naming = null;
  }
  function deleteActive() {
    if (!active) return;
    const id = active.id;
    settings.update('typographyProfiles', (l) => l.filter((p) => p.id !== id));
    settings.set('activeTypographyProfile', null);
    confirmDelete = false;
  }

  const fontOptions = bundledFonts.map((f) => ({ value: f.id, label: f.label }));
  const fontLabel = $derived(bundledFonts.find((f) => f.id === t.fontFamily)?.label ?? t.fontFamily);
  const overrides: { value: PublisherOverride; label: string }[] = [
    { value: 'off', label: 'Keep' },
    { value: 'fonts', label: 'Fonts' },
    { value: 'all', label: 'Everything' },
  ];
  const preview = $derived(typographyStyle({ ...t, marginX: 0 }));
</script>

<div class="preview" style={preview} data-testid="typography-preview" data-always hidden={!search.matches('text font typography preview size')}>
  <p class="chapter">Chapter one</p>
  <h4>The Lamplighter’s Year</h4>
  <p>Every evening at a quarter past six, Ilse climbed the hill with her ladder and her small brass key, and the street came on behind her one window at a time.</p>
  <p>She liked the hour between lamps best: the light not yet lit, the light just left, and the long blue walk in the middle.</p>
</div>
<p class="caption" data-always hidden={!search.matches('text font typography preview size')}>{fontLabel} · {t.fontSize} · {t.lineHeight.toFixed(2)}{active ? ` · ${active.name}` : ''}</p>

<Group title="Text">
  <Picker label="Font" keywords="typeface family serif sans" options={fontOptions} value={t.fontFamily} onchange={(v) => set('fontFamily', v)} testid="font" />
  <Row label="Size" keywords="font size text bigger smaller">
    <Stepper label="Text size" value={t.fontSize} min={L.fontSize.min} max={L.fontSize.max} onchange={(v) => set('fontSize', v)} testid="text-size" />
  </Row>
  <Row label="Line spacing" keywords="line height leading" block>
    <Slider label="Line spacing" hideLabel {...L.lineHeight} value={t.lineHeight} format={(v) => v.toFixed(2)} showValue oninput={(v) => set('lineHeight', v)} />
  </Row>
  <Row label="Paragraph spacing" keywords="gap between paragraphs" block>
    <Slider label="Paragraph spacing" hideLabel {...L.paragraphSpacing} value={t.paragraphSpacing} format={(v) => `${v.toFixed(1)} em`} showValue oninput={(v) => set('paragraphSpacing', v)} />
  </Row>
  <Row label="Indent" description="The first line of each paragraph." keywords="indent paragraph first line" block>
    <Slider label="Indent" hideLabel {...L.textIndent} value={t.textIndent} format={(v) => `${v.toFixed(2)} em`} showValue oninput={(v) => set('textIndent', v)} />
  </Row>
  <Row label="Alignment" keywords="justify left ragged">
    <SegmentedControl label="Alignment" options={[{ value: 'start', label: 'Left' }, { value: 'justify', label: 'Justified' }]} value={t.textAlign} onchange={(v) => set('textAlign', v)} />
  </Row>
  <Row label="Hyphenation" description="Break long words at line ends." keywords="hyphen">
    <Switch label="Hyphenation" hideLabel checked={t.hyphenation} onchange={(v) => set('hyphenation', v)} />
  </Row>
  <Row label="Publisher styles" description="Replace the book’s own fonts, or all of its styling, with yours." keywords="override css epub" block>
    <SegmentedControl label="Publisher styles" options={overrides} value={t.overridePublisher} onchange={(v) => set('overridePublisher', v)} />
  </Row>
  {#if wide()}
    <Row label="Line width" description="The longest a line may get." keywords="measure max width characters" block>
      <Slider label="Line width" hideLabel {...L.maxLineWidth} value={t.maxLineWidth} format={(v) => `${v} ch`} showValue oninput={(v) => set('maxLineWidth', v)} />
    </Row>
  {/if}
  <Row label="Restore defaults" keywords="reset typography" onclick={() => settings.set('typography', structuredClone(SETTINGS_DEFAULTS.typography))} testid="typography-reset">
    <Icon name="undo" size={20} class="muted" />
  </Row>
</Group>

<Group title="Profiles">
  <Row label="Default" description="Quire’s own setting for new books." keywords="typography profile" onclick={() => switchTo(null)} testid="profile-default">
    {#if !active}<Icon name="check" size={20} class="on" />{/if}
  </Row>
  {#each s.typographyProfiles as p (p.id)}
    <Row label={p.name} description="{bundledFonts.find((f) => f.id === p.profile.fontFamily)?.label ?? p.profile.fontFamily} · {p.profile.fontSize}" keywords="typography profile" onclick={() => switchTo(p.id)}>
      {#if active?.id === p.id}<Icon name="check" size={20} class="on" />{/if}
    </Row>
  {/each}
  <div class="actions" data-always hidden={!search.matches('typography profile save rename delete')}>
    <Button variant="secondary" icon="plus" onclick={() => (naming = { mode: 'new', name: '' })}>Save as profile</Button>
    {#if active}
      <Button variant="ghost" icon="edit" onclick={() => (naming = { mode: 'rename', name: active.name })}>Rename</Button>
      <Button variant="ghost" icon="trash" onclick={() => (confirmDelete = true)}>Delete</Button>
    {/if}
  </div>
</Group>

<Dialog bind:open={namingOpen.value} title={naming?.mode === 'rename' ? 'Rename profile' : 'Save as profile'} size="sm">
  {#if naming}
    <form id="m-tp-name" onsubmit={(e) => (e.preventDefault(), commitName())}>
      <TextField label="Name" bind:value={naming.name} placeholder="Night novel" autofocus />
    </form>
  {/if}
  {#snippet footer()}
    <Button variant="subtle" onclick={() => (naming = null)}>Cancel</Button>
    <Button variant="primary" type="submit" form="m-tp-name" disabled={!naming?.name.trim()}>Save</Button>
  {/snippet}
</Dialog>

<Dialog bind:open={confirmDelete} title="Delete “{active?.name}”?" description="New books use Default again." size="sm">
  {#snippet footer()}
    <Button variant="subtle" onclick={() => (confirmDelete = false)}>Cancel</Button>
    <Button variant="danger" onclick={deleteActive}>Delete profile</Button>
  {/snippet}
</Dialog>

<style>
  .preview {
    margin-top: var(--space-2);
    max-height: 240px;
    overflow: hidden;
    padding: var(--space-6) var(--space-5) var(--space-4);
    border-radius: var(--radius-md);
    background: var(--bg);
    color: var(--text);
    box-shadow: 0 0 0 1px var(--border);
    -webkit-mask-image: linear-gradient(to bottom, #000 78%, transparent);
    mask-image: linear-gradient(to bottom, #000 78%, transparent);
  }
  .preview[hidden], .caption[hidden], .actions[hidden] { display: none; }
  .preview p { margin: 0 0 var(--para-spacing); text-indent: var(--para-indent); hyphens: auto; }
  .preview .chapter { font-family: var(--font-ui); font-size: var(--text-2xs); letter-spacing: var(--tracking-caps); text-transform: uppercase; color: var(--muted); text-indent: 0; margin-bottom: var(--space-2); }
  .preview h4 { margin: 0 0 0.6em; font-size: 1.35em; font-weight: 500; line-height: 1.2; }
  .caption { margin: var(--space-2) 0 0; font-size: var(--text-xs); color: var(--muted); text-align: center; }
  .actions { display: flex; flex-wrap: wrap; gap: var(--space-2); padding: var(--space-3) 0; }
  :global(.m-row) :global(.on) { color: var(--accent); }
  :global(.m-row) :global(.muted) { color: var(--muted); }
</style>
