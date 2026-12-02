import { test, expect, pressBack } from './helpers';
import { chapter, items, selectEpub } from '../helpers/annotations';
import { installFakeSpeech } from '../helpers/speech';
import { openBook, annotationsReady, where, exec, shownChrome, tapAt, R } from './reader-helpers';

// The mobile reader's features: selection menu, highlights and notes, typography, read-aloud, volume keys, immersive, comics.

type Call = { cmd: string; args: any };
const calls = (page: import('@playwright/test').Page, cmd: string): Promise<Call[]> =>
  page.evaluate((c) => (globalThis as any).__QUIRE_FAKE__.nativeCalls().filter((x: Call) => x.cmd === c), cmd);

test('long-press selection shows Quire’s menu clear of the selection; a colour highlights', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  await annotationsReady(page);
  await chapter(page, 0);
  await selectEpub(page, 'It is a truth universally acknowledged');
  const menu = page.getByTestId('selection-menu');
  await expect(menu).toBeVisible();
  // the menu never covers the selected text
  const sel = await R<{ y: number; height: number }>(page, 'q.readerApi.selectionRect?.() ?? null');
  const box = (await menu.boundingBox())!;
  if (sel) expect(box.y + box.height <= sel.y + 1 || box.y >= sel.y + sel.height - 1).toBe(true);
  await menu.getByRole('button', { name: /yellow/i }).click();
  await expect.poll(async () => (await items(page)).filter((a) => a.type === 'highlight').length).toBe(1);
  await expect(menu).toHaveCount(0);
});

test('tapping a highlight opens its menu: recolour, note, delete', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  await annotationsReady(page);
  await chapter(page, 0);
  await selectEpub(page, 'It is a truth universally acknowledged');
  await page.getByTestId('selection-menu').getByRole('button', { name: /yellow/i }).click();
  await expect.poll(async () => (await items(page)).length).toBe(1);
  const id = (await items(page))[0]!.id;
  // the engine's decoration click opens the edit menu
  await page.evaluate((id) => {
    const a = (globalThis as any).__QUIRE_ANNOTATIONS__;
    a.popover = { id, editing: false, rect: { left: 100, top: 300, right: 200, bottom: 320, width: 100, height: 20 } };
  }, id);
  const menu = page.getByTestId('highlight-menu');
  await expect(menu).toBeVisible();
  await menu.getByRole('button', { name: /green/i }).click();
  await expect.poll(async () => (await items(page))[0]?.color).toBe('green');

  await page.evaluate((id) => ((globalThis as any).__QUIRE_ANNOTATIONS__.popover = { id, editing: false, rect: { left: 100, top: 300, right: 200, bottom: 320, width: 100, height: 20 } }), id);
  await page.getByTestId('menu-note').click();
  await expect(page.getByTestId('note-sheet')).toBeVisible();
  await page.getByTestId('note-field').fill('A thought');
  await page.getByTestId('note-save').click();
  await expect.poll(async () => (await items(page))[0]?.note).toBe('A thought');

  await page.evaluate((id) => ((globalThis as any).__QUIRE_ANNOTATIONS__.popover = { id, editing: false, rect: { left: 100, top: 300, right: 200, bottom: 320, width: 100, height: 20 } }), id);
  await page.getByTestId('menu-delete').click();
  await expect.poll(async () => (await items(page)).length).toBe(0);
});

test('text settings change the book live', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  const size = () => R<number>(page, 'q.session.typography.fontSize');
  const before = await size();
  await exec(page, 'reader.openText');
  if (form === 'phone') {
    await expect(page.getByTestId('text-sheet')).toBeVisible();
    await page.getByTestId('text-size').getByRole('button', { name: 'Increase' }).click();
    await expect.poll(size).toBeGreaterThan(before);
    await pressBack(page);
    await expect(page.getByTestId('text-sheet')).toHaveCount(0);
  } else {
    await expect(page.getByTestId('tool-text')).toHaveAttribute('aria-pressed', 'true');
    // back closes the popover, not the book
    await pressBack(page);
    await expect(page.getByTestId('tool-text')).toHaveAttribute('aria-pressed', 'false');
    await expect(page.getByTestId('mobile-reader')).toBeVisible();
  }
});

