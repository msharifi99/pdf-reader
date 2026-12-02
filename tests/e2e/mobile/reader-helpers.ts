import type { Page } from '@playwright/test';
import { expect, boot } from './helpers';

// Shared helpers for the mobile reader specs (reader-*.spec.ts). Fake core, fixtures under public/fixtures.

/** Boot the shell, skip the one-time hint, open `path` and wait until the page is laid out. */
export async function openBook(page: Page, form: string, path: string, theme?: string) {
  await page.addInitScript(() => localStorage.setItem('quire.readerHint', '1'));
  await boot(page, form);
  if (theme) {
    // Android follows the system theme by default
    await page.evaluate((t) => {
      const s = (globalThis as any).__QUIRE__.settings;
      s.set('followSystem', false);
      s.set('theme', t);
    }, theme);
    await expect(page.locator('html')).toHaveAttribute('data-theme', theme);
  }
  await page.evaluate((p) => (globalThis as any).__QUIRE__.openDocument(p), path);
  await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-status', 'ready', { timeout: 20_000 });
}

/** Wait until the open book's annotations are loaded (library books only). */
export const annotationsReady = (page: Page) =>
  page.waitForFunction(() => {
    const a = (globalThis as any).__QUIRE_ANNOTATIONS__;
    return a?.store.loaded && a.session === (globalThis as any).__QUIRE_READER__?.session;
  });

export const chrome = (page: Page) => page.getByTestId('mobile-reader').getAttribute('data-chrome');
export const exec = (page: Page, id: string) => page.evaluate((id) => (globalThis as any).__QUIRE__.commands.execute(id), id);
export const where = (page: Page) =>
  page.evaluate(() => (globalThis as any).__QUIRE_READER__.session.location?.progress.fraction as number | undefined);
export const R = <T = any>(page: Page, fn: string) => page.evaluate(`(() => { const q = globalThis.__QUIRE_READER__; return ${fn}; })()`) as Promise<T>;

/** A tap at a fraction of the reading area (the stage), through real touch events. */
export async function tapAt(page: Page, fx: number, fy: number) {
  const box = (await page.getByTestId('reader-stage').boundingBox())!;
  const c = await page.context().newCDPSession(page);
  const x = box.x + box.width * fx;
  const y = box.y + box.height * fy;
  await c.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y, id: 1 }] });
  await page.waitForTimeout(40);
  await c.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
  await c.detach();
}

export const shownChrome = async (page: Page) => {
  await tapAt(page, 0.5, 0.5);
  await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-chrome', 'shown');
};
