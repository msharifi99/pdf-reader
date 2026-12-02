<script lang="ts">
  // Settings (DESIGN.md §5.6). Phone: a pushed screen with a large title, a search field, the sync card and the
  // section rows (each section is pushed). Tablet (rail destination): master-detail, the section list (300; 260 in
  // portrait) with the search field, and the detail pane (max 720). `nav.settingsSection` picks the section.
  // Searching filters every row of every section; results show the section name above its rows.
  import { onMount } from 'svelte';
  import { back, platform, wide } from '../../platform';
  import { nav, openSync, pushScreen } from '../nav.svelte';
  import { ListRow, Screen } from '../ui';
  import { SettingsSearch, provideSearch } from '../../settings/search.svelte';
  import { settings } from '../../stores/settings.svelte';
  import { activeTheme } from '../../shell/theme.svelte';
  import { fontById } from '../../design/fonts';
  import { app } from '../../stores/app.svelte';
  import { lib, loadFolders } from '../../library/library.svelte';
  import { speech } from '../../speech';
  import { core } from '../../core/core';
  import SyncCard from '../sync/SyncCard.svelte';
  import SyncScreen from '../sync/SyncScreen.svelte';
  import { formatBytes } from '../sync/status';
  import Field from './Field.svelte';
  import SearchResults from './SearchResults.svelte';
  import SettingsSection from './SettingsSection.svelte';
  import { SECTIONS, type SectionInfo } from './sections';

  const search = new SettingsSearch();
  provideSearch(search);

  const sections = $derived(SECTIONS.filter((s) => !s.keyboardOnly || platform.keyboard));
  const current = $derived(sections.find((s) => s.id === nav.settingsSection) ?? sections[0]!);

  let downloads = $state<number | null>(null);
  onMount(() => {
    void loadFolders().catch(() => {});
    void core.listBooks({}).then((bs) => (downloads = bs.filter((b) => b.synced && b.downloadState === 'downloaded').reduce((n, b) => n + b.fileSize, 0)), () => {});
  });

  const s = $derived(settings.value);
  const summary = $derived.by((): Record<string, string> => {
    const font = fontById(s.typography.fontFamily)?.label ?? s.typography.fontFamily;
    const profile = s.typographyProfiles.find((p) => p.id === s.activeTypographyProfile);
    const voice = speech.voices.find((v) => v.uri === speech.voice);
    const folders = lib.folders.length;
    return {
      appearance: `${activeTheme().name}${s.followSystem ? ' · follows the system' : ''}`,
      reading: 'Page turns, tap zones, volume keys',
      text: `${font} ${s.typography.fontSize}${profile ? ` · profile ${profile.name}` : ''}`,
      speech: speech.available ? `${voice ? voice.name.replace(/^(Microsoft|Google)\s+/i, '').replace(/\s+-\s+.*$/, '') : 'Automatic voice'} · ${Number(speech.rate.toFixed(2))}×` : 'Dictionary and Wikipedia',
      keyboard: 'Shortcuts and the cheat sheet',
      library: `${folders ? `${folders} ${folders === 1 ? 'folder' : 'folders'}` : 'No folders'}${downloads ? ` · ${formatBytes(downloads)} of downloads` : ''}`,
      sync: 'One library on every device',
      data: 'Export highlights, back up, restore',
      about: `Quire ${app.version || '1.0'} for Android`,
    };
  });

  function openSection(sec: SectionInfo) {
    if (wide()) return void (nav.settingsSection = sec.id);
    if (sec.id === 'sync') return openSync();
    pushScreen(`settings:${sec.id}`, () => import('./SettingsSection.svelte'), { id: sec.id, title: sec.label });
  }

  // Opened at a section (openSettings('reading') on a phone): push it once the list is up.
  onMount(() => {
    const want = SECTIONS.find((x) => x.id === nav.settingsSection);
    if (!wide() && want) {
      nav.settingsSection = null;
      openSection(want);
    }
  });
</script>

{#snippet searchField()}
  <Field
    label="Search settings"
    hideLabel
    icon="search"
    type="search"
    placeholder="Search settings"
    enterkeyhint="search"
    autocomplete="off"
    clearable
    bind:value={search.query}
    testid="settings-search"
  />
{/snippet}

{#if wide()}
  <div class="md" data-testid="mobile-settings">
    <nav class="master" aria-label="Settings sections">
      <h1>Settings</h1>
      <div class="search">{@render searchField()}</div>
      {#each sections as sec (sec.id)}
        <ListRow
          label={sec.label}
          icon={sec.icon}
          selected={!search.active && sec.id === current.id}
          onclick={() => ((search.query = ''), openSection(sec))}
          testid="settings-section-{sec.id}"
        />
      {/each}
    </nav>
    <div class="detail" data-testid="settings-detail">
      <div class="inner">
        {#if search.active}
          <SearchResults {sections} />
        {:else if current.id === 'sync'}
          <SyncScreen embedded />
        {:else}
          {#key current.id}<SettingsSection id={current.id} title={current.label} embedded />{/key}
        {/if}
      </div>
    </div>
  </div>
{:else}
  <Screen title="Settings" large onback={() => back.handle()} testid="mobile-settings">
    <div class="phone">
      <div class="search">{@render searchField()}</div>
      {#if search.active}
        <SearchResults {sections} />
      {:else}
        <SyncCard />
        <div class="rows">
          {#each sections.filter((x) => x.id !== 'sync') as sec (sec.id)}
            <ListRow label={sec.label} description={summary[sec.id]} icon={sec.icon} chevron onclick={() => openSection(sec)} testid="settings-section-{sec.id}" />
          {/each}
        </div>
      {/if}
    </div>
  </Screen>
{/if}

<style>
  .phone .search { padding: var(--space-1) var(--gutter) var(--space-4); }
  .phone > :global(.card) { margin: 0 var(--gutter); width: calc(100% - 2 * var(--gutter)); }
  .rows { padding-top: var(--space-2); }
  .phone > :global(.results) { padding: 0 var(--gutter); }

  .md { height: 100%; display: flex; }
  .master {
    flex: none;
    width: 300px;
    height: 100%;
    overflow-y: auto;
    padding: calc(var(--inset-top) + var(--space-4)) var(--space-3) var(--space-6);
    border-right: 1px solid var(--border-soft);
  }
  :global(:root[data-window='medium']) .master { width: 260px; }
  h1 { margin: 0; padding: var(--space-2) var(--space-3) var(--space-4); font-size: var(--text-xl); font-weight: 600; }
  .master .search { padding: 0 var(--space-1) var(--space-3); }
  .master .search :global(.field) { height: 44px; }
  .master .search :global(input) { font-size: var(--text-sm); }
  .master :global(.row) { min-height: 48px; padding: 0 var(--space-3); border-radius: var(--radius-sm); }
  .master :global(.row::before) { inset: 0 !important; }
  .master :global(.row.selected) { font-weight: 500; }
  .master :global(.row.selected::after) { left: 2px; height: 20px; }
  .master :global(.row.selected .lead) { color: var(--text); }
  .detail { flex: 1; min-width: 0; height: 100%; overflow-y: auto; overscroll-behavior: contain; }
  .inner { max-width: 720px; padding: calc(var(--inset-top) + 28px) 48px calc(var(--space-10) + var(--inset-bottom)); }
  :global(:root[data-window='medium']) .inner { padding-left: 32px; padding-right: 32px; }
</style>
