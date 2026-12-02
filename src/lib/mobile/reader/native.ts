/**
 * The reader's calls into native Android (M9) and its reading preferences (`settings.mobile`, DESIGN §5.6).
 * Off Android the commands reject with `Unsupported`; every call here swallows that.
 */
import { core } from '../../core/core';
import { platform } from '../../platform';
import { settings, type MobilePrefs } from '../../stores/settings.svelte';

const quiet = (p: Promise<unknown>) => void p.catch((e) => console.debug('[reader] native', e));

/** Reader chrome hidden: system bars hidden (a swipe from the edge shows them transiently). §2.7 */
export function immersive(on: boolean, keepStatusBar: boolean): void {
  if (platform.form !== 'desktop') quiet(core.androidImmersive(on, keepStatusBar));
}
/** Window brightness 0..1 while a book is open; null gives it back to the system. */
export function brightness(level: number | null): void {
  if (platform.form !== 'desktop') quiet(core.androidBrightness(level));
}
/** 'lock' keeps the current orientation, 'system' follows auto-rotate again. §5.4.10 */
export function lockOrientation(lock: boolean): void {
  if (platform.form !== 'desktop') quiet(core.androidOrientation(lock ? 'lock' : 'system'));
}

/** The Android share sheet (a passage with its citation, highlights as a file, the book's file). Elsewhere: Web Share, else the clipboard. */
export async function share(req: { text?: string; path?: string; title?: string; mime?: string; filename?: string }): Promise<'shared' | 'copied' | 'none'> {
  if (platform.android) {
    quiet(core.androidShare(req));
    return 'shared';
  }
  if (req.text && navigator.share) {
    await navigator.share({ text: req.text, title: req.title }).catch(() => {});
    return 'shared';
  }
  if (req.text) {
    await navigator.clipboard?.writeText(req.text).catch(() => {});
    return 'copied';
  }
  return 'none';
}

/** Settings › Reading. Reactive. */
export const prefs = (): MobilePrefs => settings.value.mobile;
export function setPref<K extends keyof MobilePrefs>(key: K, value: MobilePrefs[K]): void {
  settings.update('mobile', (m) => ({ ...m, [key]: value }));
}

/** The one-time "Tap the middle for tools" hint (device-local, not a setting). */
const HINT = 'quire.readerHint';
export function hintShown(): boolean {
  try {
    if (localStorage.getItem(HINT)) return true;
    localStorage.setItem(HINT, '1');
  } catch {
    return true;
  }
  return false;
}
