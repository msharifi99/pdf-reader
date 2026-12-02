import { test, expect, boot, pressBack, backState } from './helpers';

// The mobile shell (M2): platform attributes, navigation per form, the back stack, insets, window classes.
// Runs in the phone, tablet-landscape and tablet-portrait projects (see playwright.config.ts).

const cssVar = (page: import('@playwright/test').Page, name: string) =>
  page.evaluate((n) => getComputedStyle(document.documentElement).getPropertyValue(n).trim(), name);

test('renders the shell for the form, with the mobile tokens', async ({ page, form }) => {
  await boot(page, form);
  const html = page.locator('html');
  await expect(html).toHaveAttribute('data-form', form);
  const { width, height } = page.viewportSize()!;
  const windowClass = form === 'phone' || width < 600 ? 'compact' : width < 840 ? 'medium' : 'expanded';
  await expect(html).toHaveAttribute('data-window', windowClass);
  await expect(html).toHaveAttribute('data-orientation', width > height ? 'landscape' : 'portrait');
  expect(await cssVar(page, '--touch')).toBe('48px');
  await expect(page.getByTestId('mobile-library')).toBeVisible();
  if (form === 'phone') {
    await expect(page.getByTestId('mobile-shell')).toHaveAttribute('data-layout', 'bottom-nav');
    await expect(page.getByTestId('bottom-nav')).toBeVisible();
    await expect(page.getByTestId('nav-rail')).toHaveCount(0);
  } else {
    await expect(page.getByTestId('mobile-shell')).toHaveAttribute('data-layout', 'rail');
    await expect(page.getByTestId('nav-rail')).toBeVisible();
    await expect(page.getByTestId('bottom-nav')).toHaveCount(0);
  }
  // desktop chrome is not there
  await expect(page.getByTestId('library-view')).toHaveCount(0);
  await expect(page.locator('.titlebar')).toHaveCount(0);
});

test('switches destinations and keeps the library mounted', async ({ page, form }) => {
  await boot(page, form);
  const item = (id: string) => page.getByTestId(form === 'phone' ? `nav-${id}` : `rail-${id}`);
  await item('highlights').click();
  await expect(page.getByTestId('mobile-highlights')).toBeVisible();
  await expect(item('highlights')).toHaveAttribute('aria-current', 'page');
  await expect(page.getByTestId('mobile-library')).toBeHidden();
  await expect(page.getByTestId('mobile-library')).toHaveCount(1); // still mounted
  await item('search').click();
  await expect(page.getByTestId('mobile-search')).toBeVisible();
  await item('library').click();
  await expect(page.getByTestId('mobile-library')).toBeVisible();

  // Settings: a pushed screen on the phone (gear in the library header), a destination on the rail
  if (form === 'phone') {
    await page.getByTestId('open-settings').click();
    await expect(page.getByTestId('mobile-settings')).toBeVisible();
    await expect(page.getByTestId('bottom-nav')).toHaveAttribute('inert', '');
    await page.getByTestId('settings-section-reading').click();
    await expect(page.getByTestId('settings-section-screen')).toBeVisible();
    expect((await backState(page)).layers).toEqual(['screen:settings', 'screen:settings:reading']);
  } else {
    await item('settings').click();
    await expect(page.getByTestId('mobile-settings')).toBeVisible();
    await expect(item('settings')).toHaveAttribute('aria-current', 'page');
    await page.getByTestId('settings-section-reading').click();
    await expect(page.getByTestId('settings-detail')).toContainText('Reading');
  }
});

test('back closes one layer at a time: sheet, screen, then leaves the app', async ({ page, form }) => {
  await page.goto(`/?form=${form}&primitives`);
  await expect(page.getByTestId('primitives')).toBeVisible();
  await page.getByTestId('open-tall-sheet').click();
  const sheet = page.getByTestId('tall-sheet');
  await expect(sheet).toBeVisible();
  await expect(sheet).toHaveAttribute('data-detent', 'half');
  expect((await backState(page)).layers).toEqual(['screen:primitives', 'sheet:Contents']);

  await pressBack(page);
  await expect(sheet).toHaveCount(0);
  await expect(page.getByTestId('primitives')).toBeVisible();
  expect((await backState(page)).layers).toEqual(['screen:primitives']);

  await pressBack(page);
  await expect(page.getByTestId('primitives')).toHaveCount(0);
  await expect(page.getByTestId('mobile-library')).toBeVisible();
  expect(await backState(page)).toEqual({ layers: [], exits: 0, tab: 'library' });

  await pressBack(page);
  expect((await backState(page)).exits).toBe(1);
  await expect(page.getByTestId('mobile-library')).toBeVisible(); // backgrounded, never closed
});

