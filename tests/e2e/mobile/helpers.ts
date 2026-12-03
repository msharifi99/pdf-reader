import { type Page } from '@playwright/test';
import { test as base, expect } from '../helpers/test';

/** Set per project in playwright.config.ts: which mobile shell the app boots (`?form=`). */
export interface MobileOptions {
  form: 'phone' | 'tablet';
}

export const test = base.extend<MobileOptions>({ form: ['phone', { option: true }] });
export { expect };

/** Boot the mobile shell in this project's form, optionally in a theme. */
export async function boot(page: Page, form: string, theme?: string) {
  await page.goto(`/?form=${form}`);
  await expect(page.getByTestId('mobile-shell')).toBeVisible();
  if (theme) {
    // Android follows the system theme by default: a chosen theme stops that (as picking a tile does)
    await page.evaluate((t) => {
      const s = (globalThis as any).__QUIRE__.settings;
      s.set('followSystem', false);
      s.set('theme', t);
    }, theme);
    await expect(page.locator('html')).toHaveAttribute('data-theme', theme);
  }
}

/** Android back (button or gesture), as the native side delivers it. */
export const pressBack = (page: Page) => page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());
export const backState = (page: Page) =>
  page.evaluate(() => {
    const m = (globalThis as any).__QUIRE_MOBILE__;
    return { layers: [...m.back.layers] as string[], exits: m.back.exits as number, tab: m.nav.tab as string };
  });
