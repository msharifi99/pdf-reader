<script lang="ts">
  // Sync status at a glance (DESIGN.md §5.7, phone Library header): cloud-check · sync (turning) · cloud-off · warning,
  // with an 8 dp success dot for 3 s after a sync. Tap: "Synced 2 min ago" + Sync now + Sync settings.
  import { commands } from '../../commands';
  import { Button, Popover } from '../../ui';
  import type { IconName } from '../../ui/icons';
  import { ago } from '../../library/format';
  import { sync } from '../../sync/sync.svelte';
  import { IconButton } from '../ui';
  import { openSync } from '../nav.svelte';

  const st = $derived(sync.status?.state ?? 'off');
  const icon = $derived<IconName>(st === 'syncing' ? 'sync' : st === 'offline' ? 'cloud-off' : st === 'error' || st === 'revoked' ? 'warning' : 'cloud-check');
  const line = $derived(
    st === 'syncing'
      ? 'Syncing…'
      : st === 'offline'
        ? 'Offline · changes will sync later'
        : st === 'error' || st === 'revoked'
          ? `Can’t sync${sync.status?.message ? ` · ${sync.status.message}` : ''}`
          : sync.status?.lastSync
            ? `Synced ${ago(sync.status.lastSync).toLowerCase()}`
            : 'Up to date',
  );

  // the dot: a sync just finished
  let dot = $state(false);
  let was = '';
  $effect(() => {
    const s = st;
    if (was === 'syncing' && s === 'idle') {
      dot = true;
      const t = setTimeout(() => (dot = false), 3000);
      was = s;
      return () => clearTimeout(t);
    }
    was = s;
  });
  let open = $state(false);
</script>

<Popover bind:open label="Sync" placement="bottom-end" size="sm">
  {#snippet trigger(attrs)}
    <span class="trig" class:spin={st === 'syncing'} class:danger={st === 'error' || st === 'revoked'}>
      <IconButton {...attrs} {icon} label="Sync: {line}" dot={dot} data-testid="sync-status" />
    </span>
  {/snippet}
  <div class="pop" data-testid="sync-popover">
    <p class="line">{line}</p>
    <div class="row">
      <Button variant="primary" icon="sync" onclick={() => ((open = false), void commands.execute('app.syncNow'))}>Sync now</Button>
      <Button variant="ghost" onclick={() => ((open = false), openSync())}>Sync settings</Button>
    </div>
  </div>
</Popover>

<style>
  .trig { display: contents; color: var(--muted); }
  .trig :global(button) { color: var(--muted); }
  .danger :global(button) { color: var(--danger); }
  .spin :global(svg) { animation: spin 1.2s linear infinite; }
  @keyframes spin { to { transform: rotate(360deg); } }
  @media (prefers-reduced-motion: reduce) { .spin :global(svg) { animation: none; } }
  .pop { padding: 4px; min-width: 240px; }
  .line { margin: 0 0 12px; font-size: var(--text-sm); color: var(--muted); }
  .row { display: flex; gap: 8px; }
</style>
