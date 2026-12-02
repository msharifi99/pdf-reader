/**
 * Which shell to boot. Cheap and synchronous, so main.ts can call it before choosing a chunk.
 *
 *   detectForm()  'phone' | 'tablet' on Android (or when forced), null on the desktop
 *
 * Forcing (browser + fake core only, never inside Tauri): `?form=phone` or `?form=tablet` in the URL.
 * Playwright's mobile projects use it.
 */
import { isTauri } from '../core/core';

export type Form = 'phone' | 'tablet';

export function detectForm(): Form | null {
  if (!isTauri()) {
    const q = new URLSearchParams(location.search).get('form');
    return q === 'phone' || q === 'tablet' ? q : null;
  }
  if (!/Android/i.test(navigator.userAgent)) return null;
  // Configuration.smallestScreenWidthDp: CSS px are dp in the WebView, and the screen does not change with rotation.
  return Math.min(screen.width, screen.height) >= 600 ? 'tablet' : 'phone';
}
