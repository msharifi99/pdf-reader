import { test, expect } from './helpers';
import { openBook, R } from './reader-helpers';
import type { Page } from '@playwright/test';

// The line guide on touch: the side strips drag the band, and on release it lands on whole lines of text.

async function touchDrag(page: Page, testId: string, dy: number) {
  const box = (await page.getByTestId(testId).boundingBox())!;
  const x = box.x + box.width / 2;
  const y = box.y + box.height / 2;
  const c = await page.context().newCDPSession(page);
  await c.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y, id: 1 }] });
  for (let i = 1; i <= 6; i++) {
    await c.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x, y: y + (dy * i) / 6, id: 1 }] });
    await page.waitForTimeout(16);
  }
  await c.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
  await c.detach();
}

// the book opens on its cover (no text): go to a page of prose first
async function openOnText(page: Page, form: string) {
  await openBook(page, form, 'reflow/epub3.epub');
  await R(page, 'q.session.engine.next()');
  await page.waitForTimeout(400);
  await R(page, '(q.tools.ruler = true)');
  await expect(page.getByTestId('reading-ruler')).toBeVisible();
  await page.waitForTimeout(400); // the first snap
}

const band = (page: Page) => R<{ top: number; height: number }>(page, '({ top: q.tools.rulerTop, height: q.tools.rulerHeight })');

for (const side of ['ruler-move', 'ruler-move-end']) {
  test(`dragging the band by its ${side === 'ruler-move' ? 'left' : 'right'} strip moves it and it lands on whole lines`, async ({ page, form }) => {
    await openOnText(page, form);
    const before = await band(page);

    await touchDrag(page, side, 97); // an odd distance: lands between lines unless it snaps
    await page.waitForTimeout(150);
    const after = await band(page);
    expect(after.top).toBeGreaterThan(before.top + 60);
    expect(after.height).toBeGreaterThan(14);

    // snapped: snapping again changes nothing
    await R(page, 'q.tools.snapRuler()');
    expect(await band(page)).toEqual(after);
  });
}

test('the band snaps after a raw position between lines', async ({ page, form }) => {
  await openOnText(page, form);
  const snapped = await band(page);
  await R(page, `(q.tools.rulerTop = ${snapped.top} + Math.round(${snapped.height} / 2) + 3)`);
  await R(page, 'q.tools.snapRuler()');
  const again = await band(page);
  expect(again.top).not.toBe(snapped.top + Math.round(snapped.height / 2) + 3);
  await R(page, 'q.tools.snapRuler()');
  expect(await band(page)).toEqual(again);
});
