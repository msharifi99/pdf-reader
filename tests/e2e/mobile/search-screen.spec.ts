import { test, expect, boot, pressBack } from './helpers';

// Mobile Search (M3, DESIGN.md §5.2): titles/authors live, full text from the index, recent searches, Back clears.

test('titles and authors as you type; a result opens the book; the query is remembered', async ({ page, form }) => {
  await boot(page, form);
  await page.getByTestId(form === 'phone' ? 'nav-search' : 'rail-search').click();
  const field = page.getByTestId('search-field');
  await expect(field).toBeFocused();
  await field.fill('melville');
  await expect(page.getByTestId('search-books')).toContainText('Moby-Dick');
  await expect(page.getByTestId('search-books')).toContainText(/Books · \d/);
  // Back with text clears the query, and stays on Search
  await pressBack(page);
  await expect(field).toHaveValue('');
  await expect(page.getByTestId('mobile-search')).toBeVisible();
  await field.fill('moby');
  await page.getByTestId('search-book').filter({ hasText: 'Moby-Dick' }).click();
  await expect(page.getByTestId('reader-layer')).toBeVisible();
  await pressBack(page);
  await field.fill('');
  await expect(page.getByTestId('search-recent').first()).toHaveText('moby');
});

test('full text: indexed passages open the book at the hit', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(async () => {
    const f = (globalThis as any).__QUIRE_FAKE__;
    await f.resetLibrary();
    f.addFixture('reflow/epub3.epub', { title: 'Two Openings' });
    const m = (globalThis as any).__QUIRE_MOBILE_LIBRARY__;
    await m.indexNow();
    await m.reload();
  });
  await page.getByTestId(form === 'phone' ? 'nav-search' : 'rail-search').click();
  await page.getByTestId('search-field').fill('truth universally acknowledged');
  await page.getByTestId('search-field').press('Enter');
  const hit = page.getByTestId('search-hit').first();
  await expect(hit).toBeVisible();
  await expect(hit.locator('mark').first()).toBeVisible();
  await expect(page.getByTestId('search-text')).toContainText('In books');
  await hit.click();
  await expect(page.getByTestId('reader-layer')).toBeVisible();
});

test('no results says so', async ({ page, form }) => {
  await boot(page, form);
  await page.getByTestId(form === 'phone' ? 'nav-search' : 'rail-search').click();
  await page.getByTestId('search-field').fill('zzqxv');
  await page.getByTestId('search-field').press('Enter');
  await expect(page.getByTestId('search-none')).toContainText('No matches for ‘zzqxv’');
});

test('tablet: typing in the library header field continues in Search', async ({ page, form }) => {
  test.skip(form !== 'tablet', 'tablet header');
  await boot(page, form);
  await page.getByTestId('library-search').click();
  await expect(page.getByTestId('mobile-search')).toBeVisible();
  await expect(page.getByTestId('search-field')).toBeFocused();
  await page.keyboard.type('dune');
  await expect(page.getByTestId('search-books')).toContainText('Dune');
});
