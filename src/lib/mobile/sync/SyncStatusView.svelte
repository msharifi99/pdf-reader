<script lang="ts">
  // Paired (DESIGN.md §5.7): the status card, downloads on this device (usage bar, storage limit, the download rules,
  // offline collections), this device (name, server and route), unpair. Rules are the core's `sync.*` settings.
  import { onMount } from 'svelte';
  import { Button, Dialog, Switch } from '../../ui';
  import Icon from '../../ui/Icon.svelte';
  import type { Book, Collection } from '../../core/bindings';
  import { core, coreEvents } from '../../core/core';
  import { sync } from '../../sync/sync.svelte';
  import { settings, type MobilePrefs } from '../../stores/settings.svelte';
  import { reportError } from '../../shell/errors.svelte';
  import { platform } from '../../platform';
  import { useSearch } from '../../settings/search.svelte';
  import { Stepper } from '../ui';
  import Group from '../settings/Group.svelte';
  import Row from '../settings/Row.svelte';
  import { applyMobileDefaults, SYNC_DEFAULTS, type SyncKey } from './defaults';
  import { ago, formatBytes, host, route, stateView } from './status';

  const search = useSearch();
  const device = platform.form === 'tablet' ? 'tablet' : 'phone';
  const st = $derived(sync.status!);
  const view = $derived(stateView(st));

  let rules = $state<Record<SyncKey, boolean | number>>({ ...SYNC_DEFAULTS });
  let books = $state.raw<Book[]>([]);
  let collections = $state.raw<Collection[]>([]);
  let confirmUnpair = $state(false);

  const load = () =>
    Promise.all([core.listBooks({}), core.listCollections()]).then(([b, c]) => ((books = b), (collections = c)), () => {});
  onMount(() => {
    void applyMobileDefaults().then((r) => (rules = r), () => {});
    void load();
    let off: (() => void) | undefined;
    void coreEvents.onLibraryChanged(() => void load()).then((f) => (off = f), () => {});
    return () => off?.();
  });

  async function setRule(k: SyncKey, v: boolean | number) {
    const before = rules[k];
    rules[k] = v;
    try {
      await core.setSetting(k, v);
      await core.syncNow();
    } catch (err) {
      rules[k] = before;
      reportError(err, 'Couldn’t change that.');
    }
  }
  const m = $derived(settings.value.mobile);
  const setMobile = <K extends keyof MobilePrefs>(k: K, v: MobilePrefs[K]) => settings.update('mobile', (x) => ({ ...x, [k]: v }));

  async function keepOffline(c: Collection, keep: boolean) {
    collections = collections.map((x) => (x.id === c.id ? { ...x, keepOffline: keep } : x));
    try {
      await core.keepCollectionOffline(c.id, keep);
      if (keep) await core.syncNow();
    } catch (err) {
      reportError(err, 'Couldn’t change that.');
      void load();
    }
  }

  // Downloads: Quire's own copies of Synced Books (never the user's folders or imports).
  const synced = $derived(books.filter((b) => b.synced));
  const downloaded = $derived(synced.filter((b) => b.downloadState === 'downloaded'));
  const used = $derived(downloaded.reduce((n, b) => n + b.fileSize, 0));
  const kept = $derived(downloaded.filter((b) => b.kept).reduce((n, b) => n + b.fileSize, 0));

  const LIMITS = [1, 2, 4, 8, 16, 0]; // GB; 0 = no limit
  const limitMb = $derived(Number(rules['sync.storageLimitMb']) || 0);
  const limitIndex = $derived(Math.max(0, LIMITS.indexOf(limitMb ? limitMb / 1024 : 0)));
  const limitLabel = (i: number) => (LIMITS[i] ? `${LIMITS[i]} GB` : 'No limit');
  const scale = $derived(limitMb ? limitMb * 1024 * 1024 : Math.max(used * 1.25, 1));
  const pct = (n: number) => `${Math.min(100, (n / scale) * 100)}%`;

  const where = $derived(route(st));
  const subtitle = $derived(
    st.state === 'syncing'
      ? st.pending ? `Sending ${st.pending} ${st.pending === 1 ? 'change' : 'changes'}` : 'Getting changes'
      : st.state === 'offline'
        ? 'Changes are saved here and will sync later'
        : st.state === 'revoked'
          ? `This ${device} was removed from the server. Everything here is kept.`
          : st.state === 'error'
            ? (st.message ?? 'The server didn’t answer. Quire will try again.')
            : `Last synced ${ago(st.lastSync)}${where ? ` over ${where === 'LAN' ? 'your home network' : 'the internet'}` : ''}`,
  );

  async function unpair() {
    confirmUnpair = false;
    try {
      sync.status = await core.syncUnpair();
    } catch (err) {
      reportError(err, 'Couldn’t unpair.');
    }
  }
</script>

