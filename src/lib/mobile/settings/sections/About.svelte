<script lang="ts">
  // About (DESIGN.md §5.6): the version, what Quire sends over the network, and the licences.
  import { app } from '../../../stores/app.svelte';
  import { coreMode } from '../../../core/core';
  import { useSearch } from '../../../settings/search.svelte';
  import Group from '../Group.svelte';
  import Row from '../Row.svelte';

  const search = useSearch();
  const credits = [
    ['pdf.js', 'Apache-2.0'],
    ['foliate-js', 'MIT'],
    ['libarchive.js', 'MIT, BSD'],
    ['unrar', 'unRAR licence'],
    ['Literata, Source Serif 4, Inter, Atkinson Hyperlegible Next, JetBrains Mono', 'SIL Open Font License'],
    ['Tauri, Svelte', 'MIT / Apache-2.0'],
  ];
</script>

<div class="hero" data-always hidden={!search.matches('about version quire')}>
  <svg viewBox="0 0 36 36" width="56" height="56" aria-hidden="true">
    <rect width="36" height="36" rx="9" fill="var(--accent)" />
    <path d="M11 10.5h11.5a2.5 2.5 0 0 1 2.5 2.5v9.5L20 26.5H11a1 1 0 0 1-1-1v-14a1 1 0 0 1 1-1z" fill="none" stroke="var(--on-accent)" stroke-width="2" stroke-linejoin="round" />
    <path d="M19.5 22.5l5 4" stroke="var(--on-accent)" stroke-width="2" stroke-linecap="round" />
  </svg>
  <div>
    <h3>Quire</h3>
    <p class="v tabular" data-testid="about-version">Quire {app.version} for Android{coreMode() === 'fake' ? ' · development core' : ''}</p>
    <p class="tag">A quiet reader for long books.</p>
  </div>
</div>

<Group title="Privacy">
  <Row
    label="What Quire sends over the network"
    description="Only what you ask for: your library, progress and highlights to your own Quire Server once you pair, and the words you look up to Wikipedia when you open that tab. Nothing else, and no analytics."
    keywords="privacy network data internet tracking analytics"
  />
</Group>

<Group title="Made with">
  {#each credits as [name, licence] (name)}
    <Row label={name ?? ''} value={licence} keywords="licence license credits open source" />
  {/each}
</Group>

<style>
  .hero { display: flex; align-items: center; gap: var(--space-4); padding: var(--space-4) 0 var(--space-2); }
  .hero[hidden] { display: none; }
  h3 { margin: 0; font-family: var(--font-display); font-size: var(--text-2xl); font-weight: 600; letter-spacing: -0.015em; }
  .v { margin: 2px 0 0; font-size: var(--text-sm); color: var(--muted); }
  .tag { margin: var(--space-1) 0 0; font-size: var(--text-sm); color: var(--muted); }
</style>