test('volume keys turn pages when the setting is on', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  await page.evaluate(() => (globalThis as any).__QUIRE__.settings.update('mobile', (m: any) => ({ ...m, volumeKeys: true })));
  const start = (await where(page)) ?? 0;
  await page.waitForTimeout(100);
  await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitVolumeKey('down'));
  await expect.poll(() => where(page)).toBeGreaterThan(start);
  await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitVolumeKey('up'));
  await expect.poll(() => where(page)).toBeCloseTo(start, 5);
});

test('system bars: immersive while the chrome is hidden', async ({ page, form }) => {
  await openBook(page, form, 'reflow/epub3.epub');
  await expect.poll(async () => (await calls(page, 'immersive')).at(-1)?.args.on).toBe(true);
  await shownChrome(page);
  await expect.poll(async () => (await calls(page, 'immersive')).at(-1)?.args.on).toBe(false);
  await tapAt(page, 0.5, 0.5);
  await expect.poll(async () => (await calls(page, 'immersive')).at(-1)?.args.on).toBe(true);
  // closing the book brings the bars back
  await pressBack(page);
  await expect(page.getByTestId('reader-layer')).toHaveCount(0);
  await expect.poll(async () => (await calls(page, 'immersive')).at(-1)?.args.on).toBe(false);
});

test('read aloud: the pill plays, pauses and stops; its sheet opens', async ({ page, form }) => {
  await page.addInitScript(installFakeSpeech);
  await openBook(page, form, 'reflow/epub3.epub');
  await exec(page, 'reader.readAloud');
  const pill = page.getByTestId('read-aloud-pill');
  await expect(pill).toBeVisible();
  await expect.poll(() => page.evaluate(() => (globalThis as any).__fakeSpeech.spoken.length)).toBeGreaterThan(0);
  await page.getByTestId('read-aloud-play').click();
  await expect.poll(() => page.getByTestId('read-aloud-play').getAttribute('aria-label')).toBe('Play');
  await page.getByTestId('read-aloud-open').click();
  await expect(page.getByTestId('player-sheet')).toBeVisible();
  await pressBack(page);
  await expect(page.getByTestId('player-sheet')).toHaveCount(0);
  await pill.getByRole('button', { name: 'Stop reading aloud' }).click();
  await expect(pill).toHaveCount(0);
});

test('right-to-left comic: a tap on the left goes forward', async ({ page, form }) => {
  await openBook(page, form, 'comic/manga-rtl.cbz');
  await expect.poll(() => R(page, 'q.session.direction')).toBe('rtl');
  const page0 = () => R<number>(page, 'q.session.location?.progress.page?.index ?? 0');
  const start = await page0();
  await tapAt(page, 0.08, 0.5);
  await expect.poll(page0).toBeGreaterThan(start);
});

test('scrubber drags to a page', async ({ page, form }) => {
  await openBook(page, form, 'pdf/text.pdf');
  await shownChrome(page);
  const bar = page.getByTestId('scrubber');
  const b = (await bar.boundingBox())!;
  await page.mouse.move(b.x + 4, b.y + b.height / 2);
  await page.mouse.down();
  await page.mouse.move(b.x + b.width * 0.9, b.y + b.height / 2, { steps: 6 });
  await expect(page.getByTestId('scrubber-label')).toBeVisible();
  await page.mouse.up();
  await expect.poll(() => where(page)).toBeGreaterThan(0.5);
});

test('comics without a direction open in the default direction from settings', async ({ page, form }) => {
  await page.addInitScript(() => localStorage.setItem('quire.readerHint', '1'));
  const { boot } = await import('./helpers');
  await boot(page, form);
  await page.evaluate(() => (globalThis as any).__QUIRE__.settings.update('mobile', (m: any) => ({ ...m, comicDirection: 'rtl' })));
  await page.evaluate(() => (globalThis as any).__QUIRE__.openDocument('comic/comic.cbz'));
  await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-status', 'ready', { timeout: 20_000 });
  await expect.poll(() => R(page, 'q.session.direction')).toBe('rtl');
});
