<script lang="ts">
  // PLACEHOLDER (M2). Owner: M5 (settings + highlights + sync). DESIGN.md §5.6.
  // Phone: a pushed screen (large title, search, sync card, section rows → each section pushed with pushScreen).
  // Tablet (rail destination): master-detail, the section list (300; 260 portrait) + the detail pane (max 720).
  // `nav.settingsSection` says which section to show first (openSettings('sync'), the rail's sync item).
  import { back, platform, wide } from '../../platform';
  import { nav, openSync, pushScreen } from '../nav.svelte';
  import { ListRow, Screen } from '../ui';
  import type { IconName } from '../../ui/icons';
  import SyncScreen from '../sync/SyncScreen.svelte';

  const sections = $derived<{ id: string; label: string; icon: IconName }[]>([
    { id: 'appearance', label: 'Appearance', icon: 'theme' },
    { id: 'reading', label: 'Reading', icon: 'book-open' },
    { id: 'text', label: 'Text', icon: 'text-size' },
    { id: 'speech', label: 'Read aloud & lookup', icon: 'speaker' },
    ...(platform.keyboard ? [{ id: 'keyboard', label: 'Keyboard', icon: 'keyboard' as IconName }] : []),
    { id: 'library', label: 'Library & storage', icon: 'folder' },
    { id: 'sync', label: 'Sync', icon: 'sync' },
    { id: 'data', label: 'Data & backup', icon: 'export' },
    { id: 'about', label: 'About', icon: 'info' },
  ]);
  const current = $derived(sections.find((s) => s.id === nav.settingsSection) ?? sections[0]!);

  function openSection(s: { id: string; label: string }) {
    if (wide()) return void (nav.settingsSection = s.id);
    if (s.id === 'sync') return openSync();
    pushScreen(`settings:${s.id}`, () => import('./SettingsSection.svelte'), { id: s.id, title: s.label });
  }
</script>

{#if wide()}
  <div class="md" data-testid="mobile-settings">
    <div class="master">
      <h1>Settings</h1>
      {#each sections as s (s.id)}
        <ListRow label={s.label} icon={s.icon} selected={s.id === current.id} onclick={() => openSection(s)} testid="settings-section-{s.id}" />
      {/each}
    </div>
    <div class="detail" data-testid="settings-detail">
      {#if current.id === 'sync'}
        <SyncScreen embedded />
      {:else}
        {#await import('./SettingsSection.svelte') then m}<m.default id={current.id} title={current.label} embedded />{/await}
      {/if}
    </div>
  </div>
{:else}
  <Screen title="Settings" large onback={() => back.handle()} testid="mobile-settings">
    {#each sections as s (s.id)}
      <ListRow label={s.label} icon={s.icon} chevron onclick={() => openSection(s)} testid="settings-section-{s.id}" />
    {/each}
  </Screen>
{/if}

<style>
  .md { height: 100%; display: flex; }
  .master {
    flex: none;
    width: 300px;
    height: 100%;
    overflow-y: auto;
    padding: calc(var(--inset-top) + var(--space-5)) 0 var(--space-6);
    border-right: 1px solid var(--border-soft);
  }
  :global(:root[data-window='medium']) .master { width: 260px; }
  h1 { margin: 0 0 var(--space-4); padding: 0 var(--gutter); font-size: var(--text-xl); font-weight: 600; }
  .detail { flex: 1; min-width: 0; height: 100%; }
</style>
