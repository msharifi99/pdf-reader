<script lang="ts">
  // Library & storage (DESIGN.md §5.6): folders (Android SAF folders through the core; "Send to Library" once
  // paired, PRD 7), rescan, imported books, Continue reading, the full-text index and when it runs. Downloads from a
  // Quire Server are in Sync (storage limit), linked from here.
  import { onMount } from 'svelte';
  import { Button, ProgressBar, Switch } from '../../../ui';
  import { IconButton } from '../../ui';
  import type { IndexStatus } from '../../../core/bindings';
  import { core, coreEvents } from '../../../core/core';
  import { commands } from '../../../commands';
  import { reportError } from '../../../shell/errors.svelte';
  import { lib, loadFolders } from '../../../library/library.svelte';
  import { paired } from '../../../sync/sync.svelte';
  import { settings, type MobilePrefs } from '../../../stores/settings.svelte';
  import { useSearch } from '../../../settings/search.svelte';
  import { platform } from '../../../platform';
  import { openSync } from '../../nav.svelte';
  import { formatBytes } from '../../sync/status';
  import Group from '../Group.svelte';
  import Row from '../Row.svelte';

  const search = useSearch();
  const m = $derived(settings.value.mobile);
  const set = <K extends keyof MobilePrefs>(k: K, v: MobilePrefs[K]) => settings.update('mobile', (x) => ({ ...x, [k]: v }));

  let sendFolders = $state<string[]>([]);
  let rescanning = $state(false);
  let local = $state<{ count: number; bytes: number } | null>(null);
  let downloads = $state<{ bytes: number; limitMb: number } | null>(null);
  let index = $state<IndexStatus | null>(null);
  let rebuilding = $state(false);

  async function measure() {
    const [books, all] = await Promise.all([core.listBooks({}), core.getAllSettings()]);
    const own = books.filter((b) => !b.synced || b.downloadState === 'local');
    local = { count: own.length, bytes: own.reduce((n, b) => n + b.fileSize, 0) };
    const dl = books.filter((b) => b.synced && b.downloadState === 'downloaded');
    downloads = { bytes: dl.reduce((n, b) => n + b.fileSize, 0), limitMb: typeof all['sync.storageLimitMb'] === 'number' ? all['sync.storageLimitMb'] : 0 };
  }
  const refreshIndex = () => void core.indexStatus().then((s) => (index = s), () => {});

  onMount(() => {
    void loadFolders().catch(() => {});
    void measure().catch(() => {});
    void core.getSetting('sync.sendFolders').then((v) => (sendFolders = Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string') : []), () => {});
    refreshIndex();
    let off: (() => void) | undefined;
    void coreEvents.onIndexProgress(() => refreshIndex()).then((f) => (off = f), () => {});
    return () => off?.();
  });
  $effect(() => {
    void lib.ingest; // a scan finished: counts change
    void measure().catch(() => {});
  });

  /** "Books" from a SAF tree URI (content://…/tree/primary%3ABooks) or the last part of a path. */
  function folderName(f: string): { name: string; where: string } {
    const d = decodeURIComponent(f);
    const tree = d.match(/\/tree\/([^/]+?):(.*)$/);
    if (tree) {
      const vol = tree[1] === 'primary' ? 'Phone storage' : 'SD card';
      const path = tree[2] ?? '';
      return { name: path.split('/').filter(Boolean).pop() ?? vol, where: [vol, ...path.split('/').filter(Boolean)].join(' › ') };
    }
    const parts = d.split(/[\\/]/).filter(Boolean);
    return { name: parts.pop() ?? d, where: d };
  }

  async function addFolder() {
    try {
      if (platform.android) {
        const picked = await core.androidPickFolder();
        if (picked) await loadFolders();
      } else await commands.execute('library.addFolder');
    } catch (err) {
      reportError(err, 'Couldn’t add that folder.');
    }
  }
  async function setSend(path: string, on: boolean) {
    sendFolders = on ? [...sendFolders.filter((f) => f !== path), path] : sendFolders.filter((f) => f !== path);
    try {
      await core.setSetting('sync.sendFolders', sendFolders);
      if (on) await core.syncNow();
    } catch (err) {
      reportError(err, 'Couldn’t change that.');
    }
  }
  async function remove(path: string) {
    try {
      await core.removeWatchedFolder(path);
      if (sendFolders.includes(path)) await setSend(path, false);
      await loadFolders();
    } catch (err) {
      reportError(err, 'Couldn’t remove that folder.');
    }
  }
  async function rescan() {
    rescanning = true;
    try {
      await core.rescanWatchedFolders();
    } catch (err) {
      reportError(err, 'Couldn’t scan your folders.');
    } finally {
      rescanning = false;
    }
  }
  async function rebuild() {
    if (!index) return;
    rebuilding = true;
    try {
      await Promise.all(index.books.map((b) => core.clearIndex(b.bookId)));
      refreshIndex();
    } catch (err) {
      reportError(err, 'Couldn’t rebuild the search index.');
    } finally {
      rebuilding = false;
    }
  }
  const n = (k: number, one: string, many = `${one}s`) => `${k.toLocaleString()} ${k === 1 ? one : many}`;
</script>

<Group title="Folders">
  {#each lib.folders as f (f)}
    {@const info = folderName(f)}
    <Row label={info.name} description={info.where} icon="folder" keywords="folder watch scan" testid="folder-row">
      {#if paired()}
        <span class="send">Send to Library</span>
        <Switch label="Send {info.name} to your Quire Server" hideLabel checked={sendFolders.includes(f)} onchange={(v) => setSend(f, v)} />
      {/if}
      <IconButton icon="trash" label="Remove {info.name}" size="row" onclick={() => remove(f)} />
    </Row>
  {:else}
    <p class="none" data-always hidden={!search.matches('folders watch scan add')}>Add the folder where you keep your books. Quire adds what’s in it and checks for new books each time you come back.</p>
  {/each}
  {#if lib.ingest}
    <div class="scan" role="status" data-always>
      <span class="tabular">Adding books · {lib.ingest.done} of {lib.ingest.total}</span>
      <ProgressBar value={lib.ingest.total ? lib.ingest.done / lib.ingest.total : undefined} label="Adding books" />
    </div>
  {/if}
  <Row label="Add a folder" icon="plus" keywords="folder watch import directory saf" onclick={addFolder} testid="add-folder" />
  {#if lib.folders.length}
    <Row label="Rescan folders now" icon="history" keywords="scan refresh folder" onclick={rescan} disabled={rescanning} testid="rescan" />
  {/if}
</Group>

<Group title="Storage">
  <Row label="Books on this {platform.form === 'tablet' ? 'tablet' : 'phone'}" description="Imported books and the books in your folders." keywords="imported space size storage" value={local ? `${n(local.count, 'book')} · ${formatBytes(local.bytes)}` : ''} />
  {#if paired()}
    <Row
      label="Downloads from your Quire Server"
      description="Removed to make room when they pass the limit."
      keywords="download space storage limit sync"
      value={downloads ? `${formatBytes(downloads.bytes)}${downloads.limitMb ? ` of ${formatBytes(downloads.limitMb * 1024 * 1024)}` : ''}` : ''}
      onclick={() => openSync()}
    />
  {/if}
  <Row label="Show “Continue reading”" description="The books you’re reading, at the top of your library." keywords="library home recent">
    <Switch label="Show Continue reading" hideLabel checked={m.showContinueReading} onchange={(v) => set('showContinueReading', v)} />
  </Row>
</Group>

<Group title="Search">
  <Row label="Search inside books" description="Index the text of your books so Search finds words in them." keywords="index full text search">
    <Switch label="Search inside books" hideLabel checked={m.indexing} onchange={(v) => set('indexing', v)} />
  </Row>
  {#if m.indexing}
    <Row
      label="Text search index"
      description={index ? (index.done >= index.total ? 'Every book is searchable.' : index.paused ? 'Paused while you read.' : 'Indexing in the background.') : undefined}
      keywords="index rebuild full text"
      testid="index-status"
    >
      <span class="count tabular">{index ? `${index.done.toLocaleString()} of ${index.total.toLocaleString()}` : ''}</span>
      <Button variant="ghost" size="sm" loading={rebuilding} disabled={!index?.total} onclick={rebuild}>Rebuild</Button>
    </Row>
    {#if index && index.total && index.done < index.total}
      <div class="bar" data-always hidden={!search.matches('index progress')}><ProgressBar value={index.done / index.total} label="Indexing" /></div>
    {/if}
    <Row label="Index only while charging" description="Saves battery on long libraries." keywords="battery power index">
      <Switch label="Index only while charging" hideLabel checked={m.indexOnlyWhileCharging} onchange={(v) => set('indexOnlyWhileCharging', v)} />
    </Row>
  {/if}
</Group>

<style>
  .send { font-size: var(--text-xs); color: var(--muted); white-space: nowrap; }
  .none { margin: var(--space-2) 0; font-size: var(--text-sm); line-height: 1.5; color: var(--muted); }
  .none[hidden], .bar[hidden] { display: none; }
  .scan { display: flex; flex-direction: column; gap: var(--space-2); padding: var(--space-2) 0 var(--space-3); font-size: var(--text-xs); color: var(--muted); }
  .count { font-size: var(--text-sm); color: var(--muted); }
  .bar { padding: 0 0 var(--space-3); }
  :global(.m-row) :global(.lead) { color: var(--muted); }
</style>