test('back from another tab returns to Library first; Esc is Back without leaving', async ({ page, form }) => {
  await boot(page, form);
  await page.getByTestId(form === 'phone' ? 'nav-search' : 'rail-search').click();
  await expect(page.getByTestId('mobile-search')).toBeVisible();
  await pressBack(page);
  await expect(page.getByTestId('mobile-library')).toBeVisible();
  expect((await backState(page)).exits).toBe(0);
  await page.keyboard.press('Escape');
  expect((await backState(page)).exits).toBe(0);
  await expect(page.locator('html')).toHaveAttribute('data-keyboard', '');
});

test('the reader is a layer over the still-mounted library; back closes the book', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(() => (globalThis as any).__QUIRE__.openDocument('reflow/epub3.epub'));
  await expect(page.getByTestId('reader-layer')).toBeVisible();
  await expect(page.getByTestId('mobile-library')).toHaveCount(1);
  await expect(page.locator('main.tabs')).toHaveAttribute('inert', '');
  expect((await backState(page)).layers).toEqual(['reader']);
  await pressBack(page);
  await expect(page.getByTestId('reader-layer')).toHaveCount(0);
  await expect(page.getByTestId('mobile-library')).toBeVisible();
  expect(await backState(page)).toEqual({ layers: [], exits: 0, tab: 'library' });
});

test('a sheet drags between detents and flings closed', async ({ page, form }) => {
  await page.goto(`/?form=${form}&primitives`);
  await page.getByTestId('open-tall-sheet').click();
  const sheet = page.getByTestId('tall-sheet');
  await expect(sheet).toHaveAttribute('data-detent', 'half');
  await page.waitForTimeout(350);
  const box = (await sheet.boundingBox())!;
  const x = box.x + box.width / 2;
  const top = async () => (await sheet.boundingBox())!.y;
  const vh = page.viewportSize()!.height;
  expect(Math.abs((await top()) - vh / 2)).toBeLessThan(2);
  // drag the handle up: full detent
  await page.mouse.move(x, (await top()) + 12);
  await page.mouse.down();
  await page.mouse.move(x, (await top()) - 200, { steps: 8 });
  await page.mouse.up();
  await expect(sheet).toHaveAttribute('data-detent', 'full');
  await page.waitForTimeout(350);
  expect(await top()).toBeLessThan(20);
  // a quick downward fling from full goes to half (the next detent down), not closed
  const t = await top();
  await page.mouse.move(x, t + 12);
  await page.mouse.down();
  await page.mouse.move(x, t + 150, { steps: 3 });
  await page.mouse.up();
  await expect(sheet).toHaveAttribute('data-detent', 'half');
  await page.waitForTimeout(350);
  // and dragged far down from half: closed
  const t2 = await top();
  await page.mouse.move(x, t2 + 12);
  await page.mouse.down();
  await page.mouse.move(x, vh - 10, { steps: 12 });
  await page.mouse.up();
  await expect(sheet).toHaveCount(0);
  expect((await backState(page)).layers).toEqual(['screen:primitives']);
});

test('the scrim and the action sheet close their layer', async ({ page, form }) => {
  await page.goto(`/?form=${form}&primitives`);
  await page.getByTestId('open-auto-sheet').click();
  await expect(page.getByTestId('auto-sheet')).toBeVisible();
  await page.getByTestId('auto-sheet-scrim').click({ position: { x: 10, y: 10 } });
  await expect(page.getByTestId('auto-sheet')).toHaveCount(0);
  await page.getByTestId('open-menu').click();
  await expect(page.getByTestId('action-sheet')).toBeVisible();
  await page.getByTestId('action-sheet-details').click();
  await expect(page.getByTestId('action-sheet')).toHaveCount(0);
  expect((await backState(page)).layers).toEqual(['screen:primitives']);
});

