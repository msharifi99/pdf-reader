import { type Page } from '@playwright/test';
import { test, expect, boot, pressBack, backState } from './helpers';

// Mobile Library (M3, DESIGN.md §5.1, §5.3): phone and tablet, against the fake core's sample library.

const L = (page: Page) => page.evaluate(() => (globalThis as any).__QUIRE_MOBILE_LIBRARY__);
const bookId = (page: Page, title: string) =>
  page.evaluate(async (t) => {
    const all = await (globalThis as any).__QUIRE_FAKE__.api.listBooks({});
    return all.find((b: any) => b.title === t).id as string;
  }, title);
/** The book's details: bottom sheet on phones, side panel on tablets. */
const details = (page: Page) => page.getByTestId('book-details');
async function openDetails(page: Page, title: string) {
  const id = await bookId(page, title);
  await page.evaluate((i) => ((globalThis as any).__QUIRE_MOBILE_LIBRARY__.ui.sheet = { id: i, owner: 'library' }), id);
  await expect(details(page)).toBeVisible();
  await expect(details(page)).toContainText(title);
  return id;
}

test('greeting, continue reading, grid; a tap opens the book and Back returns', async ({ page, form }) => {
  await boot(page, form);
  await expect(page.getByTestId('app-bar')).toContainText(/Good (morning|afternoon|evening|night)/);
  await expect(page.getByTestId('continue-reading').locator('[data-book-id]')).toHaveCount(3);
  await expect(page.getByTestId('shelf-heading')).toContainText(/Library · \d+/);
  // virtualised: far fewer tiles exist than books
  const n = Number((await page.getByTestId('shelf-heading').textContent())!.match(/\d+/)![0]);
  const tiles = await page.getByTestId('book-grid').getByTestId('library-book').count();
  expect(tiles).toBeGreaterThan(0);
  expect(tiles).toBeLessThan(n);
  await page.getByTestId('book-grid').getByTestId('library-book').first().click();
  await expect(page.getByTestId('reader-layer')).toBeVisible();
  await pressBack(page);
  await expect(page.getByTestId('reader-layer')).toHaveCount(0);
  await expect(page.getByTestId('mobile-library')).toBeVisible();
});

test('long-press opens the book details; actions run the library commands', async ({ page, form }) => {
  await boot(page, form);
  const tile = page.getByTestId('book-grid').getByTestId('library-book').first();
  const title = (await tile.locator('.title').textContent())!.trim();
  await tile.click({ button: 'right' }); // a mouse right-click = long-press
  await expect(details(page)).toBeVisible();
  await expect(details(page)).toContainText(title);
  await expect(page.getByTestId(form === 'phone' ? 'book-sheet' : 'book-panel')).toBeVisible();
  await page.getByTestId('book-mark-finished').click();
  await expect(page.getByTestId('book-mark-unread')).toBeVisible();
  const id = await tile.getAttribute('data-book-id');
  expect(await page.evaluate(async (i) => (await (globalThis as any).__QUIRE_FAKE__.api.getBook(i)).status, id)).toBe('finished');
  await pressBack(page);
  await expect(details(page)).toHaveCount(0);
});

test('sort and filter change what the grid lists', async ({ page, form }) => {
  await boot(page, form);
  await page.getByTestId('sort-button').click();
  await page.getByTestId('sort-title').click();
  await expect(page.getByTestId('sort-options')).toBeHidden();
  expect(await page.evaluate(() => (globalThis as any).__QUIRE__.settings.value.library.sort)).toBe('title');
  await expect(page.getByTestId('sort-button')).toContainText('Title');
  const count = async () => Number((await page.getByTestId('shelf-heading').textContent())!.match(/\d+/)![0]);
  const all = await count();
  await page.getByTestId('filter-button').click();
  await page.getByTestId('filter-finished').click();
  await expect.poll(count).toBeLessThan(all);
  if (form === 'phone') await page.getByTestId('filter-reset').click();
  else await page.locator('.reset').click();
  await expect.poll(count).toBe(all);
});

test('collections: create one from the chip row, add a book, filter by it', async ({ page, form }) => {
  await boot(page, form);
  await page.getByTestId('chip-new').click();
  await page.getByTestId('collection-dialog').getByRole('textbox').fill('Beach reads');
  await page.getByRole('button', { name: 'Create' }).click();
  const chip = page.getByTestId('chip-collection').filter({ hasText: 'Beach reads' });
  await expect(chip).toBeVisible();
  await openDetails(page, 'Dune');
  await page.getByTestId('book-collections').click();
  await page.getByTestId('collection-Beach reads').click();
  await expect(chip).toContainText('1');
  await pressBack(page); // collections sheet
  await pressBack(page); // details
  await chip.click();
  await expect(page.getByTestId('shelf-heading')).toContainText('1');
  await expect(page.getByTestId('book-grid').getByTestId('library-book')).toHaveCount(1);
});

