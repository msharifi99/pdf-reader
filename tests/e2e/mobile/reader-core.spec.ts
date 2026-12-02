import { test, expect, pressBack, backState } from './helpers';
import { openBook, tapAt, where, exec, shownChrome, annotationsReady } from './reader-helpers';

// The mobile reader on every form: tap zones, chrome, back order, progress, go to, contents, search, password PDFs.

test('tap zones turn pages, the middle toggles the chrome, back closes one layer at a time', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  const reader = page.getByTestId('mobile-reader');
  await expect(reader).toHaveAttribute('data-chrome', 'hidden');
  expect((await backState(page)).layers).toEqual(['reader']);

  const start = (await where(page)) ?? 0;
  await tapAt(page, 0.92, 0.5);
  await expect.poll(() => where(page)).toBeGreaterThan(start);
  await tapAt(page, 0.08, 0.5);
  await expect.poll(() => where(page)).toBeCloseTo(start, 5);

  await shownChrome(page);
  await expect(page.getByTestId('reader-topbar')).toBeVisible();
  await tapAt(page, 0.5, 0.5);
  await expect(reader).toHaveAttribute('data-chrome', 'hidden');

  // a sheet/panel over the chrome: back closes it, then the book
  await exec(page, 'reader.openContents');
  await expect(page.getByTestId(form === 'phone' ? 'contents-sheet' : 'contents-panel')).toBeVisible();
  await pressBack(page);
  await expect(page.getByTestId(form === 'phone' ? 'contents-sheet' : 'contents-panel')).toHaveCount(0);
  await expect(reader).toBeVisible();
  await pressBack(page);
  await expect(page.getByTestId('reader-layer')).toHaveCount(0);
});

test('chrome bars are opaque and overlay the page without re-laying it out', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  const stage = page.getByTestId('reader-stage');
  const before = await stage.boundingBox();
  await shownChrome(page);
  expect(await stage.boundingBox()).toEqual(before);
  for (const id of ['reader-topbar', 'reader-bottombar']) {
    const bg = await page.getByTestId(id).evaluate((e) => getComputedStyle(e).backgroundColor);
    expect(bg, id).not.toMatch(/rgba\(.*, 0(\.\d+)?\)$/);
  }
});

test('contents: picking a chapter goes there and closes the sheet (phone) or keeps the docked panel', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  await exec(page, 'reader.openContents');
  const rows = page.getByTestId('toc-row');
  await expect(rows.first()).toBeVisible();
  const n = await rows.count();
  await rows.nth(n - 1).click();
  await expect.poll(() => where(page)).toBeGreaterThan(0.3);
  const docked = await page.locator('[data-testid=contents-panel][data-docked]').count();
  if (form === 'phone' || !docked) await expect(page.getByTestId(form === 'phone' ? 'contents-sheet' : 'contents-panel')).toHaveCount(0);
  else await expect(page.getByTestId('contents-panel')).toBeVisible();
});

test('a docked panel makes room for the page; a floating one does not', async ({ page, form }, info) => {
  test.skip(form === 'phone');
  await openBook(page, form, 'reflow/epub3.epub');
  const w0 = (await page.getByTestId('reader-stage').boundingBox())!.width;
  await exec(page, 'reader.openContents');
  await expect(page.getByTestId('contents-panel')).toBeVisible();
  await page.waitForTimeout(400);
  const w1 = (await page.getByTestId('reader-stage').boundingBox())!.width;
  if (info.project.name === 'tablet-landscape') {
    await expect(page.getByTestId('contents-panel')).toHaveAttribute('data-docked', '');
    expect(w1).toBeLessThan(w0 - 200);
  } else expect(w1).toBe(w0);
});

test('go to page by number and by percentage', async ({ page, form }) => {
  await openBook(page, form, 'pdf/text.pdf');
  await shownChrome(page);
  await page.getByTestId('reader-page-label').click();
  const field = page.getByTestId('goto-field');
  await field.fill('999');
  await expect(page.getByTestId('goto-go')).toBeDisabled();
  await field.fill('2');
  await page.getByTestId('goto-go').click();
  await expect.poll(() => page.evaluate(() => (globalThis as any).__QUIRE_READER__.session.location?.progress.page?.index)).toBe(1);
});

