<script lang="ts">
  // Sync (DESIGN.md §5.7). Phone: a pushed screen (openSync()) with "Sync now" in the app bar once paired.
  // Tablet: Settings › Sync's detail pane (`embedded`), the same body under a section title.
  import { back } from '../../platform';
  import { Button } from '../../ui';
  import { Screen } from '../ui';
  import { core } from '../../core/core';
  import { sync, paired } from '../../sync/sync.svelte';
  import { reportError } from '../../shell/errors.svelte';
  import SyncPanel from './SyncPanel.svelte';

  let { embedded = false }: { embedded?: boolean } = $props();
  const syncing = $derived(sync.status?.state === 'syncing');

  async function syncNow() {
    try {
      await core.syncNow();
    } catch (err) {
      reportError(err, 'Couldn’t sync.');
    }
  }
</script>

{#snippet now()}
  {#if paired()}
    <Button variant="subtle" icon="sync" loading={syncing} onclick={syncNow} data-testid="sync-now">Sync now</Button>
  {/if}
{/snippet}

{#if embedded}
  <div class="pane" data-testid="mobile-sync">
    <header>
      <div>
        <h2>Sync</h2>
        {#if paired()}<p class="lead">One library on every device.</p>{/if}
      </div>
      {@render now()}
    </header>
    <SyncPanel />
  </div>
{:else}
  <Screen title="Sync" onback={() => back.handle()} actions={now} testid="mobile-sync">
    <div class="body"><SyncPanel /></div>
  </Screen>
{/if}

<style>
  .body { padding: 0 var(--gutter); }
  .pane { max-width: 720px; }
  header { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); margin-bottom: var(--space-3); }
  h2 { margin: 0; font-size: var(--text-xl); font-weight: 600; line-height: 1.25; }
  .lead { margin: var(--space-1) 0 0; font-size: var(--text-sm); color: var(--muted); }
</style>
