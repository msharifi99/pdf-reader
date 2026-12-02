import { test, expect, boot, pressBack, backState } from './helpers';

// The shell's native wiring (M9 API): system bars per theme and under sheets, predictive back, back intercept, haptics.

type Call = { cmd: string; args: any };
const calls = (page: import('@playwright/test').Page, cmd: string): Promise<Call[]> =>
  page.evaluate((c) => (globalThis as any).__QUIRE_FAKE__.nativeCalls().filter((x: Call) => x.cmd === c), cmd);
const last = async (page: import('@playwright/test').Page, cmd: string) => (await calls(page, cmd)).at(-1)?.args;
const gesture = (page: import('@playwright/test').Page, phase: string, p?: number) =>
  page.evaluate(([ph, pr]) => (globalThis as any).__QUIRE_FAKE__.emitBackGesture(ph, pr, 'left'), [phase, p] as const);

test('system bars follow the theme and take the sheet surface while a sheet is open', async ({ page, form }) => {
  await page.goto(`/?form=${form}&primitives`);
  await expect(page.getByTestId('primitives')).toBeVisible();
  // Android follows the system theme by default (light here): that is what the bars show first
  await expect.poll(() => last(page, 'systemBars')).toMatchObject({ background: '#fdf6e3', statusIcons: 'dark' });
  await page.evaluate(() => {
    const s = (globalThis as any).__QUIRE__.settings;
    s.set('followSystem', false);
    s.set('theme', 'dark');
  });
  await expect.poll(() => last(page, 'systemBars')).toEqual({ background: '#1b1c1f', statusIcons: 'light', navIcons: 'light', navColor: '#1b1c1feb' });
  // let the theme cross-fade finish: an overlapping view transition rejects unhandled in design/themes.ts
  await page.waitForTimeout(500);
  await page.evaluate(() => (globalThis as any).__QUIRE__.settings.set('theme', 'solarized-light'));
  await expect.poll(() => last(page, 'systemBars')).toMatchObject({ background: '#fdf6e3', statusIcons: 'dark', navIcons: 'dark' });
  await page.getByTestId('open-auto-sheet').click();
  await expect.poll(() => last(page, 'systemBars')).toMatchObject({ navColor: '#f6efda' });
  await pressBack(page);
  await expect(page.getByTestId('auto-sheet')).toHaveCount(0);
  await expect.poll(() => last(page, 'systemBars')).toMatchObject({ navColor: '#fdf6e3eb' });
});

test('predictive back: the sheet follows the gesture, cancel restores, then the screen peeks and commits', async ({ page, form }) => {
  await page.goto(`/?form=${form}&primitives`);
  await page.getByTestId('open-tall-sheet').click();
  const sheet = page.getByTestId('tall-sheet');
  await expect(sheet).toHaveAttribute('data-detent', 'half');
  await page.waitForTimeout(350);
  const y0 = (await sheet.boundingBox())!.y;
  await gesture(page, 'start', 0);
  await gesture(page, 'progress', 0.8);
  await expect.poll(async () => (await sheet.boundingBox())!.y - y0).toBeGreaterThan(50);
  await gesture(page, 'cancel', 0);
  await expect.poll(async () => Math.abs((await sheet.boundingBox())!.y - y0)).toBeLessThan(2);
  expect((await backState(page)).layers).toEqual(['screen:primitives', 'sheet:Contents']);
  // commit = gesture commit + the back press the device sends
  await gesture(page, 'start', 0);
  await gesture(page, 'progress', 0.5);
  await gesture(page, 'commit', 1);
  await pressBack(page);
  await expect(sheet).toHaveCount(0);

  const screen = page.locator('[data-screen=primitives]');
  await gesture(page, 'start', 0);
  await gesture(page, 'progress', 0.5);
  await expect(screen).toHaveAttribute('style', /translateX\(16px\)/);
  await gesture(page, 'cancel', 0);
  await expect(screen).not.toHaveAttribute('style', /translateX/);
  await gesture(page, 'start', 0);
  await gesture(page, 'progress', 1);
  await gesture(page, 'commit', 1);
  await pressBack(page);
  await expect(screen).toHaveCount(0);
  expect((await backState(page)).layers).toEqual([]);
});

test('predictive back on the reader shrinks it over the library', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(() => (globalThis as any).__QUIRE__.openDocument('reflow/epub3.epub'));
  const reader = page.getByTestId('reader-layer');
  await expect(reader).toBeVisible();
  await gesture(page, 'start', 0);
  await gesture(page, 'progress', 0.5);
  await expect(reader).toHaveAttribute('style', /scale\(0\.96\)/);
  await gesture(page, 'cancel', 0);
  await expect(reader).not.toHaveAttribute('style', /scale/);
  await expect(reader).toBeVisible();
});

test('back is left to the system only when nothing can take it', async ({ page, form }) => {
  await boot(page, form);
  await expect.poll(() => last(page, 'backIntercept')).toEqual({ enabled: false });
  await page.getByTestId(form === 'phone' ? 'nav-search' : 'rail-search').click();
  await expect.poll(() => last(page, 'backIntercept')).toEqual({ enabled: true });
  await pressBack(page);
  await expect.poll(() => last(page, 'backIntercept')).toEqual({ enabled: false });
  await page.evaluate(() => (globalThis as any).__QUIRE__.openDocument('reflow/epub3.epub'));
  await expect.poll(() => last(page, 'backIntercept')).toEqual({ enabled: true });
});

test('haptics go to the native side on Android', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(() => {
    const m = (globalThis as any).__QUIRE_MOBILE__;
    m.platform.android = true;
    m.haptic('longPress');
    m.haptic('textHandle');
    m.haptic('reject');
  });
  expect((await calls(page, 'haptic')).map((c) => c.args.kind)).toEqual(['heavy', 'handle', 'reject']);
});