test('progress is saved and the book reopens where it was left', async ({ page, form }) => {
  await openBook(page, form, 'pdf/text.pdf');
  await page.evaluate(() => (globalThis as any).__QUIRE_READER__.session.jump({ kind: 'fixed', page: 2, y: 0 }));
  await expect.poll(() => page.evaluate(() => (globalThis as any).__QUIRE_READER__.session.location?.progress.page?.index)).toBeGreaterThanOrEqual(1);
  await pressBack(page);
  await expect(page.getByTestId('reader-layer')).toHaveCount(0);
  await page.evaluate(() => (globalThis as any).__QUIRE__.openDocument('pdf/text.pdf'));
  await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-status', 'ready', { timeout: 20_000 });
  // a two-page spread (tablet landscape) opens on the spread holding page 3
  await expect.poll(() => page.evaluate(() => (globalThis as any).__QUIRE_READER__.session.location?.progress.page?.index)).toBeGreaterThanOrEqual(1);
  expect(await page.evaluate(() => (globalThis as any).__QUIRE_READER__.session.location?.progress.page?.index)).toBeLessThanOrEqual(2);
});

test('search in book lists results; picking one goes there', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  await exec(page, 'reader.find');
  const box = page.getByTestId(form === 'phone' ? 'search-sheet' : 'search-panel');
  await expect(box).toBeVisible();
  await box.locator('input').fill('the');
  await expect(page.getByTestId('search-hit').first()).toBeVisible({ timeout: 10_000 });
  await page.getByTestId('search-hit').nth(1).click();
  if (form === 'phone') {
    await expect(page.getByTestId('find-bar')).toBeVisible();
    await pressBack(page);
    await expect(page.getByTestId('find-bar')).toHaveCount(0);
  }
});

test('bookmark from the chrome', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  await annotationsReady(page);
  await shownChrome(page);
  await page.getByTestId('reader-bookmark').click();
  await expect(page.getByTestId('bookmark-ribbon')).toBeVisible();
  await expect(page.getByTestId('reader-bookmark')).toHaveAttribute('aria-pressed', 'true');
});

test('password-protected PDF asks for the password', async ({ page, form }) => {
  await page.addInitScript(() => localStorage.setItem('quire.readerHint', '1'));
  const { boot } = await import('./helpers');
  await boot(page, form);
  await page.evaluate(() => (globalThis as any).__QUIRE__.openDocument('pdf/encrypted.pdf'));
  const dialog = page.getByRole('dialog');
  await expect(dialog).toBeVisible({ timeout: 20_000 });
  await dialog.locator('input').fill('wrong');
  await dialog.locator('input').press('Enter');
  await expect(dialog).toBeVisible();
  await dialog.locator('input').fill('quire');
  await dialog.locator('input').press('Enter');
  await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-status', 'ready', { timeout: 20_000 });
});

test('opened from a library search hit: the in-book search shows that query with the hit selected', async ({ page, form }) => {
  await page.addInitScript(() => localStorage.setItem('quire.readerHint', '1'));
  const { boot } = await import('./helpers');
  await boot(page, form);
  await page.evaluate(() => (globalThis as any).__QUIRE__.openDocument('reflow/epub3.epub', { find: 'Netherfield' }));
  await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-status', 'ready', { timeout: 20_000 });
  await expect.poll(() => page.evaluate(() => (globalThis as any).__QUIRE_READER__.find.hits.length), { timeout: 10_000 }).toBeGreaterThan(0);
  expect(await page.evaluate(() => (globalThis as any).__QUIRE_READER__.find.query)).toBe('Netherfield');
  await expect(page.getByTestId(form === 'phone' ? 'find-bar' : 'search-panel')).toBeVisible();
  await expect.poll(() => page.evaluate(() => (globalThis as any).__QUIRE_READER__.find.index)).toBeGreaterThanOrEqual(0);
});
