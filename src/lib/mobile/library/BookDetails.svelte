<script lang="ts">
  // Book details and actions (DESIGN.md §5.3): the body of the phone's Book sheet and of the tablet's side panel.
  // Every action is a library.* Command (the desktop's), so keyboard, palette and touch do the same thing.
  import type { Book } from '../../core/bindings';
  import { core } from '../../core/core';
  import { commands } from '../../commands';
  import { Button, Icon, ProgressBar, Switch } from '../../ui';
  import type { IconName } from '../../ui/icons';
  import BookCover from '../../library/BookCover.svelte';
  import { ago, FORMAT_LABEL, formatLeft, isDone, minutesLeft, percent } from '../../library/format';
  import { lib, openLibraryBook } from '../../library/library.svelte';
  import { paired } from '../../sync/sync.svelte';
  import { platform } from '../../platform';
  import { reportError } from '../../shell/errors.svelte';
  import { setTab } from '../nav.svelte';
  import { ListRow } from '../ui';
  import {
    askRemove, cloudOnly, device, downloadFraction, folderOf, formatSize, isDownloading, isImported, isMissing, isQueued, locate, startSelect, ui,
  } from './state.svelte';

  interface Props {
    book: Book;
    tablet?: boolean;
    /** close the sheet / panel (before running an action that leaves it) */
    onclose: () => void;
  }
  let { book: b, tablet = false, onclose }: Props = $props();

  const run = (id: string, args: object = {}) => commands.execute(id, { bookId: b.id, ...args });
  const done = $derived(isDone(b));
  const missing = $derived(isMissing(b));
  const cloud = $derived(cloudOnly(b));
  const loading = $derived(isDownloading(b));
  const queued = $derived(isQueued(b));

  let notes = $state(0);
  $effect(() => {
    const id = b.id;
    let live = true;
    core.listAnnotations(id).then((a) => live && (notes = a.filter((x) => x.type !== 'bookmark' && !x.deletedAt).length), () => {});
    return () => void (live = false);
  });

  const status = $derived.by((): { icon: IconName; text: string; warn?: boolean } => {
    const dev = device();
    if (missing) return { icon: 'warning', text: `File not found${folderOf(b.path) ? ` · last seen in ${folderOf(b.path)}` : ''}`, warn: true };
    if (cloud) return { icon: 'cloud', text: `In your Quire library · not on this ${dev}` };
    if (b.synced) return { icon: 'check-circle', text: b.kept ? `Downloaded · kept on this ${dev}` : `Downloaded to this ${dev}` };
    if (b.path && !isImported(b) && folderOf(b.path)) return { icon: 'folder', text: `In ${folderOf(b.path)} (folder)` };
    return { icon: 'phone', text: `Only on this ${dev}` };
  });

  const whole = $derived(minutesLeft({ ...b, progress: 0 }, lib.speed));
  const added = $derived(new Date(b.addedAt).toLocaleDateString(undefined, { day: 'numeric', month: 'short' }));
  const meta = $derived(
    [FORMAT_LABEL[b.format], formatSize(b.fileSize), whole != null ? `About ${formatLeft(whole)!.replace(/ left$/, '').replace('Under a minute', 'a minute')}` : '', `Added ${added}`]
      .filter(Boolean)
      .join(' · '),
  );
  const started = $derived(!!b.progress && !done);
  const readWhen = $derived(b.lastOpenedAt ? (Date.now() - b.lastOpenedAt < 86400000 && new Date(b.lastOpenedAt).getDate() === new Date().getDate() ? 'read today' : `read ${ago(b.lastOpenedAt).toLowerCase()}`) : '');
  const progressLine = $derived([percent(b.progress), formatLeft(minutesLeft(b, lib.speed)), readWhen].filter(Boolean).join(' · '));

  const names = $derived(lib.collections.filter((c) => b.collections.includes(c.id)).map((c) => c.name).join(', '));

  function read() {
    onclose();
    void openLibraryBook(b);
  }
  /** the file itself, through the system share sheet */
  function share() {
    void core.androidShare({ path: b.path, title: b.title, filename: b.path?.split(/[\\/]/).pop() ?? null }).catch((err) => reportError(err, 'Couldn’t share that book.'));
  }
  function cancelDownload() {
    void core.cancelDownload(b.id).catch(() => {});
  }
</script>