<section class="card" data-testid="sync-status" data-state={st.state} data-always hidden={!search.matches('sync status last synced up to date offline')}>
  <div class="top">
    <span class="badge {view.tone}" class:spin={st.state === 'syncing'}><Icon name={view.icon} size={24} /></span>
    <div class="txt">
      <b data-testid="sync-state">{view.title}</b>
      <span>{subtitle}</span>
    </div>
  </div>
  {#if st.state === 'revoked'}
    <div class="again"><Button variant="primary" onclick={unpair}>Pair again</Button></div>
  {/if}
  <div class="stats tabular">
    <div><strong>{synced.length.toLocaleString()}</strong><small>books in your library</small></div>
    <div><strong>{downloaded.length.toLocaleString()}</strong><small>on this {device}</small></div>
    <div><strong>{st.pending.toLocaleString()}</strong><small>{st.pending === 1 ? 'change' : 'changes'} to send</small></div>
  </div>
</section>

<Group title="Downloads on this {device}">
  <div class="store" data-always hidden={!search.matches('downloads storage space used kept limit')}>
    <div class="bar" role="img" aria-label="{formatBytes(used)} used, {formatBytes(kept)} kept">
      <b style:width={pct(used - kept)}></b><b class="kept" style:width={pct(kept)}></b>
    </div>
    <div class="leg tabular"><span>{formatBytes(used)} used · {formatBytes(kept)} kept</span><span>{limitMb ? `Limit ${limitLabel(limitIndex)}` : 'No limit'}</span></div>
  </div>
  <Row label="Storage limit" description="Oldest unkept downloads make room" keywords="space disk evict storage">
    <Stepper label="Storage limit" value={limitIndex} min={0} max={LIMITS.length - 1} format={limitLabel} onchange={(i) => setRule('sync.storageLimitMb', (LIMITS[i] ?? 0) * 1024)} testid="storage-limit" />
  </Row>
  <Row label="Books I’m reading elsewhere" description="Download them here on the next sync" keywords="download reading other device">
    <Switch label="Books I’m reading elsewhere" hideLabel checked={!!rules['sync.readElsewhere']} onchange={(v) => setRule('sync.readElsewhere', v)} />
  </Row>
  <Row label="Download on Wi-Fi only" description="Opening a book still downloads it" keywords="wifi mobile data cellular metered">
    <Switch label="Download on Wi-Fi only" hideLabel checked={!!rules['sync.wifiOnly']} onchange={(v) => setRule('sync.wifiOnly', v)} />
  </Row>
  <Row label="Download everything" description="Every book in your library, as space allows" keywords="download all offline">
    <Switch label="Download everything" hideLabel checked={!!rules['sync.downloadEverything']} onchange={(v) => setRule('sync.downloadEverything', v)} />
  </Row>
  <Row label="Sync automatically" description="While Quire is open: every few minutes, after changes and when the network comes back" keywords="background automatic battery timer">
    <Switch label="Sync automatically" hideLabel checked={m.backgroundSync} onchange={(v) => setMobile('backgroundSync', v)} />
  </Row>
</Group>

{#if collections.length}
  <Group title="Keep offline">
    {#each collections as c (c.id)}
      <Row label={c.name} description="{c.count} {c.count === 1 ? 'book' : 'books'}" icon="collection" keywords="collection keep offline download">
        <Switch label="Keep {c.name} offline" hideLabel checked={c.keepOffline} onchange={(v) => keepOffline(c, v)} />
      </Row>
    {/each}
  </Group>
{/if}

<Group title="This {device}">
  <Row label="Name" description={st.deviceName ?? '—'} keywords="device name" />
  <Row label="Server" description="{host(st.serverUrl)}{where ? ` · ${where}` : ''}" keywords="server address url lan" />
  <Row label="Unpair this {device}…" danger keywords="unpair disconnect remove" onclick={() => (confirmUnpair = true)} testid="unpair" />
</Group>

<Dialog bind:open={confirmUnpair} size="sm" title="Unpair?" description="Your downloaded books, progress and highlights stay on this {device} as Local Books. They stop syncing.">
  {#snippet footer()}
    <Button variant="subtle" onclick={() => (confirmUnpair = false)}>Cancel</Button>
    <Button variant="danger" onclick={unpair} data-testid="confirm-unpair">Unpair</Button>
  {/snippet}
</Dialog>

<style>
  .card[hidden], .store[hidden] { display: none; }
  .card { margin-top: var(--space-2); padding: 18px; border-radius: var(--radius-md); background: var(--surface); border: 1px solid var(--border-soft); }
  .top { display: flex; align-items: center; gap: 14px; }
  .badge { flex: none; display: grid; place-items: center; width: 44px; height: 44px; border-radius: 50%; }
  .success { background: color-mix(in oklab, var(--success) 18%, transparent); color: var(--success); }
  .muted { background: var(--surface-2); color: var(--muted); }
  .danger { background: color-mix(in oklab, var(--danger) 16%, transparent); color: var(--danger); }
  .accent { background: var(--accent-soft); color: var(--accent); }
  .spin :global(svg) { animation: spin 1.2s linear infinite; }
  @keyframes spin { to { rotate: 360deg; } }
  @media (prefers-reduced-motion: reduce) { .spin :global(svg) { animation: none; } }
  .txt { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
  .txt b { font-size: var(--text-lg); font-weight: 600; }
  .txt span { font-size: var(--text-sm); line-height: 1.4; color: var(--muted); }
  .again { padding: var(--space-4) 0 0 58px; }
  .stats { display: flex; margin-top: 16px; padding-top: 14px; border-top: 1px solid var(--border-soft); }
  .stats div { flex: 1; min-width: 0; }
  .stats strong { display: block; font-size: var(--text-lg); font-weight: 600; }
  .stats small { display: block; font-size: var(--text-xs); line-height: 1.4; color: var(--muted); padding-right: var(--space-2); }
  .store { padding: var(--space-3) 0 var(--space-2); }
  .bar { display: flex; height: 8px; border-radius: 4px; background: var(--track); overflow: hidden; }
  .bar b { background: var(--accent); transition: width var(--dur-base) var(--ease-out); }
  .bar b.kept { background: color-mix(in oklab, var(--accent) 45%, var(--track)); }
  .leg { display: flex; justify-content: space-between; gap: var(--space-3); margin-top: var(--space-2); font-size: var(--text-xs); color: var(--muted); }
</style>