test('selection mode: hides the bottom navigation, counts, Back leaves', async ({ page, form }) => {
  await boot(page, form);
  await openDetails(page, 'Dune');
  await page.getByTestId('book-select').click();
  await expect(page.getByTestId('select-count')).toHaveText('1 selected');
  expect(await page.evaluate(() => (globalThis as any).__QUIRE_MOBILE__.nav.hideBar)).toBe(true);
  await page.getByTestId('book-grid').getByTestId('library-book').first().click();
  await expect(page.getByTestId('select-count')).toHaveText(/[12] selected/);
  expect((await backState(page)).layers).toContain('selection');
  await pressBack(page);
  await expect(page.getByTestId('select-count')).toHaveCount(0);
  expect(await page.evaluate(() => (globalThis as any).__QUIRE_MOBILE__.nav.hideBar)).toBe(false);
});

test('remove asks first, then Undo brings the book back', async ({ page, form }) => {
  await boot(page, form);
  const id = await openDetails(page, 'Walden');
  await page.getByTestId('book-remove').click();
  await expect(page.getByTestId('remove-dialog')).toContainText('The file stays where it is.');
  await page.getByTestId('remove-confirm').click();
  await expect(page.locator(`[data-book-id="${id}"]`)).toHaveCount(0);
  await page.getByRole('button', { name: 'Undo' }).click();
  await expect.poll(() => page.evaluate((i) => (globalThis as any).__QUIRE_MOBILE_LIBRARY__.lib.books.some((b: any) => b.id === i), id)).toBe(true);
});

test('Synced Books show their download states; missing files say so', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(async () => {
    const g = globalThis as any;
    const api = g.__QUIRE_FAKE__.api;
    const list = api.listBooks.bind(api);
    const get = api.getBook.bind(api);
    const states: Record<string, object> = {
      Dune: { synced: true, available: false, downloadState: 'none', fileSize: 1468006 },
      Walden: { available: false },
      Maus: { synced: true, available: false, downloadState: 'downloading', fileSize: 2400000 },
    };
    const patch = (b: any) => (states[b.title] ? { ...b, ...states[b.title] } : b);
    api.listBooks = async (q: unknown) => (await list(q)).map(patch);
    api.getBook = async (id: string) => patch(await get(id));
    const m = g.__QUIRE_MOBILE_LIBRARY__;
    m.sync.status = { state: 'idle', serverUrl: 'x', lanUrl: null, deviceName: 'P', lastSync: Date.now(), message: null, pending: 0, via: null };
    const maus = (await api.listBooks({})).find((b: any) => b.title === 'Maus');
    m.sync.downloads[maus.id] = { done: 38, total: 100 };
    await m.reload();
  });
  await expect(page.getByTestId('sync-status').or(page.getByTestId('rail-sync'))).toBeVisible();
  await page.evaluate(() => (globalThis as any).__QUIRE__.settings.set('library', { view: 'list', sort: 'title', reverse: false }));
  const row = (t: string) => page.getByTestId('library-book').filter({ hasText: t }).first();
  await row('Dune').scrollIntoViewIfNeeded();
  await expect(row('Dune')).toContainText('1.4 MB');
  await openDetails(page, 'Dune');
  await expect(page.getByTestId('book-status')).toContainText(`not on this ${form}`);
  await expect(page.getByTestId('book-download')).toBeVisible();
  await expect(page.getByTestId('book-keep')).toBeVisible();
  await pressBack(page);
  await openDetails(page, 'Maus');
  await expect(page.getByTestId('book-cancel-download')).toContainText('38% · Cancel');
  await pressBack(page);
  await openDetails(page, 'Walden');
  await expect(page.getByTestId('book-status')).toContainText('File not found');
  await expect(page.getByTestId('book-locate')).toBeVisible();
});

test('empty library: Import books calls the Android picker and reports what was added', async ({ page, form }) => {
  await page.goto(`/?form=${form}&empty`);
  await expect(page.getByTestId('library-empty')).toContainText('Bring your books');
  await page.evaluate(() => {
    const f = (globalThis as any).__QUIRE_FAKE__;
    f.api.androidImportFiles = async () => {
      const id = f.addFixture('reflow/epub3.epub', { title: 'Imported One' });
      return [await f.api.getBook(id)];
    };
  });
  await page.getByTestId('empty-import').click();
  await expect(page.getByText('Added “Imported One”')).toBeVisible();
  await expect(page.getByTestId('library-book').filter({ hasText: 'Imported One' })).toBeVisible();
});

test('Add books: import and add a folder are commands; folders are listed and removable', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(() => {
    const f = (globalThis as any).__QUIRE_FAKE__;
    f.api.androidPickFolder = async () => {
      await f.api.addWatchedFolder('content://com.android.externalstorage.documents/tree/primary%3ABooks%2FFiction');
      return { uri: 'x', name: 'Fiction' };
    };
  });
  await page.getByTestId('add-books').click();
  await page.getByTestId('add-folder').click();
  await expect.poll(() => page.evaluate(() => (globalThis as any).__QUIRE_MOBILE_LIBRARY__.lib.folders.length)).toBe(1);
  await page.getByTestId('add-books').click();
  await expect(page.getByTestId('watched-folder')).toContainText('Books/Fiction');
  await page.getByTestId('watched-folder').getByRole('button').click();
  await expect(page.getByTestId('watched-folder')).toHaveCount(0);
});