test('insets from the native side pad the bars', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.setInsets({ top: 32, bottom: 24, left: 0, right: 0, ime: 0 }));
  await expect.poll(() => cssVar(page, '--inset-top')).toBe('32px');
  expect(await cssVar(page, '--inset-bottom')).toBe('24px');
  const barTop = await page.getByTestId('app-bar').evaluate((el) => getComputedStyle(el).paddingTop);
  expect(barTop).toBe('32px');
  if (form === 'phone') {
    const h = await page.getByTestId('bottom-nav').evaluate((el) => el.getBoundingClientRect().height);
    expect(h).toBe(64 + 24);
  } else {
    const pad = await page.getByTestId('nav-rail').evaluate((el) => getComputedStyle(el).paddingTop);
    expect(pad).toBe(`${32 + 20}px`);
  }
});

test('rotation and split screen switch the window class live', async ({ page, form }) => {
  await boot(page, form);
  const html = page.locator('html');
  if (form === 'phone') {
    await page.setViewportSize({ width: 915, height: 412 });
    await expect(html).toHaveAttribute('data-orientation', 'landscape');
    await expect(html).toHaveAttribute('data-window', 'compact'); // a phone stays compact
    await expect(page.getByTestId('bottom-nav')).toBeVisible();
    return;
  }
  await page.getByTestId('rail-settings').click();
  await page.setViewportSize({ width: 1280, height: 800 });
  await expect(html).toHaveAttribute('data-window', 'expanded');
  await page.setViewportSize({ width: 800, height: 1280 });
  await expect(html).toHaveAttribute('data-window', 'medium');
  await expect(html).toHaveAttribute('data-orientation', 'portrait');
  await expect(page.getByTestId('nav-rail')).toBeVisible();
  // a third of a split screen: phone layout with tablet type; Settings becomes a pushed screen
  await page.setViewportSize({ width: 420, height: 800 });
  await expect(html).toHaveAttribute('data-window', 'compact');
  await expect(page.getByTestId('bottom-nav')).toBeAttached();
  await expect(page.getByTestId('nav-rail')).toHaveCount(0);
  await expect(page.locator('[data-screen=settings]').getByTestId('mobile-settings')).toBeVisible();
  expect((await backState(page)).layers).toEqual(['screen:settings']);
  // and back to a full tablet: the rail's Settings destination again
  await page.setViewportSize({ width: 1280, height: 800 });
  await expect(page.getByTestId('rail-settings')).toHaveAttribute('aria-current', 'page');
  expect((await backState(page)).layers).toEqual([]);
});

test('nested scrolling: a list at its top hands a downward drag to the sheet', async ({ page, form }) => {
  test.skip(form !== 'phone', 'touch path, once');
  await page.goto(`/?form=${form}&primitives`);
  await page.getByTestId('open-tall-sheet').click();
  const sheet = page.getByTestId('tall-sheet');
  await expect(sheet).toHaveAttribute('data-detent', 'half');
  const cdp = await page.context().newCDPSession(page);
  const swipe = async (x: number, y0: number, y1: number) => {
    const steps = 10;
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y: y0 }] });
    for (let i = 1; i <= steps; i++) {
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x, y: y0 + ((y1 - y0) * i) / steps }] });
      await page.waitForTimeout(16);
    }
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
  };
  const body = sheet.locator('.body');
  const top = async () => (await sheet.boundingBox())!.y;
  // at half, any drag on the list moves the sheet: up → full
  await page.waitForTimeout(350);
  let t = await top();
  await swipe(200, t + 200, t - 250);
  await expect(sheet).toHaveAttribute('data-detent', 'full');
  // at full, an upward drag scrolls the list instead
  await page.waitForTimeout(350);
  t = await top();
  await swipe(200, t + 500, t + 150);
  await expect.poll(() => body.evaluate((el) => el.scrollTop)).toBeGreaterThan(50);
  await expect(sheet).toHaveAttribute('data-detent', 'full');
  // scrolled back to its top, a downward drag moves the sheet down
  await body.evaluate((el) => el.scrollTo({ top: 0 }));
  await page.waitForTimeout(100);
  t = await top();
  await swipe(200, t + 150, t + 450);
  await expect(sheet).toHaveAttribute('data-detent', 'half');
});