<div class="details" class:tablet data-testid="book-details" data-book-id={b.id}>
  <header class="head">
    <span class="cover"><BookCover title={b.title} author={b.author} src={b.coverUrl} missing={missing} /></span>
    <div class="what">
      <h2 class="title">{b.title}</h2>
      {#if b.author}<p class="author">{b.author}</p>{/if}
      <p class="status" class:warn={status.warn} data-testid="book-status"><Icon name={status.icon} size={16} />{status.text}</p>
      <p class="meta tabular">{meta}</p>
      {#if started}
        <div class="prog"><ProgressBar value={b.progress ?? 0} label="Progress" /></div>
        <p class="meta tabular">{progressLine}</p>
      {/if}
    </div>
  </header>

  <div class="buttons">
    {#if missing}
      <Button variant="primary" size="lg" icon="search" full onclick={() => locate(b)} data-testid="book-locate">Locate file</Button>
      <Button variant="secondary" size="lg" icon="trash" full onclick={() => askRemove([b])}>Remove</Button>
    {:else}
      <Button variant="primary" size="lg" icon="book-open" full onclick={read} data-testid="book-read">{done ? 'Read again' : b.progress ? 'Resume' : 'Read'}</Button>
      {#if loading}
        <Button variant="secondary" size="lg" full onclick={cancelDownload} data-testid="book-cancel-download">
          <span class="tabular">{percent(downloadFraction(b))} · Cancel</span>
        </Button>
      {:else if queued}
        <Button variant="secondary" size="lg" full onclick={cancelDownload} data-testid="book-cancel-download">Waiting · Cancel</Button>
      {:else if cloud}
        <Button variant="secondary" size="lg" icon="download" full onclick={() => run('library.download')} data-testid="book-download">Download</Button>
      {:else if platform.android && b.path && b.format !== 'image'}
        <Button variant="secondary" size="lg" icon="share" full onclick={share} data-testid="book-share">Share</Button>
      {/if}
    {/if}
  </div>

  <div class="actions" role="list">
    {#if b.synced}
      <ListRow label="Keep on this {device()}" description="Never removed to free space" icon="lock" testid="book-keep">
        {#snippet trailing()}<Switch checked={b.kept} label="Keep on this {device()}" hideLabel onchange={() => void run('library.keepOnDevice')} />{/snippet}
      </ListRow>
      {#if b.available && !b.kept}
        <ListRow label="Remove download" description="Frees {formatSize(b.fileSize) || 'space'}. Your place and notes stay." icon="download" onclick={() => void run('library.removeDownload')} testid="book-remove-download" />
      {/if}
    {:else if paired() && b.format !== 'image' && !missing}
      <ListRow
        label={b.uploadState === 'queued' ? 'Adding to your Quire library…' : 'Add to Library'}
        description={b.uploadState === 'failed' ? 'Couldn’t upload it. Tap to try again.' : 'Upload it so your other devices get it'}
        icon="cloud"
        disabled={b.uploadState === 'queued'}
        onclick={() => void run('library.addToRemote')}
        testid="book-add-remote"
      />
    {/if}
    <ListRow label="Collections" icon="collection" value={names || undefined} onclick={() => (ui.collectionsFor = b.id)} testid="book-collections" />
    {#if done || b.status === 'reading'}
      <ListRow label="Mark as unread" icon="undo" onclick={() => void run('library.markUnread')} testid="book-mark-unread" />
    {/if}
    {#if !done}
      <ListRow label="Mark as finished" icon="check-circle" onclick={() => void run('library.markFinished')} testid="book-mark-finished" />
    {/if}
    <ListRow label="Edit details" icon="edit" onclick={() => (onclose(), void run('library.editMetadata'))} testid="book-edit" />
    <ListRow label="Highlights & notes" icon="annotations" value={notes ? String(notes) : undefined} onclick={() => (onclose(), setTab('highlights'))} testid="book-highlights" />
    <ListRow label="Select" icon="grid" onclick={() => startSelect(b.id)} testid="book-select" />
    <div class="divider" role="separator"></div>
    <ListRow label="Remove from library…" icon="trash" danger onclick={() => askRemove([b])} testid="book-remove" />
  </div>
</div>

<style>
  .details { padding-bottom: 8px; }
  .head { display: flex; gap: 18px; padding: 4px var(--gutter) 20px; }
  .cover { flex: none; width: 84px; }
  .tablet .cover { width: 120px; }
  .tablet .head { flex-direction: column; gap: 16px; }
  .what { min-width: 0; flex: 1; padding-top: 2px; }
  .title {
    margin: 0;
    font-family: var(--font-display);
    font-size: 21px;
    font-weight: 600;
    line-height: 1.2;
    display: -webkit-box;
    -webkit-line-clamp: 3;
    line-clamp: 3;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }
  .author { margin: 4px 0 0; font-size: var(--text-sm); color: var(--muted); }
  .status, .meta { margin: 0; font-size: var(--text-xs); line-height: 1.5; color: var(--muted); }
  .status { display: flex; align-items: center; gap: 6px; margin-top: 12px; }
  .status :global(svg) { flex: none; }
  .status.warn { color: var(--danger); }
  .prog { margin: 10px 0 4px; }
  .buttons { display: flex; gap: 10px; padding: 0 var(--gutter) 12px; }
  .buttons :global(.btn) { flex: 1; min-width: 0; }
  .tablet .buttons { flex-direction: column; }
  .tablet .buttons :global(.btn) { flex: none; }
  .divider { height: 1px; background: var(--border-soft); margin: 4px var(--gutter); }
</style>
