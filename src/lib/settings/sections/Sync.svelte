<script lang="ts">
  // Settings › Sync: pair with a Quire Server, see how syncing is going, and the Download rules (PRD phase 2).
  import { onMount } from 'svelte';
  import { Button, Dialog, Icon, Select, Switch, TextField } from '../../ui';
  import { core } from '../../core/core';
  import { sync, paired } from '../../sync/sync.svelte';
  import SettingGroup from '../SettingGroup.svelte';
  import SettingRow from '../SettingRow.svelte';

  let serverUrl = $state('');
  let lanUrl = $state('');
  let code = $state('');
  let deviceName = $state('This PC');
  let pairing = $state(false);
  let error = $state('');
  let confirmUnpair = $state(false);

  let downloadEverything = $state(true);
  let readElsewhere = $state(true);
  let limit = $state('0');
  const LIMITS = [
    { value: '0', label: 'No limit' },
    { value: '1024', label: '1 GB' },
    { value: '2048', label: '2 GB' },
    { value: '5120', label: '5 GB' },
    { value: '10240', label: '10 GB' },
    { value: '20480', label: '20 GB' },
  ];

  onMount(async () => {
    const [all, s] = await Promise.all([core.getAllSettings(), core.syncStatus()]);
    sync.status = s;
    if (typeof all['sync.downloadEverything'] === 'boolean') downloadEverything = all['sync.downloadEverything'];
    if (typeof all['sync.readElsewhere'] === 'boolean') readElsewhere = all['sync.readElsewhere'];
    if (typeof all['sync.storageLimitMb'] === 'number') limit = String(all['sync.storageLimitMb']);
  });

  const set = (key: string, value: unknown) => void core.setSetting(key, value).then(() => core.syncNow());
  const message = (err: unknown) => String((err as { message?: unknown })?.message ?? 'Something went wrong.');

  async function pair() {
    error = '';
    pairing = true;
    try {
      sync.status = await core.syncPair(serverUrl, lanUrl.trim() || null, code, deviceName);
      code = '';
    } catch (err) {
      error = message(err);
    } finally {
      pairing = false;
    }
  }

  async function unpair() {
    confirmUnpair = false;
    sync.status = await core.syncUnpair();
  }

  const st = $derived(sync.status);
  const STATE_LABEL: Record<string, string> = {
    idle: 'Up to date',
    syncing: 'Syncing…',
    offline: 'Offline',
    error: 'Couldn’t sync',
    revoked: 'Revoked on the server',
  };
  function when(ms: number | null | undefined): string {
    if (!ms) return 'not yet';
    const s = Math.round((Date.now() - ms) / 1000);
    if (s < 60) return 'just now';
    if (s < 3600) return `${Math.round(s / 60)} min ago`;
    return new Date(ms).toLocaleString();
  }
</script>

