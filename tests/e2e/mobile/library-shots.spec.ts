import { type Page } from '@playwright/test';
import { test, expect, boot } from './helpers';

// Library + Search screenshots (M3) for review against docs/mobile/mockups (phone-library-*, phone-book-sheet-*,
// tablet-library-*). On demand: SHOTS=1 SHOTS_DIR=… npx playwright test mobile/library-shots
test.skip(!process.env.SHOTS, 'screenshots only on demand (SHOTS=1)');

const OUT = process.env.SHOTS_DIR ?? 'test-results/mobile-shots';

/** Paired, with a few Synced Books in their download states (the fake core has no server). */
async function syncedStates(page: Page) {
  await page.evaluate(async () => {
    const g = globalThis as any;
    const api = g.__QUIRE_FAKE__.api;
    const list = api.listBooks.bind(api);
    const states: Record<string, object> = {
      'A Legacy Edition': { synced: true, available: false, downloadState: 'none', fileSize: 1468006 },
      'Kindle Keepsake': { synced: true, available: false, downloadState: 'downloading', fileSize: 2400000 },
      'Small Hours': { available: false },
      'Two Openings': { synced: true, available: true, downloadState: 'downloaded', kept: true },
    };
    const patch = (b: any) => (states[b.title] ? { ...b, ...states[b.title] } : b);
    api.listBooks = async (q: unknown) => (await list(q)).map(patch);
    const get = api.getBook.bind(api);
    api.getBook = async (id: string) => patch(await get(id));
    const m = g.__QUIRE_MOBILE_LIBRARY__;
    m.sync.status = { state: 'idle', serverUrl: 'https://quire.example.com', lanUrl: null, deviceName: 'Pixel 8', lastSync: Date.now() - 120000, message: null, pending: 0, via: null };
    const all = await api.listBooks({});
    const k = all.find((b: any) => b.title === 'Kindle Keepsake');
    if (k) m.sync.downloads[k.id] = { done: 38, total: 100 };
    await m.reload();
  });
}

async function settle(page: Page) {
  await page.evaluate(() =>
    Promise.race([
      Promise.all([...document.images].filter((i) => i.getBoundingClientRect().top < innerHeight).map((i) => i.decode().catch(() => {}))),
      new Promise((r) => setTimeout(r, 2500)),
    ]),
  );
  await page.waitForTimeout(450);
}

for (const theme of ['dark', 'solarized-light']) {
  test(`library ${theme}`, async ({ page, form }, info) => {
    test.setTimeout(120_000);
    const tag = `${info.project.name}-${theme}`;
    const shot = async (name: string) => {
      await settle(page);
      await page.screenshot({ path: `${OUT}/${name}-${tag}.png` });
    };
    await page.emulateMedia({ colorScheme: theme === 'dark' ? 'dark' : 'light' }); // follow-the-system is on by default
    await boot(page, form, theme);
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.setInsets({ top: 32, bottom: 24 }));
    await expect(page.getByTestId('library-book').first()).toBeVisible();
    await syncedStates(page);
    await shot('m3-library');

    // book sheet / side panel
    await page.evaluate(async () => {
      const m = (globalThis as any).__QUIRE_MOBILE_LIBRARY__;
      const b = m.lib.books.find((x: any) => x.title === 'A Legacy Edition');
      m.ui.sheet = { id: b.id, owner: 'library' };
    });
    await expect(page.getByTestId('book-details')).toBeVisible();
    await shot('m3-book-sheet');
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());

    // filter
    await page.getByTestId('library-scroller').evaluate((el) => el.scrollTo({ top: 0 }));
    await page.getByTestId('filter-button').click();
    await expect(page.getByTestId('filter-options')).toBeVisible();
    await shot('m3-filter');
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());

    // list view
    await page.getByTestId(form === 'phone' ? 'view-toggle' : 'library-scroller').first().evaluate(() => (globalThis as any).__QUIRE__.settings.set('library', { view: 'list', sort: 'recent', reverse: false }));
    await shot('m3-list');
    await page.evaluate(() => (globalThis as any).__QUIRE__.settings.set('library', { view: 'grid', sort: 'recent', reverse: false }));

    // selection mode
    await page.getByTestId('library-scroller').evaluate((el) => el.scrollTo({ top: 400 }));
    await page.evaluate(() => (globalThis as any).__QUIRE__.commands.execute('library.select'));
    await page.getByTestId('library-book').nth(1).click();
    await page.getByTestId('library-book').nth(2).click();
    await shot('m3-select');
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());

    // search
    await page.evaluate(() => (globalThis as any).__QUIRE_MOBILE__.setTab('search'));
    await page.getByTestId('search-field').fill('the');
    await page.getByTestId('search-field').press('Enter');
    await page.waitForTimeout(900);
    await shot('m3-search');
  });

  test(`empty library ${theme}`, async ({ page, form }, info) => {
    await page.emulateMedia({ colorScheme: theme === 'dark' ? 'dark' : 'light' });
    await page.goto(`/?form=${form}&empty`);
    await expect(page.getByTestId('library-empty')).toBeVisible();
    await page.evaluate((t) => (globalThis as any).__QUIRE__.settings.set('theme', t), theme);
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.setInsets({ top: 32, bottom: 24 }));
    await settle(page);
    await page.screenshot({ path: `${OUT}/m3-empty-${info.project.name}-${theme}.png` });
  });
}
