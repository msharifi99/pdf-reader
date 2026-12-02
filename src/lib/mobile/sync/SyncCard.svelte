<script lang="ts">
  // The sync card at the top of Settings (phone): status badge + "Synced with Quire Server" + "Pixel 8 · 2 min ago",
  // or, unpaired, "Sync with your Quire Server" + "Pair this phone". Opens Sync.
  import Icon from '../../ui/Icon.svelte';
  import { platform } from '../../platform';
  import { sync, paired } from '../../sync/sync.svelte';
  import { openSync } from '../nav.svelte';
  import { ago, stateView } from './status';

  const st = $derived(sync.status);
  const view = $derived(stateView(st));
  const title = $derived(!paired() ? 'Sync with your Quire Server' : st?.state === 'idle' ? 'Synced with Quire Server' : view.title);
  const sub = $derived(
    !paired() ? `Pair this ${platform.form === 'tablet' ? 'tablet' : 'phone'}` : `${st?.deviceName ?? 'This device'} · ${ago(st?.lastSync)}`,
  );
</script>

<button class="card" onclick={() => openSync()} data-testid="sync-card">
  <span class="badge {paired() ? view.tone : 'accent'}" class:spin={st?.state === 'syncing'}>
    <Icon name={paired() ? view.icon : 'devices'} size={22} />
  </span>
  <span class="text">
    <span class="t">{title}</span>
    <span class="s">{sub}</span>
  </span>
  <Icon name="chevron-right" size={20} class="chev" />
</button>

<style>
  .card {
    display: flex;
    align-items: center;
    gap: 14px;
    width: 100%;
    padding: 14px 16px;
    border-radius: var(--radius-md);
    background: var(--surface);
    border: 1px solid var(--border-soft);
    text-align: left;
    transition: scale var(--dur-press) var(--ease-out), background-color var(--dur-press) var(--ease-out);
  }
  .card:active { scale: 0.99; background: color-mix(in oklab, var(--surface), var(--text) 4%); }
  .badge { flex: none; display: grid; place-items: center; width: 40px; height: 40px; border-radius: 50%; }
  .success { background: color-mix(in oklab, var(--success) 18%, transparent); color: var(--success); }
  .muted { background: var(--surface-2); color: var(--muted); }
  .danger { background: color-mix(in oklab, var(--danger) 16%, transparent); color: var(--danger); }
  .accent { background: var(--accent-soft); color: var(--accent); }
  .spin :global(svg) { animation: spin 1.2s linear infinite; }
  @keyframes spin { to { rotate: 360deg; } }
  @media (prefers-reduced-motion: reduce) { .spin :global(svg) { animation: none; } }
  .text { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
  .t { font-size: var(--text-md); font-weight: 500; color: var(--text); }
  .s { font-size: var(--text-sm); color: var(--muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .card > :global(.chev) { flex: none; color: var(--faint); }
</style>
