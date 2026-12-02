/**
 * Mobile library state and actions (DESIGN.md §5.1, §5.3). The data, filters and every book action are the desktop
 * library's (`lib`, `library.*` Commands); this adds what only touch needs: the open Book sheet, selection mode, the
 * remove confirmation, Android import / folder picking, and the per-tile status (§5.1.1).
 *
 *   ui.sheet = { id, owner }      the Book sheet / side panel (owner = the tab that hosts it)
 *   startSelect(id) / endSelect() / toggleSelect(id)
 *   askRemove(books)              the confirmation dialog, then `library.remove` / `library.removeFromRemote`
 *   tileState(book)               badge + the meta line's right-hand status
 */
import type { Book, Collection } from '../../core/bindings';
import { core, coreMode, isTauri } from '../../core/core';
import { commands, type Command } from '../../commands';
import { addWatchedFolder, installLibrary, lib, loadFolders, reload, scheduleReload } from '../../library/library.svelte';
import { isDone, percent } from '../../library/format';
import { installSync, paired, sync } from '../../sync/sync.svelte';
import { indexProgress } from '../../indexing/progress.svelte';
import { back, platform } from '../../platform';
import { reportError } from '../../shell/errors.svelte';
import { toast } from '../../ui';
import { nav } from '../nav.svelte';

export type Owner = 'library' | 'search';

export const ui = $state({
  /** The Book sheet (phone) / side panel (tablet). */
  sheet: null as { id: string; owner: Owner } | null,
  /** The per-book Collections check list. */
  collectionsFor: null as string | null,
  selecting: false,
  selected: [] as string[],
  /** Books waiting for "Remove from library?" */
  removing: null as Book[] | null,
});

export const device = (): string => (platform.form === 'tablet' ? 'tablet' : 'phone');

// ---- per-book state (§5.1.1) ----------------------------------------------------------------

/** In the Remote Library but its file is not on this device (yet). */
export const cloudOnly = (b: Book): boolean => b.synced && !b.available && b.downloadState !== 'downloaded';
/** A file Quire knew about is gone (folder unmounted, permission revoked, deleted). */
export const isMissing = (b: Book): boolean => !b.available && !cloudOnly(b);
export const isDownloading = (b: Book): boolean => !!sync.downloads[b.id] || b.downloadState === 'downloading';
export const isQueued = (b: Book): boolean => !sync.downloads[b.id] && b.downloadState === 'queued';

export function formatSize(bytes: number): string {
  if (!bytes) return '';
  if (bytes < 1024 * 1024) return `${Math.max(1, Math.round(bytes / 1024))} KB`;
  if (bytes < 1024 ** 3) return `${(bytes / 1024 ** 2).toFixed(1).replace(/\.0$/, '')} MB`;
  return `${(bytes / 1024 ** 3).toFixed(1).replace(/\.0$/, '')} GB`;
}

export interface TileState {
  /** cover badge, top-right */
  badge: 'cloud' | 'ring' | 'queued' | 'warning' | null;
  /** 0..1 for the download ring */
  ring: number;
  /** the meta line's right-hand status ("68%", "1.4 MB", "New", "Waiting") */
  meta: string;
  check: boolean;
  missing: boolean;
}

export function downloadFraction(b: Book): number {
  const d = sync.downloads[b.id];
  return d?.total ? d.done / d.total : 0;
}

/** One status per tile, in DESIGN's priority order: missing · downloading · queued · cloud size · progress · ✓ · New. */
export function tileState(b: Book): TileState {
  const s: TileState = { badge: null, ring: 0, meta: '', check: false, missing: false };
  if (isMissing(b)) return { ...s, badge: 'warning', meta: 'File missing', missing: true };
  if (isDownloading(b)) return { ...s, badge: 'ring', ring: downloadFraction(b), meta: percent(downloadFraction(b)) };
  if (isQueued(b)) return { ...s, badge: 'queued', meta: 'Waiting' };
  if (cloudOnly(b)) return { ...s, badge: 'cloud', meta: formatSize(b.fileSize) };
  if (isDone(b)) return { ...s, check: true };
  if (b.progress) return { ...s, meta: percent(b.progress) };
  if (!b.lastOpenedAt) return { ...s, meta: 'New' };
  return s;
}

/** Imported copies live in the app's own storage; everything else came from a picked folder. */
export const isImported = (b: Book): boolean => !!b.path && /[\\/]files[\\/]library[\\/]/.test(b.path);

/** "Books/Fiction" for a path or a SAF tree URI. */
export function folderOf(path: string | null): string {
  if (!path) return '';
  let p = path;
  try {
    p = decodeURIComponent(path);
  } catch {
    /* keep it raw */
  }
  p = p.replace(/^content:\/\/[^/]+\/tree\/[^/]*?(?:%3A|:)/i, '').replace(/^.*?primary:/, '');
  const parts = p.split(/[\\/:]/).filter(Boolean);
  return parts.slice(-3, -1).join('/') || parts.at(-2) || '';
}

/** A watched folder's display name (Android lists SAF tree URIs). */
export function folderName(uri: string): string {
  let p = uri;
  try {
    p = decodeURIComponent(uri);
  } catch {
    /* raw */
  }
  return p.replace(/^.*?primary:/, '').split(/[\\/:]/).filter(Boolean).slice(-2).join('/') || p;
}

// ---- book sheet / selection / remove ----------------------------------------------------------

export function showBook(b: Pick<Book, 'id'>, owner: Owner = 'library'): void {
  if (ui.selecting) return toggleSelect(b.id);
  ui.sheet = { id: b.id, owner };
}