{#if !paired()}
  <SettingGroup title="Pair with your Quire Server">
    <SettingRow label="Server" description="Sign in to your Quire Server’s web page, choose “Pair a Device”, and enter the code here. The code works once, for 10 minutes." keywords="pair server sync homelab" stacked>
      <form class="pair" onsubmit={(e) => (e.preventDefault(), void pair())} data-testid="sync-pair">
        <TextField label="Server address" bind:value={serverUrl} placeholder="https://quire.example.com" autocomplete="off" />
        <TextField label="Address at home (optional)" bind:value={lanUrl} placeholder="https://quire.lan.example.com" hint="Used first when it answers, so syncing at home stays on your network." autocomplete="off" />
        <div class="two">
          <TextField label="Pairing code" bind:value={code} placeholder="ABCD-1234" autocomplete="off" />
          <TextField label="Name this Device" bind:value={deviceName} />
        </div>
        {#if error}<p class="error" role="alert"><Icon name="warning" size={14} />{error}</p>{/if}
        <div><Button variant="primary" type="submit" icon="sync" loading={pairing} disabled={!serverUrl.trim() || !code.trim()}>Pair</Button></div>
      </form>
    </SettingRow>
  </SettingGroup>
{:else if st}
  <SettingGroup title="This Device">
    <SettingRow label={st.deviceName ?? 'This Device'} description="Paired with {st.serverUrl}{st.lanUrl ? ` (at home: ${st.lanUrl})` : ''}." keywords="sync server status">
      <span class="state {st.state}" role="status" data-testid="sync-state">
        <Icon name={st.state === 'offline' ? 'cloud-off' : st.state === 'error' || st.state === 'revoked' ? 'warning' : 'cloud'} size={14} />
        {STATE_LABEL[st.state] ?? st.state}
      </span>
    </SettingRow>
    {#if st.message}<p class="message">{st.message}</p>{/if}
    <SettingRow label="Last synced" description={st.pending ? `${st.pending} ${st.pending === 1 ? 'change' : 'changes'} waiting to sync.` : 'Everything on this Device is on the server.'} keywords="sync now">
      <span class="muted">{when(st.lastSync)}</span>
      <Button variant="secondary" icon="sync" loading={st.state === 'syncing'} onclick={() => void core.syncNow()}>Sync now</Button>
    </SettingRow>
  </SettingGroup>

  <SettingGroup title="Downloads">
    <SettingRow label="Download every book" description="Keep a copy of every book in the Remote Library on this computer, so they open offline." keywords="download offline">
      <Switch label="Download every book" hideLabel bind:checked={downloadEverything} onchange={(v) => set('sync.downloadEverything', v)} />
    </SettingRow>
    <SettingRow label="Books I’m reading on another Device" description="Download a book as soon as you read it somewhere else." keywords="download reading elsewhere">
      <Switch label="Books I’m reading on another Device" hideLabel bind:checked={readElsewhere} onchange={(v) => set('sync.readElsewhere', v)} />
    </SettingRow>
    <SettingRow label="Storage limit" description="Quire removes the books you opened longest ago when its Downloads pass this. Kept books and the files in your own folders never count." keywords="space disk evict">
      <Select label="Storage limit" hideLabel options={LIMITS} bind:value={limit} onchange={(v) => set('sync.storageLimitMb', Number(v))} />
    </SettingRow>
  </SettingGroup>

  <SettingGroup title="Unpair">
    <SettingRow label="Stop syncing" description="Books whose file is on this computer stay as local books, with their progress and highlights. The server keeps its copy." keywords="unpair disconnect">
      <Button variant="secondary" onclick={() => (confirmUnpair = true)}>Unpair…</Button>
    </SettingRow>
  </SettingGroup>
{/if}

<Dialog bind:open={confirmUnpair} size="sm" title="Unpair this Device?" description="Books that are only in the cloud disappear from this computer. Everything stays on your Quire Server; pair again to get it back.">
  {#snippet footer()}
    <Button variant="subtle" onclick={() => (confirmUnpair = false)}>Cancel</Button>
    <Button variant="primary" onclick={unpair}>Unpair</Button>
  {/snippet}
</Dialog>

<style>
  .pair { display: flex; flex-direction: column; gap: var(--space-3); width: 100%; max-width: 520px; }
  .two { display: grid; grid-template-columns: 1fr 1fr; gap: var(--space-3); }
  .error { display: inline-flex; align-items: center; gap: var(--space-1-5); font-size: var(--text-xs); color: var(--text); }
  .error :global(svg) { color: var(--danger); }
  .state { display: inline-flex; align-items: center; gap: var(--space-1-5); font-size: var(--text-sm); color: var(--muted); }
  .state.idle :global(svg) { color: var(--success); }
  .state.error :global(svg), .state.revoked :global(svg) { color: var(--danger); }
  .message { margin: calc(var(--space-2) * -1) 0 var(--space-3); font-size: var(--text-xs); color: var(--muted); }
  .muted { font-size: var(--text-xs); color: var(--muted); margin-right: var(--space-2); }
</style>
