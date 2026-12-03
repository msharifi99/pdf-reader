import { test, expect, pressBack } from './helpers';
import { openBook, tapAt, where, exec, shownChrome, R } from './reader-helpers';

// Open with while a book is open, Settings over the reader, and edge taps that must not wait for a double-tap.

test('opening another book while reading switches to it and disposes the first reader', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  const first = await R<string>(page, 'q.session.book.id');
  await page.evaluate(() => (globalThis as any).__QUIRE_READER__.session.engine.next());
  await page.evaluate(() => {
    const g = globalThis as any;
    g.__oldSession = g.__QUIRE_READER__.session;
  });
  await page.evaluate((p) => (globalThis as any).__QUIRE__.openDocument(p), 'comic/comic.cbz');
  await expect.poll(() => R<string>(page, 'q.session.book.id')).not.toBe(first);
  await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-status', 'ready', { timeout: 20_000 });
  expect(await page.evaluate(() => (globalThis as any).__oldSession.disposed)).toBe(true);
  await expect(page.getByTestId('mobile-reader')).toHaveCount(1);
});

test('Settings from the reader menu opens above the book and Back returns to the same page', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  await tapAt(page, 0.92, 0.5);
  await expect.poll(() => where(page)).toBeGreaterThan(0);
  await page.waitForTimeout(600); // the turn animation settles
  const at = await where(page);
  await exec(page, 'app.settings');
  const screen = page.locator('[data-screen=settings]');
  await expect(screen).toBeVisible();
  // it is the topmost thing at its own centre (not hidden under the reader) and takes input
  const top = await screen.evaluate((el) => {
    const r = el.getBoundingClientRect();
    return el.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2));
  });
  expect(top).toBe(true);
  expect(await screen.evaluate((el) => !el.closest('[inert]'))).toBe(true);
  await pressBack(page);
  await expect(screen).toHaveCount(0);
  await expect(page.getByTestId('mobile-reader')).toBeVisible();
  expect(await where(page)).toBe(at);
});

test('Settings picked from the tablet More menu stays on the back stack above the reader', async ({ page, form }) => {
  test.skip(form !== 'tablet', 'the tablet More menu is a popover with its own back layer');
  await openBook(page, form, 'reflow/epub3.epub');
  await tapAt(page, 0.5, 0.5);
  await page.getByTestId('reader-more').click();
  await page.getByRole('menuitem', { name: 'Settings' }).click();
  const screen = page.locator('[data-screen=settings]');
  await expect(screen).toBeVisible();
  expect(await page.evaluate(() => [...(globalThis as any).__QUIRE_MOBILE__.back.layers])).toEqual(['reader', 'screen:settings']);
  await pressBack(page);
  await expect(screen).toHaveCount(0);
  await expect(page.getByTestId('mobile-reader')).toBeVisible();
});

test('a left or right edge tap on a PDF fires at once; the centre still waits for a double-tap', async ({ page, form }) => {
  await openBook(page, form, 'pdf/text.pdf');
  await page.evaluate(() => {
    const g = globalThis as any;
    g.__taps = [];
    g.__up = 0;
    // measured in the page from the finger lifting, so the test runner's own latency under load doesn't count
    addEventListener('pointerup', () => (g.__up = performance.now()), true);
    g.__QUIRE_READER__.session.engine.on('tap', () => g.__taps.push(performance.now()));
  });
  const delay = async (fx: number, fy: number) => {
    await page.evaluate(() => ((globalThis as any).__taps.length = 0));
    await tapAt(page, fx, fy);
    await expect.poll(() => page.evaluate(() => (globalThis as any).__taps.length)).toBe(1);
    return page.evaluate(() => { const g = globalThis as any; return g.__taps[0] - g.__up; });
  };
  const edge = await delay(0.9, 0.2);
  await page.waitForTimeout(600);
  const centre = await delay(0.5, 0.5);
  expect(edge).toBeLessThan(100);
  expect(centre).toBeGreaterThan(200);
});

test('rotating re-latches the page insets when the new orientation’s insets arrive after the resize', async ({ page, form }) => {
  test.skip(form !== 'phone');
  await openBook(page, form, 'comic/comic.cbz');
  const fake = (i: object) => page.evaluate((i) => (globalThis as any).__QUIRE_FAKE__.setInsets(i), i);
  const pageLeft = () => page.getByTestId('mobile-reader').evaluate((e) => getComputedStyle(e).getPropertyValue('--page-left'));
  const pageTop = () => page.getByTestId('mobile-reader').evaluate((e) => getComputedStyle(e).getPropertyValue('--page-top'));
  await fake({ top: 52, left: 0 });
  await page.setViewportSize({ width: 915, height: 412 });
  await page.waitForTimeout(150);
  await fake({ top: 0, left: 52 }); // native reports the landscape cutout after the resize
  await expect.poll(pageLeft).toBe('52px');
  await page.setViewportSize({ width: 412, height: 915 });
  await page.waitForTimeout(150);
  await fake({ top: 52, left: 0 });
  await expect.poll(pageLeft).toBe('0px');
  await expect.poll(pageTop).toBe('52px');
  const box = (await page.getByTestId('reader-stage').boundingBox())!;
  expect(box.x).toBe(0);
});

test('starting auto-scroll hides the chrome so the pill is not covered', async ({ page, form }) => {
  await openBook(page, form, 'pdf/big.pdf');
  await shownChrome(page);
  await exec(page, 'reader.toggleAutoScroll');
  await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-chrome', 'hidden');
  await expect(page.getByTestId('auto-scroll-pill')).toBeVisible();
});
