/**
 * Android system bars (DESIGN.md §2.7): window background + bar icon colours follow the theme on screen (built-in,
 * custom, follow-system), and the navigation bar takes the sheet's surface while a bottom sheet's scrim is up.
 *
 *   const release = holdSheetBars();   // a bottom sheet opened (BottomSheet does this); release() on close
 *
 * The reader's immersive mode is the reader's (core.androidImmersive); this only colours.
 */
import { core } from '../core/core';
import { activeTheme } from '../shell/theme.svelte';
import { platform } from './platform.svelte';

const sheets = $state({ n: 0 });

/** A bottom sheet touches the bottom edge: the 3-button bar takes its surface until released. */
export function holdSheetBars(): () => void {
  sheets.n++;
  let done = false;
  return () => {
    if (!done) sheets.n--;
    done = true;
  };
}

const hex = (c: string) => (/^#[0-9a-f]{6}$/i.test(c) ? c.toLowerCase() : /^#[0-9a-f]{3}$/i.test(c) ? `#${[...c.slice(1)].map((x) => x + x).join('')}`.toLowerCase() : null);

/** What to send for this theme / sheet state (pure, for tests). */
export function barsFor(t: { bg: string; surface: string; dark: boolean }, sheetOpen: boolean) {
  const bg = hex(t.bg);
  const surface = hex(t.surface);
  const icons = t.dark ? 'light' : 'dark'; // the 42 % scrim keeps the theme's luminance side, so icons stay
  return {
    background: bg,
    statusIcons: icons,
    navIcons: icons,
    // 3-button navigation: --bg at 92 %, or the sheet's surface while one is open
    navColor: sheetOpen && surface ? surface : bg ? `${bg}eb` : null,
  };
}

/** Once, from the mobile shell. */
export function installSystemBars(): () => void {
  if (platform.form === 'desktop') return () => {};
  return $effect.root(() => {
    let last = '';
    $effect(() => {
      const bars = barsFor(activeTheme(), sheets.n > 0);
      const key = JSON.stringify(bars);
      if (key === last) return;
      last = key;
      void core.androidSystemBars(bars).catch(() => {}); // Unsupported off Android
    });
  });
}
