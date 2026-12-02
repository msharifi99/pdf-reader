/**
 * The mobile platform layer (docs/mobile/DESIGN.md §2.6, §2.10, §3.1, §3.6, §10.1). Everything mobile reads these;
 * nothing else looks at `navigator.userAgent`.
 *
 *   import { platform, installPlatform, keepScreenOn, volumeKeys, onVolumeKey, haptic } from '$lib/platform';
 *   platform.form          'desktop' | 'phone' | 'tablet'    fixed for the process
 *   platform.window        'compact' | 'medium' | 'expanded' live (rotation, split screen); a phone is always compact
 *   platform.orientation   'portrait' | 'landscape'          live
 *   platform.android       running in the Android app (false in the browser fake core)
 *   platform.keyboard      a hardware keyboard has been used (focus rings and shortcuts come back)
 *   platform.insets        { top, right, bottom, left, ime } in px (the CSS vars are the thing to use in styles)
 *
 * On <html>: data-form, data-window, data-orientation, data-keyboard. CSS vars (src/lib/mobile/mobile.css):
 * --inset-top/right/bottom/left (aliases of the native --safe-*), --ime-bottom.
 */
import type { HapticKind, Insets } from '../core/bindings';
import { core, coreEvents, isTauri } from '../core/core';
import { detectForm, type Form } from './form';
import { installBack } from './back.svelte';

export type WindowClass = 'compact' | 'medium' | 'expanded';

export const platform = $state({
  form: 'desktop' as Form | 'desktop',
  window: 'expanded' as WindowClass,
  orientation: 'landscape' as 'portrait' | 'landscape',
  android: false,
  keyboard: false,
  insets: { top: 0, right: 0, bottom: 0, left: 0, ime: 0 },
});

/** The layout uses the rail and side panels (tablet, medium or expanded window). */
export const wide = (): boolean => platform.form === 'tablet' && platform.window !== 'compact';

export function windowClass(form: Form | 'desktop', width: number): WindowClass {
  if (form === 'phone') return 'compact'; // a 915 × 412 landscape phone is wide but too short for rails (§3.1)
  return width < 600 ? 'compact' : width < 840 ? 'medium' : 'expanded';
}

let installed: (() => void) | null = null;

/** Once, from the mobile shell, before it renders. Returns the uninstaller (tests). */
export function installPlatform(form: Form | null = detectForm()): () => void {
  if (installed) return installed;
  if (!form) return () => {};
  const root = document.documentElement;
  platform.form = form;
  platform.android = isTauri();
  root.dataset.form = form;
  const offs: (() => void)[] = [];

  const measure = () => {
    platform.window = windowClass(form, innerWidth);
    platform.orientation = innerWidth > innerHeight ? 'landscape' : 'portrait';
    root.dataset.window = platform.window;
    root.dataset.orientation = platform.orientation;
  };
  measure();
  addEventListener('resize', measure);
  offs.push(() => removeEventListener('resize', measure));

  const applyInsets = (raw: Insets) => {
    const i = { top: raw.top ?? 0, right: raw.right ?? 0, bottom: raw.bottom ?? 0, left: raw.left ?? 0, ime: raw.ime ?? 0 };
    platform.insets = i;
    // the native side writes these too; writing them here as well covers the fake core
    for (const k of ['top', 'right', 'bottom', 'left'] as const) root.style.setProperty(`--safe-${k}`, `${i[k]}px`);
    root.style.setProperty('--ime-bottom', `${i.ime}px`);
  };
  void core.androidInsets().then(applyInsets, () => {});
  void coreEvents.onInsetsChanged(applyInsets).then((un) => offs.push(un));

  // Keys a soft keyboard does not send (it reports text as keyCode 229): a hardware keyboard is attached (§3.6).
  const onKey = (e: KeyboardEvent) => {
    if (platform.keyboard) return;
    if (e.key === 'Tab' || e.key === 'Escape' || e.ctrlKey || e.metaKey || e.altKey || /^(Arrow|F\d)/.test(e.key)) {
      platform.keyboard = true;
      root.dataset.keyboard = '';
    }
  };
  addEventListener('keydown', onKey, true);
  offs.push(() => removeEventListener('keydown', onKey, true));

  offs.push(installBack());

  installed = () => {
    offs.forEach((f) => f());
    installed = null;
  };
  return installed;
}

/** FLAG_KEEP_SCREEN_ON while a book is open (§6.3). No-op on the desktop. */
export function keepScreenOn(on: boolean): void {
  if (platform.form !== 'desktop') void core.androidKeepScreenOn(on).catch(() => {});
}

/** Volume keys turn pages while on (the reader turns it on only in front, with the setting on, read-aloud off). */
export function volumeKeys(enabled: boolean): void {
  if (platform.form !== 'desktop') void core.androidVolumeKeys(enabled).catch(() => {});
}

/** A volume key while `volumeKeys(true)`. Returns the unsubscriber. */
export function onVolumeKey(cb: (direction: 'up' | 'down') => void): () => void {
  let un: (() => void) | null = null;
  let gone = false;
  void coreEvents.onVolumeKey(cb).then((u) => (gone ? u() : (un = u)));
  return () => {
    gone = true;
    un?.();
  };
}

/**
 * Haptic feedback (§2.10). Never on page turns, scrolling, opening sheets or plain taps.
 * Android: performHapticFeedback (core.androidHaptic), so the system "Touch feedback" setting is respected.
 * Elsewhere (browser fake core): navigator.vibrate, where it works.
 */
export type Haptic = 'longPress' | 'click' | 'confirm' | 'tick' | 'textHandle' | 'reject';
const native: Record<Haptic, HapticKind> = { longPress: 'heavy', click: 'click', confirm: 'confirm', tick: 'tick', textHandle: 'handle', reject: 'reject' };
const patterns: Record<Haptic, number | number[]> = { longPress: 18, click: 8, confirm: [10, 50, 14], tick: 5, textHandle: 4, reject: [16, 60, 16] };
let lastTick = 0;
export function haptic(kind: Haptic): void {
  if (platform.form === 'desktop') return;
  if (kind === 'tick' || kind === 'textHandle') {
    const now = performance.now();
    if (now - lastTick < 80) return; // at most one tick per 80 ms
    lastTick = now;
  }
  if (platform.android) return void core.androidHaptic(native[kind]).catch(() => {});
  try {
    navigator.vibrate?.(patterns[kind]);
  } catch {
    /* blocked without a user gesture: fine */
  }
}
