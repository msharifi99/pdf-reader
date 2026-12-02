import { type Page } from '@playwright/test';
import { test, expect } from './helpers/test';
import { Touch } from './helpers/touch';

/* eslint-disable @typescript-eslint/no-explicit-any */
test.use({ viewport: { width: 412, height: 915 }, hasTouch: true, isMobile: true, deviceScaleFactor: 2.6 });

async function open(page: Page, opts: Record<string, unknown> = {}) {
  await page.goto('/harness/pdf.html');
  await page.evaluate((o) => (window as any).__h.open('text.pdf', o), { flow: 'paginated', fit: 'page', ...opts });
  await page.evaluate(() => {
    const e = (window as any).__h.engine;
    (window as any).__ev = [];
    for (const t of ['tap', 'pinch', 'presentationchange']) e.on(t, (x: unknown) => (window as any).__ev.push({ t, ...(x as object) }));
  });
  await expect(page.locator('.q-page[data-page="0"][data-rendered="true"]')).toBeVisible();
}
const pageIdx = (page: Page) => page.evaluate(() => (window as any).__h.engine.getLocation().locator.page as number);
const events = (page: Page, t: string) => page.evaluate((tt) => (window as any).__ev.filter((e: any) => e.t === tt), t);
const zoom = (page: Page) => page.evaluate(() => (window as any).__h.engine.stats().zoom as number);

test('swipe left turns to the next page and no tap fires; swipe right goes back', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.drag([330, 450], [60, 450], { steps: 8 });
  await expect.poll(() => pageIdx(page)).toBe(1);
  await page.waitForTimeout(400);
  expect(await events(page, 'tap')).toHaveLength(0);
  await t.drag([60, 450], [330, 450], { steps: 8 });
  await expect.poll(() => pageIdx(page)).toBe(0);
});

test('the page follows the finger; a short slow drag springs back', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.drag([300, 450], [250, 450], { steps: 5, hold: 300, release: false });
  const tr = await page.evaluate(() => [...document.querySelectorAll<HTMLElement>('.q-row')].map((r) => r.style.transform));
  expect(tr.some((x) => x.startsWith('translate(-50px'))).toBe(true);
  await t.release();
  await page.waitForTimeout(500);
  expect(await pageIdx(page)).toBe(0);
  expect(await page.evaluate(() => [...document.querySelectorAll<HTMLElement>('.q-row')].every((r) => !r.style.transform))).toBe(true);
});

test('swiping back at the first page rubber-bands and stays', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.drag([60, 450], [330, 450], { steps: 8 });
  await page.waitForTimeout(400);
  expect(await pageIdx(page)).toBe(0);
});

test('RTL: swiping right turns forward', async ({ page }) => {
  await open(page);
  await page.evaluate(() => (window as any).__h.engine.setPresentation({ direction: 'rtl' }));
  const t = await Touch.on(page);
  await t.drag([60, 450], [330, 450], { steps: 8 });
  await expect.poll(() => pageIdx(page)).toBe(1);
});

test('tap emits a normalised tap event after the double-tap window', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.tap(103, 457);
  expect(await events(page, 'tap')).toHaveLength(0); // held back for a possible second tap
  await expect.poll(() => events(page, 'tap')).toHaveLength(1);
  const [e] = await events(page, 'tap');
  const stage = await page.locator('#stage').boundingBox();
  expect(e.x).toBeCloseTo(103 / 412, 2);
  expect(e.y).toBeCloseTo((457 - stage!.y) / stage!.height, 2);
  expect(e.hit).toBe('page');
  expect(e.pointerType).toBe('touch');
});

test('doubleTapZoom off: the tap is immediate', async ({ page }) => {
  await open(page);
  await page.evaluate(() => (window as any).__h.engine.setTouchOptions({ doubleTapZoom: false }));
  const t = await Touch.on(page);
  await t.tap(200, 400);
  await expect.poll(() => events(page, 'tap')).toHaveLength(1);
});

