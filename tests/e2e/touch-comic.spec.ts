import { type Page } from '@playwright/test';
import { test, expect } from './helpers/test';
import { Touch } from './helpers/touch';

/* eslint-disable @typescript-eslint/no-explicit-any */
test.use({ viewport: { width: 412, height: 915 }, hasTouch: true, isMobile: true, deviceScaleFactor: 2.6 });

async function open(page: Page, file = 'comic.cbz', opts: Record<string, unknown> = {}) {
  await page.goto('/harness/comic.html');
  await page.evaluate(([f, o]) => (window as any).__h.open(f, o), [file, opts] as const);
  await page.evaluate(() => {
    const e = (window as any).__h.engine;
    (window as any).__ev = [];
    for (const t of ['tap', 'decorationclick']) e.on(t, (x: unknown) => (window as any).__ev.push({ t, ...(x as object) }));
  });
  await expect(page.locator('.q-view canvas.q-page').first()).toBeVisible();
}
const pageIdx = (page: Page) => page.evaluate(() => (window as any).__h.engine.getLocation().locator.page as number);
const events = (page: Page, t: string) => page.evaluate((tt) => (window as any).__ev.filter((e: any) => e.t === tt), t);
const scale = (page: Page) => page.evaluate(() => (window as any).__h.engine.getPresentation().zoom as number);
const views = (page: Page) => page.locator('.q-view').count();

test('swipe left turns the page with the next one following the finger', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.drag([330, 450], [200, 450], { steps: 6, hold: 250, release: false });
  expect(await views(page)).toBe(2);
  const tr = await page.evaluate(() => [...document.querySelectorAll<HTMLElement>('.q-view')].map((v) => v.style.transform));
  expect(tr[0]).toBe('translateX(-130px)');
  expect(tr[1]).toMatch(/translateX\(2\d\dpx\)/);
  await t.release();
  await expect.poll(() => pageIdx(page)).toBe(1);
  await expect.poll(() => views(page)).toBe(1);
  expect(await events(page, 'tap')).toHaveLength(0);
  await t.drag([60, 450], [330, 450], { steps: 8 });
  await expect.poll(() => pageIdx(page)).toBe(0);
});

test('a short slow drag springs back; at the first page it rubber-bands', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.drag([300, 450], [260, 450], { steps: 4, hold: 250 });
  await page.waitForTimeout(400);
  expect(await pageIdx(page)).toBe(0);
  expect(await views(page)).toBe(1);
  await t.drag([60, 450], [330, 450], { steps: 8 });
  await page.waitForTimeout(400);
  expect(await pageIdx(page)).toBe(0);
  expect(await views(page)).toBe(1);
});

test('manga (RTL): swiping right goes forward', async ({ page }) => {
  await open(page, 'manga-rtl.cbz');
  const t = await Touch.on(page);
  const dir = await page.evaluate(() => (window as any).__h.engine.getPresentation().direction);
  expect(dir).toBe('rtl');
  await t.drag([60, 450], [330, 450], { steps: 8 });
  await expect.poll(() => pageIdx(page)).toBe(1);
});

test('tap: normalised, delayed by the double-tap window, hit=page', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.tap(100, 300);
  expect(await events(page, 'tap')).toHaveLength(0);
  await expect.poll(() => events(page, 'tap')).toHaveLength(1);
  const [e] = await events(page, 'tap');
  const stage = await page.locator('#stage').boundingBox();
  expect(e.x).toBeCloseTo(100 / 412, 2);
  expect(e.y).toBeCloseTo((300 - stage!.y) / stage!.height, 2);
  expect(e).toMatchObject({ hit: 'page', pointerType: 'touch' });
});

test('double-tap zooms in and back; swipe pans while zoomed instead of turning', async ({ page }) => {
  await open(page);
  const fit = await scale(page);
  const t = await Touch.on(page);
  await t.doubleTap(206, 450);
  await expect.poll(() => scale(page)).toBeGreaterThan(fit * 2.3);
  expect(await events(page, 'tap')).toHaveLength(0);
  const sl0 = await page.evaluate(() => document.querySelector('.q-view')!.scrollLeft);
  await t.drag([300, 450], [200, 450], { steps: 6, hold: 100 });
  await page.waitForTimeout(300);
  expect(await pageIdx(page)).toBe(0);
  expect(await page.evaluate(() => document.querySelector('.q-view')!.scrollLeft)).toBeGreaterThan(sl0);
  await t.doubleTap(206, 450);
  await expect.poll(async () => Math.abs((await scale(page)) - fit) < 0.02).toBe(true);
  expect((await page.evaluate(() => (window as any).__h.engine.getPresentation().fit))).toBe('page');
});

test('pinch zooms around the fingers (spread follows via transform, then re-layout)', async ({ page }) => {
  await open(page);
  const fit = await scale(page);
  const t = await Touch.on(page);
  await t.pinch(206, 450, 2.5);
  await expect.poll(() => scale(page)).toBeGreaterThan(fit * 2);
  expect(await page.evaluate(() => document.querySelector<HTMLElement>('.q-spread')!.style.transform)).toBe('');
  await t.pinch(206, 450, 0.25);
  await expect.poll(async () => Math.abs((await scale(page)) - fit) < 0.02).toBe(true);
});

test('slide turn animation for next()/prev() when enabled', async ({ page }) => {
  await open(page);
  await page.evaluate(() => (window as any).__h.engine.setTouchOptions({ turnAnimation: 'slide', turnMs: 200 }));
  await page.evaluate(() => (window as any).__h.engine.next());
  expect(await pageIdx(page)).toBe(1);
  expect(await views(page)).toBe(1);
});

test('webtoon scrolls natively with momentum and still pinches', async ({ page }) => {
  await open(page, 'comic.cbz', { flow: 'scrolled' });
  const t = await Touch.on(page);
  const el = '.q-webtoon';
  expect(await page.evaluate((s) => getComputedStyle(document.querySelector(s)!).touchAction, el)).toBe('pan-x pan-y');
  const st0 = await page.evaluate((s) => document.querySelector(s)!.scrollTop, el);
  await t.drag([200, 700], [200, 300], { steps: 10 });
  await page.waitForTimeout(600);
  expect(await page.evaluate((s) => document.querySelector(s)!.scrollTop, el)).toBeGreaterThan(st0 + 300);
  await t.pinch(206, 450, 2);
  await expect.poll(() => scale(page)).toBeGreaterThan(1.6);
});
