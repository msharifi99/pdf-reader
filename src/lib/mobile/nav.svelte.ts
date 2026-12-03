/**
 * Mobile navigation state (DESIGN.md §3.2–3.5). The shell (MobileApp.svelte) renders it; screens call these.
 *
 *   nav.tab                   'library' | 'highlights' | 'search' | 'settings' (settings is a tab on the rail only)
 *   setTab('search')          switch (tapping the current tab again fires onReselect: scroll to top, focus the field)
 *   onReselect('search', cb)  -> unsubscribe
 *   pushScreen('edit-book', () => import('./library/EditBook.svelte'), { bookId })   a full-screen layer, Back pops it
 *   popScreen()               the top pushed screen (what its AppBar Back does: prefer back.handle())
 *   openSettings('sync')      phone: pushes Settings (at that section); rail: the Settings destination
 *   openSync()                phone: pushes the Sync screen; rail: Settings › Sync
 *   nav.hideBar = true        keep the phone bottom navigation away (library selection mode)
 *   nav.settingsSection       the section Settings should show (Settings reads and may write it)
 */
import type { Component } from 'svelte';
import { back, wide } from '../platform';
import { app } from '../stores/app.svelte';

export type Tab = 'library' | 'highlights' | 'search' | 'settings';
type Loader = () => Promise<{ default: Component<any> }>; // eslint-disable-line @typescript-eslint/no-explicit-any

export interface ScreenEntry {
  key: number;
  id: string;
  load: Loader;
  props: Record<string, unknown>;
}

export const nav = $state({
  tab: 'library' as Tab,
  screens: [] as ScreenEntry[],
  settingsSection: null as string | null,
  /** Phone: the bottom navigation slid away on scroll down (the shell sets it). */
  barScrolledAway: false,
  /** Phone: keep the bottom navigation hidden (selection mode). */
  hideBar: false,
  /** Predictive back on a pushed screen (its key) or the reader (READER): progress 0..1 while the finger is down. */
  peek: { key: null as number | null, p: 0, settling: false },
});

export const READER = -1;
/** A gesture handler for back.push that drives `nav.peek` for this layer key. */
export const peekFor = (key: number) => (phase: 'progress' | 'cancel', p: number) => {
  nav.peek = phase === 'cancel' ? { key, p: 0, settling: true } : { key, p, settling: false };
};

const reselect = new Map<Tab, Set<() => void>>();
const removers = new Map<number, () => void>();
let seq = 0;

export function setTab(t: Tab): void {
  if (nav.tab === t) {
    reselect.get(t)?.forEach((cb) => cb());
    return;
  }
  nav.tab = t;
  nav.barScrolledAway = false;
}

export function onReselect(t: Tab, cb: () => void): () => void {
  const set = reselect.get(t) ?? reselect.set(t, new Set()).get(t)!;
  set.add(cb);
  return () => set.delete(cb);
}

export function pushScreen(id: string, load: Loader, props: Record<string, unknown> = {}): number {
  const entry: ScreenEntry = { key: ++seq, id, load, props };
  nav.screens.push(entry);
  removers.set(entry.key, back.push(`screen:${id}`, () => popScreen(entry.key), { gesture: peekFor(entry.key) }));
  return entry.key;
}

/** Pop the top screen, or the one with this key. */
export function popScreen(key?: number): void {
  const i = key === undefined ? nav.screens.length - 1 : nav.screens.findIndex((s) => s.key === key);
  const s = nav.screens[i];
  if (!s) return;
  nav.screens.splice(i, 1);
  removers.get(s.key)?.();
  removers.delete(s.key);
}

const loadSettings: Loader = () => import('./settings/SettingsScreen.svelte');
const loadSync: Loader = () => import('./sync/SyncScreen.svelte');

export function openSettings(section: string | null = null): void {
  nav.settingsSection = section;
  // over the reader the Settings tab would sit hidden underneath it: push it above instead (it pops back to the book)
  if (wide() && app.view !== 'reader') return setTab('settings');
  if (nav.screens.some((s) => s.id === 'settings')) return;
  pushScreen('settings', loadSettings);
}

export function openSync(): void {
  if (wide()) return openSettings('sync');
  if (nav.screens.some((x) => x.id === 'sync')) return;
  pushScreen('sync', loadSync);
}

/**
 * Rotation / split screen: Settings is a pushed screen in compact windows and a rail destination otherwise.
 * The shell calls this whenever the layout flips.
 */
export function adaptToLayout(isWide: boolean): void {
  if (!isWide && nav.tab === 'settings') {
    nav.tab = 'library';
    pushScreen('settings', loadSettings);
  } else if (isWide && nav.screens.some((s) => s.id === 'settings')) {
    for (const s of nav.screens.filter((x) => x.id === 'settings')) popScreen(s.key);
    nav.tab = 'settings';
  }
}

/** Back with nothing else open: a non-Library tab goes to Library (§3.5 #10). */
export function rootBack(): boolean {
  if (nav.tab === 'library') return false;
  setTab('library');
  return true;
}