let unSelect: (() => void) | null = null;
export function startSelect(id?: string): void {
  ui.sheet = null;
  ui.selecting = true;
  ui.selected = id ? [id] : [];
  nav.hideBar = true;
  unSelect ??= back.push('selection', () => {
    unSelect = null;
    endSelect();
  });
}
export function endSelect(): void {
  ui.selecting = false;
  ui.selected = [];
  nav.hideBar = false;
  unSelect?.();
  unSelect = null;
}
export function toggleSelect(id: string): void {
  ui.selected = ui.selected.includes(id) ? ui.selected.filter((x) => x !== id) : [...ui.selected, id];
  if (!ui.selected.length) endSelect();
}

export function askRemove(books: Book[]): void {
  if (books.length) ui.removing = books;
}
/** After the confirmation: Synced Books go to the server's Trash (every device); Local Books leave this library. */
export async function confirmRemove(books: Book[]): Promise<void> {
  ui.removing = null;
  if (ui.sheet && books.some((b) => b.id === ui.sheet!.id)) ui.sheet = null;
  if (ui.selecting) endSelect();
  for (const b of books) await commands.execute(b.synced ? 'library.removeFromRemote' : 'library.remove', { bookId: b.id });
}

/** Run a `library.*` Command for every selected book, then leave selection mode. */
export async function forSelected(id: string): Promise<void> {
  const ids = [...ui.selected];
  endSelect();
  for (const bookId of ids) await commands.execute(id, { bookId });
}

// ---- collections -----------------------------------------------------------------------------

export async function setKeepOffline(c: Collection): Promise<void> {
  try {
    await core.keepCollectionOffline(c.id, !c.keepOffline);
    await reload();
  } catch (err) {
    reportError(err, 'Couldn’t change that.');
  }
}
export async function deleteCollection(c: Collection): Promise<void> {
  try {
    await core.deleteCollection(c.id);
    if (lib.query.collection === c.id) lib.query.collection = null;
    await reload();
    toast(`Deleted “${c.name}”. Its books are still in your library.`);
  } catch (err) {
    reportError(err, 'Couldn’t delete that collection.');
  }
}

// ---- import and folders (§5.1.6) --------------------------------------------------------------

/** The desktop app opened with `?form=` (development): use its own pickers. */
const desktopTauri = () => isTauri() && !platform.android;

/**
 * "Import files": the system picker copies the chosen files into Quire. Known files re-link instead of duplicating.
 * Resolves the books it returned (empty when cancelled).
 */
export async function importFiles(): Promise<Book[]> {
  if (desktopTauri()) {
    await commands.execute('app.openFile');
    return [];
  }
  let known: Set<string>;
  let got: Book[];
  try {
    known = new Set((await core.listBooks({})).map((b) => b.id));
    got = await core.androidImportFiles();
  } catch (err) {
    reportError(err, 'Couldn’t import those files.');
    return [];
  }
  if (!got.length) return got;
  const fresh = got.filter((b) => !known.has(b.id)).length;
  const first = got.find((b) => !known.has(b.id));
  toast(!first ? 'Already in your library' : fresh === 1 ? `Added “${first.title}”` : `Added ${fresh} books`);
  await reload();
  return got;
}

/** "Add a folder": a SAF tree, read in place, rescanned each time the app resumes. */
export async function addFolder(): Promise<boolean> {
  if (desktopTauri()) return addWatchedFolder();
  try {
    const f = await core.androidPickFolder();
    if (!f) return false;
    await loadFolders();
    scheduleReload(0);
    return true;
  } catch (err) {
    reportError(err, 'Couldn’t add that folder.');
    return false;
  }
}

export async function removeFolder(path: string): Promise<void> {
  try {
    await core.removeWatchedFolder(path);
    await loadFolders();
    scheduleReload(0);
  } catch (err) {
    reportError(err, 'Couldn’t remove that folder.');
  }
}

/** Pull to sync: sync now, and rescan the picked folders (DESIGN: rescanned on pull-to-sync). */
export async function syncNow(): Promise<void> {
  await Promise.allSettled([commands.execute('app.syncNow'), core.rescanWatchedFolders()]);
}

/** "Locate file" for a missing book: pick it again; a fingerprint match re-links it. */
export async function locate(b: Book): Promise<void> {
  const got = await importFiles();
  if (!got.length) return;
  if (!got.some((x) => x.id === b.id)) toast('That’s a different file', { kind: 'error' });
}

// ---- install (once) --------------------------------------------------------------------------

let installed = false;
export function installMobileLibrary(): void {
  if (installed) return;
  installed = true;
  installLibrary();
  installSync();
  void indexProgress.start().catch(() => {});
  void loadFolders().catch(() => {});
  const cmd = (id: string, title: string, run: Command['run'], keywords: string[] = []): Command => ({ id, title, category: 'Library', contexts: [], keywords, run });
  // Registered after installLibrary(), so `library.addFolder` replaces the desktop folder dialog.
  commands.register([
    cmd('library.import', 'Import books', () => importFiles(), ['add', 'open', 'file']),
    cmd('library.addFolder', 'Add a folder', () => addFolder(), ['watch', 'folder']),
    cmd('library.select', 'Select books', (args) => startSelect((args as { bookId?: string } | undefined)?.bookId)),
  ]);
  if (coreMode() === 'fake') (globalThis as Record<string, unknown>).__QUIRE_MOBILE_LIBRARY__ = {
      ui, lib, sync, paired, reload,
      /** run the real indexer over the fake library now (search specs) */
      indexNow: () => import('../../indexing').then((m) => m.indexLibraryNow()),
    };
}
