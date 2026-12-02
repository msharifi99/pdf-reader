import { test, expect, pressBack } from './helpers';
import { chapter, selectEpub } from '../helpers/annotations';
import { installFakeSpeech } from '../helpers/speech';
import { openBook, annotationsReady, exec, shownChrome, tapAt } from './reader-helpers';

// Screenshots of the mobile reader's states for review against docs/mobile/mockups.
// On demand: SHOTS=1 npx playwright test mobile/reader-shots   (SHOTS_DIR to choose the folder)
test.skip(!process.env.SHOTS, 'screenshots only on demand (SHOTS=1)');

const OUT = process.env.SHOTS_DIR ?? 'test-results/mobile-shots';
const insets = (page: import('@playwright/test').Page) => page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.setInsets({ top: 32, bottom: 24 }));

for (const theme of ['dark', 'solarized-light']) {
  test(`reader epub ${theme}`, async ({ page, form }, info) => {
    test.setTimeout(120_000);
    const tag = `${info.project.name}-${theme}`;
    const shot = async (name: string) => {
      await page.waitForTimeout(450);
      await page.screenshot({ path: `${OUT}/reader-${name}-${tag}.png` });
    };
    await page.addInitScript(installFakeSpeech);
    await openBook(page, form, 'reflow/epub3.epub', theme);
    await insets(page);
    await annotationsReady(page);
    await chapter(page, 0);
    await shot('reading');
    await shownChrome(page);
    await shot('chrome');
    await tapAt(page, 0.5, 0.5);

    await exec(page, 'reader.openContents');
    await shot('contents');
    await pressBack(page);
    await exec(page, 'reader.openText');
    await shot('text');
    await pressBack(page);
    await exec(page, 'reader.openTheme');
    await shot('theme');
    await pressBack(page);

    await chapter(page, 0);
    await selectEpub(page, 'It is a truth universally acknowledged');
    await expect(page.getByTestId('selection-menu')).toBeVisible();
    await shot('selection');
    await page.getByTestId('selection-menu').getByRole('button', { name: /yellow/i }).click();
    await exec(page, 'reader.openNotes');
    await shot('notes');
    await pressBack(page);

    await exec(page, 'reader.find');
    const box = page.getByTestId(form === 'phone' ? 'search-sheet' : 'search-panel');
    await box.locator('input').fill('the');
    await expect(page.getByTestId('search-hit').first()).toBeVisible({ timeout: 10_000 });
    await shot('search');
    await pressBack(page);
    if (await page.getByTestId('find-bar').count()) await pressBack(page);

    await exec(page, 'reader.readAloud');
    await expect(page.getByTestId('read-aloud-pill')).toBeVisible();
    await shot('read-aloud');
    await page.getByTestId('read-aloud-pill').getByRole('button', { name: 'Stop reading aloud' }).click();

    await shownChrome(page);
    await page.evaluate(() => ((globalThis as any).__QUIRE_READER__.r.goTo = true));
    await shot('goto');
  });
}

for (const theme of ['dark', 'solarized-light', 'sepia']) {
  test(`reader pdf ${theme}`, async ({ page, form }, info) => {
    test.setTimeout(90_000);
    const tag = `${info.project.name}-${theme}`;
    const shot = async (name: string) => {
      await page.waitForTimeout(600);
      await page.screenshot({ path: `${OUT}/reader-pdf-${name}-${tag}.png` });
    };
    await openBook(page, form, 'pdf/text.pdf', theme);
    await insets(page);
    if (theme === 'sepia') await exec(page, 'reader.pageTint.smart');
    await shot('reading');
    await shownChrome(page);
    await shot('chrome');
    await exec(page, 'reader.openView');
    await shot('view');
  });
}

test('reader comic dark', async ({ page, form }, info) => {
  test.setTimeout(60_000);
  await openBook(page, form, 'comic/manga-rtl.cbz', 'dark');
  await insets(page);
  await shownChrome(page);
  await page.waitForTimeout(600);
  await page.screenshot({ path: `${OUT}/reader-comic-chrome-${info.project.name}-dark.png` });
});
