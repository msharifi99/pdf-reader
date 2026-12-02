<script lang="ts">
  // Data & backup (DESIGN.md §5.6): export every highlight as Markdown (share sheet), back up Quire to one file,
  // restore from one after a confirmation. Backup and restore are the desktop's core commands and pickers.
  import { Button, Dialog } from '../../../ui';
  import { core, isTauri } from '../../../core/core';
  import { settings } from '../../../stores/settings.svelte';
  import { pickPath, reload, loadFolders } from '../../../library/library.svelte';
  import { reportError } from '../../../shell/errors.svelte';
  import { toast } from '../../../ui';
  import { platform } from '../../../platform';
  import { group, markdown } from '../../highlights/model';
  import { share } from '../../highlights/share';
  import Group from '../Group.svelte';
  import Row from '../Row.svelte';

  let busy = $state<'export' | 'backup' | 'restore' | null>(null);
  let confirm = $state<string | null>(null);
  const confirmOpen = {
    get value() { return confirm !== null; },
    set value(v: boolean) { if (!v) confirm = null; },
  };
  const device = platform.form === 'tablet' ? 'tablet' : 'phone';
  // On Android the system document picker hands over a name or a copy, not a path the user can type (desktop and the browser keep the path pickers).
  const native = isTauri();
  const fileName = (p: string) => decodeURIComponent(p).split(/[\\/:]/).pop() ?? p;

  async function exportAll() {
    busy = 'export';
    try {
      const rows = await core.listAllAnnotations(null);
      const groups = group(rows);
      if (!groups.length) return void toast('No highlights to export yet.');
      const books = await Promise.all(groups.map((g) => core.getBook(g.bookId).catch(() => null)));
      const formats = new Map(books.filter((b) => !!b).map((b) => [b.id, b.format as string]));
      const n = groups.reduce((k, g) => k + g.items.length, 0);
      await share({ text: markdown(groups, formats), filename: 'Quire highlights.md', mime: 'text/markdown', title: `${n} highlights from Quire` });
    } catch (err) {
      reportError(err, 'Couldn’t export your highlights.');
    } finally {
      busy = null;
    }
  }

  async function backup() {
    const dest = native ? null : await pickPath('save', 'Save a Quire backup');
    if (!native && !dest) return;
    busy = 'backup';
    try {
      const saved = native ? await core.androidBackup() : (await core.backup(dest!), fileName(dest!));
      if (saved) toast(`Saved “${saved}”`);
    } catch (err) {
      reportError(err, 'Couldn’t save the backup.');
    } finally {
      busy = null;
    }
  }

  async function chooseRestore() {
    confirm = native ? ((await core.androidPickBackup())?.path ?? null) : await pickPath('open', 'Choose a Quire backup');
  }
  async function restore() {
    const src = confirm;
    confirm = null;
    if (!src) return;
    busy = 'restore';
    try {
      await core.restore(src);
      await settings.reload(); // the backup carries its own settings
      await Promise.all([reload(), loadFolders()]);
      toast(`Restored from “${fileName(src)}”`);
    } catch (err) {
      reportError(err, 'Nothing was changed. Couldn’t restore that backup.');
    } finally {
      busy = null;
    }
  }
</script>

<Group title="Highlights">
  <Row label="Export all highlights" description="Markdown, ready for Obsidian or any notes app." keywords="markdown export notes share obsidian" icon="share" onclick={exportAll} disabled={busy === 'export'} testid="export-highlights" />
</Group>

<Group title="Backup">
  <Row label="Back up Quire" description="One file with your library, progress, highlights, notes and settings. The books themselves stay where they are." keywords="backup save export" icon="export" onclick={backup} disabled={busy === 'backup'} testid="backup" />
  <Row label="Restore from a backup…" description="Quire asks before it changes anything." keywords="restore import backup" icon="import" onclick={chooseRestore} disabled={busy === 'restore'} testid="restore" />
</Group>

<Dialog bind:open={confirmOpen.value} size="sm" title="Restore this backup?" description="Replace this {device}’s library, progress and highlights with the ones in “{confirm ? fileName(confirm) : ''}”? Your book files are not touched.">
  {#snippet footer()}
    <Button variant="subtle" onclick={() => (confirm = null)}>Cancel</Button>
    <Button variant="primary" onclick={restore} data-testid="confirm-restore">Restore</Button>
  {/snippet}
</Dialog>
