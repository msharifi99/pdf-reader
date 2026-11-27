/**
 * Quire Sync on the desktop (PRD phase 2): the status the title bar and Settings › Sync show, Downloads in progress,
 * opening a book that isn't on this Device yet, and the Undo toast when another Device moved the reading position.
 * The engine itself runs in the core; this only listens and asks.
 */
import type { Book, SyncStatus } from '../core/bindings';
import { core, coreEvents } from '../core/core';
import { commands, defineCommand } from '../commands';
import type { Locator } from '../engines/types';
import { dismiss, toast } from '../ui';

export const sync = $state({
  status: null as SyncStatus | null,
  /** Downloads in progress: book id -> bytes. */
  downloads: {} as Record<string, { done: number; total: number }>,
});

export const paired = (): boolean => !!sync.status && sync.status.state !== 'off';

/** The open reader, so a position synced from another Device can move it (with Undo). */
export interface SyncedReader {
  bookId: string;
  here(): Locator | null;
  /** Go to a synced position without saving it back as a new one. */
  syncJump(to: Locator): Promise<void>;
  jump(to: Locator): Promise<void>;
}
let reader: SyncedReader | null = null;
export function provideReader(r: SyncedReader): () => void {
  reader = r;
  return () => {
    if (reader === r) reader = null;
  };
}

/** Settings opens on this section next time (the title bar's sync button). */
let wantedSection: string | null = null;
export function takeSettingsSection(): string | null {
  const s = wantedSection;
  wantedSection = null;
  return s;
}
export function openSyncSettings(): void {
  wantedSection = 'sync';
  void commands.execute('app.settings');
}

type Waiter = (state: string, message: string | null) => void;
const waiters = new Map<string, Waiter[]>();

let installed = false;
export function installSync(): void {
  if (installed) return;
  installed = true;
  void core.syncStatus().then((s) => (sync.status = s), () => {});
  void coreEvents.onSyncStatus((s) => (sync.status = s));
  void coreEvents.onDownloadProgress((d) => {
    if (d.state === 'downloading') sync.downloads[d.bookId] = { done: d.done, total: d.total };
    else {
      delete sync.downloads[d.bookId];
      for (const w of waiters.get(d.bookId) ?? []) w(d.state, d.message);
      waiters.delete(d.bookId);
    }
  });
  void coreEvents.onProgressMoved((m) => {
    const r = reader;
    if (!r || r.bookId !== m.bookId) return; // not open here: the book simply opens at the new place
    const before = r.here();
    void r.syncJump(m.locator as Locator);
    toast(`Moved to where you are on ${m.deviceName}`, {
      action: before ? { label: 'Undo', run: () => void r.jump(before) } : undefined,
    });
  });
  // Not paired yet: the command leads to where pairing happens instead of doing nothing.
  commands.register(
    defineCommand('app.syncNow', async () => {
      if (!paired()) return openSyncSettings();
      try {
        await core.syncNow();
      } catch (err) {
        toast(`Couldn’t sync. ${String((err as { message?: string })?.message ?? '')}`, { kind: 'error' });
      }
    }),
  );
  // Coming back to the window is a good moment to catch up (D12).
  window.addEventListener('focus', () => {
    if (paired()) void core.syncNow().catch(() => {});
  });
}

/**
 * A Synced Book that isn't on this Device: download it first (cancelable from the toast). Resolves with the book as
 * it is now, or null when the download was cancelled or failed (the toast says why).
 */
export async function ensureDownloaded(book: Book): Promise<Book | null> {
  if (book.available || !book.synced) return book;
  const done = new Promise<{ state: string; message: string | null }>((resolve) => {
    waiters.set(book.id, [...(waiters.get(book.id) ?? []), (state, message) => resolve({ state, message })]);
  });
  const t = toast(`Downloading “${book.title}”…`, {
    duration: 0,
    action: { label: 'Cancel', run: () => void core.cancelDownload(book.id) },
  });
  try {
    await core.downloadBook(book.id);
  } catch (err) {
    dismiss(t);
    waiters.delete(book.id);
    toast(`Couldn’t download “${book.title}”. ${String((err as { message?: string })?.message ?? '')}`, { kind: 'error' });
    return null;
  }
  const r = await done;
  dismiss(t);
  if (r.state === 'done') return core.getBook(book.id);
  if (r.state === 'failed') toast(`Couldn’t download “${book.title}”. ${r.message ?? ''}`, { kind: 'error' });
  return null;
}

/** "In the cloud", "Downloading 40%", "Uploading…" for a library tile; null for an ordinary book. */
export function cloudLabel(b: Book): string | null {
  const d = sync.downloads[b.id];
  if (d) return d.total ? `Downloading ${Math.round((d.done / d.total) * 100)}%` : 'Downloading…';
  if (b.uploadState === 'queued') return 'Adding to Library…';
  if (b.uploadState === 'failed') return 'Couldn’t add to Library';
  if (b.synced && !b.available) return b.downloadState === 'queued' ? 'Waiting to download' : 'In the cloud';
  return null;
}
