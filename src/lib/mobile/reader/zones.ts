/** Tap zones (docs/mobile/DESIGN.md §5.4.3). Pure, unit-tested. */

export type TapZones = 'edges' | 'halves' | 'topBottom' | 'forward';
export type TapAction = 'back' | 'next' | 'chrome';

/**
 * What a tap at (x, y) — 0..1 of the page — does. The centre box (30–70 % × 33–67 %) always toggles the chrome.
 * `mirror` swaps back and next (left hand); right-to-left books mirror again, so they cancel out.
 */
export function tapAction(x: number, y: number, zones: TapZones, mirror = false, rtl = false): TapAction {
  if (x >= 0.3 && x <= 0.7 && y >= 0.33 && y <= 0.67) return 'chrome';
  if (zones === 'forward') return 'next';
  if (zones === 'topBottom') return y < 0.5 ? 'back' : 'next';
  const flip = mirror !== rtl;
  const px = flip ? 1 - x : x;
  return px < (zones === 'halves' ? 0.5 : 0.3) ? 'back' : 'next';
}
