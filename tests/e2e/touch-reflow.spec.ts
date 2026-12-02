import { type Page } from '@playwright/test';
import { test, expect } from './helpers/test';
import { Touch } from './helpers/touch';

/* eslint-disable @typescript-eslint/no-explicit-any */
type W = any;
test.use({ viewport: { width: 412, height: 915 }, hasTouch: true, isMobile: true, deviceScaleFactor: 2.6 });

async function open(page: Page, flow: 'paginated' | 'scrolled' = 'paginated', book = 'epub3.epub') {
  await page.goto('/harness/reflow.html');
  await page.evaluate(
    async ([b, f]) => {
      const w = window as W;
      await w.__reflow.openBook(b);
      w.__reflow.engine.setPresentation({ flow: f });
      w.__ev = [];
      for (const t of ['tap', 'pinch', 'decorationclick', 'footnote', 'link']) w.__reflow.engine.on(t, (x: unknown) => w.__ev.push({ t, ...(x as object) }));
    },
    [book, flow] as const,
  );
  await page.waitForTimeout(600);
}
const chapter1 = async (page: Page) => {
  await page.evaluate(() => (window as W).__reflow.engine.goTo((window as W).__reflow.tocFlat[0]));
  await page.waitForTimeout(500);
};
const events = (page: Page, t: string) => page.evaluate((tt) => (window as W).__ev.filter((e: any) => e.t === tt), t);
const fraction = (page: Page) => page.evaluate(() => (window as W).__reflow.engine.getLocation().progress.fraction as number);
const text = (page: Page) => page.evaluate(() => (window as W).__reflow.engine.visibleText(60) as string);

test('swipe turns the page (distance or fling), a short drag springs back, no tap fires', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  const t0 = await text(page);
  await t.drag([330, 450], [60, 450], { steps: 8 });
  await expect.poll(() => text(page)).not.toBe(t0);
  const t1 = await text(page);
  await t.drag([300, 450], [270, 450], { steps: 4, hold: 250 }); // 30 px: less than 25% of the page
  await page.waitForTimeout(500);
  expect(await text(page)).toBe(t1);
  expect(await events(page, 'tap')).toHaveLength(0);
  await t.drag([60, 450], [330, 450], { steps: 8 });
  await expect.poll(() => text(page)).toBe(t0);
});

test('tap emits normalised coordinates with hit=page, no delay', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.tap(206, 600);
  await expect.poll(() => events(page, 'tap')).toHaveLength(1);
  const [e] = await events(page, 'tap');
  const box = await page.locator('#target').boundingBox();
  expect(e.x).toBeCloseTo(206 / box!.width, 1);
  expect(e.y).toBeCloseTo((600 - box!.y) / box!.height, 1);
  expect(e).toMatchObject({ hit: 'page', pointerType: 'touch' });
});

test('pinch emits start/change/end with the scale and does not move the page', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  const f0 = await fraction(page);
  await t.pinch(206, 450, 2);
  const ev = await events(page, 'pinch');
  expect(ev.at(0).phase).toBe('start');
  expect(ev.at(-1).phase).toBe('end');
  expect(ev.at(-1).scale).toBeGreaterThan(1.6);
  expect(ev.every((e: any) => e.handled === false)).toBe(true);
  expect(await fraction(page)).toBe(f0);
  expect(await page.evaluate(() => (window as W).visualViewport.scale)).toBe(1);
  expect(await events(page, 'tap')).toHaveLength(0);
});

test('pinch off: no events', async ({ page }) => {
  await open(page);
  await page.evaluate(() => (window as W).__reflow.engine.setTouchOptions({ pinch: false }));
  const t = await Touch.on(page);
  await t.pinch(206, 450, 2);
  expect(await events(page, 'pinch')).toHaveLength(0);
});

test('scrolled flow scrolls natively', async ({ page }) => {
  await page.setViewportSize({ width: 412, height: 400 }); // short, so the first chapter is taller than the screen
  await open(page, 'scrolled');
  await page.evaluate(() => (window as W).__reflow.engine.goTo((window as W).__reflow.tocFlat[0]));
  await page.waitForTimeout(500);
  const t = await Touch.on(page);
  const f0 = await fraction(page);
  await t.drag([200, 300], [200, 120], { steps: 10 });
  await page.waitForTimeout(800);
  expect(await fraction(page)).toBeGreaterThan(f0);
});

test('rotating keeps the position', async ({ page }) => {
  await open(page);
  const t = await Touch.on(page);
  await t.drag([330, 450], [60, 450], { steps: 8 });
  await page.waitForTimeout(500);
  const before = await text(page);
  const word = before.split(/\s+/).slice(0, 3).join(' ');
  await page.setViewportSize({ width: 915, height: 412 });
  await page.waitForTimeout(900);
  expect(await page.evaluate(() => (window as W).__reflow.engine.visibleText(4000))).toContain(word);
  await page.setViewportSize({ width: 412, height: 915 });
  await page.waitForTimeout(900);
  expect(await page.evaluate(() => (window as W).__reflow.engine.visibleText(4000))).toContain(word);
});

test('tapping a footnote reference follows it (footnote event) and reports hit=link, not a page tap', async ({ page }) => {
  await open(page);
  await chapter1(page);
  const frame = page.frames().find((f) => f.url().startsWith('blob:'))!;
  await frame.evaluate(() => document.querySelector('a[href^="notes.xhtml"]')!.scrollIntoView({ inline: 'center' }));
  await page.waitForTimeout(500);
  const r = await frame.evaluate(() => {
    const a = document.querySelector('a[href^="notes.xhtml"]')!.getBoundingClientRect();
    return { x: a.left + a.width / 2, y: a.top + a.height / 2 };
  });
  const fr = await (await frame.frameElement()).boundingBox();
  const t = await Touch.on(page);
  await t.tap(fr!.x + r.x, fr!.y + r.y);
  await expect.poll(() => events(page, 'footnote')).toHaveLength(1);
  const taps = await events(page, 'tap');
  expect(taps).toHaveLength(1);
  expect(taps[0].hit).toBe('link');
});

test('tapping a highlight emits decorationclick (finger-padded) and hit=annotation', async ({ page }) => {
  await open(page);
  await chapter1(page);
  const spot = await page.evaluate(async () => {
    const e = (window as W).__reflow.engine;
    const w = (await e.visibleText(200)).split(/\s+/).filter((x: string) => x.length > 4)[2];
    let hit: any;
    for await (const h of e.search(w)) {
      hit = h;
      break;
    }
    e.setDecorations('annotations', [{ id: 'h1', anchor: hit.anchor, style: { type: 'highlight', color: 0 } }]);
    await e.goTo(hit.locator);
    await new Promise((r) => setTimeout(r, 400));
    const res = await e.anchorToRanges(hit.anchor);
    const rc = res.regions[0].rects[0];
    return { x: rc.x + rc.width / 2, y: rc.y + rc.height + 6 }; // 6 px under the line: the pad catches it
  });
  const box = await page.locator('#target').boundingBox();
  const t = await Touch.on(page);
  await t.tap(box!.x + spot.x, box!.y + spot.y);
  await expect.poll(() => events(page, 'decorationclick')).toHaveLength(1);
  expect((await events(page, 'decorationclick'))[0].id).toBe('h1');
  expect((await events(page, 'tap'))[0].hit).toBe('annotation');
});