test('double-tap zooms in, a drag then pans instead of turning, double-tap again returns to fit', async ({ page }) => {
  await open(page);
  const fit = await zoom(page);
  const t = await Touch.on(page);
  await t.doubleTap(206, 450);
  await expect.poll(() => zoom(page)).toBeGreaterThan(fit * 2.3);
  expect(await events(page, 'tap')).toHaveLength(0);
  const sl0 = await page.evaluate(() => document.querySelector('.q-pdf')!.scrollLeft);
  await t.drag([300, 450], [200, 450], { steps: 6, hold: 100 });
  await page.waitForTimeout(300);
  expect(await pageIdx(page)).toBe(0);
  expect(await page.evaluate(() => document.querySelector('.q-pdf')!.scrollLeft)).toBeGreaterThan(sl0);
  await t.doubleTap(206, 450);
  await expect.poll(async () => Math.abs((await zoom(page)) - fit) < 0.02).toBe(true);
});

test('pinch zooms and settles with a re-render; pinching back to fit restores fit', async ({ page }) => {
  await open(page);
  const fit = await zoom(page);
  const t = await Touch.on(page);
  await t.pinch(206, 450, 2.2);
  await expect.poll(() => zoom(page)).toBeGreaterThan(fit * 1.8);
  await expect(page.locator('.q-page[data-page="0"][data-rendered="true"]')).toBeVisible();
  await t.pinch(206, 450, 0.3);
  await expect.poll(async () => Math.abs((await zoom(page)) - fit) < 0.02).toBe(true);
  expect(await events(page, 'tap')).toHaveLength(0);
});

test('scrolled flow: pinch zooms, one-finger drag scrolls natively', async ({ page }) => {
  await open(page, { flow: 'scrolled', fit: 'width' });
  const t = await Touch.on(page);
  const fit = await zoom(page);
  await t.pinch(206, 450, 2);
  await expect.poll(() => zoom(page)).toBeGreaterThan(fit * 1.6);
  await page.evaluate(() => (window as any).__h.engine.setPresentation({ fit: 'width' }));
  const st0 = await page.evaluate(() => document.querySelector('.q-pdf')!.scrollTop);
  await t.drag([200, 700], [200, 300], { steps: 10 });
  await page.waitForTimeout(500);
  expect(await page.evaluate(() => document.querySelector('.q-pdf')!.scrollTop)).toBeGreaterThan(st0 + 300);
});

test('rotation keeps the page', async ({ page }) => {
  await open(page);
  await page.evaluate(() => (window as any).__h.engine.goTo({ kind: 'fixed', page: 3, y: 0 }));
  await page.setViewportSize({ width: 915, height: 412 });
  await page.waitForTimeout(500);
  expect(await pageIdx(page)).toBe(3);
  await page.setViewportSize({ width: 412, height: 915 });
  await page.waitForTimeout(500);
  expect(await pageIdx(page)).toBe(3);
});

test('selection: it reaches the engine as a selection event; the tap that dismisses it is not a tap; a long press is not a tap', async ({ page }) => {
  await open(page, { flow: 'scrolled', fit: 'width' });
  await page.evaluate(() => {
    (window as any).__sel = [];
    (window as any).__h.engine.on('selection', (s: any) => (window as any).__sel.push(s && s.text));
  });
  await expect(page.locator('.q-page[data-page="0"] .textLayer span').first()).toBeVisible();
  // what Android's long-press + handles do: a native range inside the text layer
  await page.evaluate(() => {
    const span = [...document.querySelectorAll('.textLayer span')].find((s) => (s.textContent ?? '').trim().length > 6)!;
    const r = document.createRange();
    r.selectNodeContents(span.firstChild!);
    const sel = getSelection()!;
    sel.removeAllRanges();
    sel.addRange(r);
  });
  await expect.poll(() => page.evaluate(() => (window as any).__sel.at(-1))).toBeTruthy();
  const t = await Touch.on(page);
  await t.tap(200, 800);
  await page.waitForTimeout(500);
  expect(await events(page, 'tap')).toHaveLength(0);
  expect(await page.evaluate(() => getSelection()!.toString())).toBe('');
  await t.tap(200, 800);
  await expect.poll(() => events(page, 'tap')).toHaveLength(1);
  await t.tap(200, 800, 700); // held: a long press
  await page.waitForTimeout(500);
  expect(await events(page, 'tap')).toHaveLength(1);
});
