import { test, expect, boot, pressBack } from './helpers';
import { chapter, selectEpub } from '../helpers/annotations';
import { annotationsReady, exec, shownChrome } from './reader-helpers';
import { pairFake, seedHighlights } from './settings-helpers';

// The review set in docs/mobile/playwright-shots: each main screen per project (phone, tablet landscape, tablet
// portrait), in Dark and Solarized Light, at CSS pixels. On demand:
// SHOTS=1 SHOTS_DIR=docs/mobile/playwright-shots npx playwright test mobile/review-shots --project phone --project tablet-landscape --project tablet-portrait
test.skip(!process.env.SHOTS, 'screenshots only on demand (SHOTS=1)');

const OUT = process.env.SHOTS_DIR ?? 'test-results/mobile-shots';

for (const theme of ['dark', 'solarized-light']) {
  test(`review ${theme}`, async ({ page, form }, info) => {
    test.setTimeout(120_000);
    const phone = form === 'phone';
    let n = 0;
    const shot = async (name: string) => {
      await page.waitForTimeout(500);
      await page.screenshot({ path: `${OUT}/${info.project.name}-${theme}-${String(++n).padStart(2, '0')}-${name}.png`, scale: 'css' });
    };
    await page.addInitScript(() => localStorage.setItem('quire.readerHint', '1'));
    await boot(page, form, theme);
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.setInsets({ top: 32, bottom: 24 }));
    await pairFake(page);
    await seedHighlights(page);
    await page.waitForTimeout(300);
    await shot('library');

    await page.getByTestId(phone ? 'nav-search' : 'rail-search').click();
    await page.getByTestId('search-field').fill('the');
    await expect(page.getByTestId('search-books')).toBeVisible();
    await page.getByTestId('search-field').blur();
    await shot('search');
    await page.getByTestId('search-field').fill('');

    await page.getByTestId(phone ? 'nav-highlights' : 'rail-highlights').click();
    await expect(page.getByTestId('highlight-card').first()).toBeVisible();
    await shot('highlights');

    await page.evaluate((s) => (globalThis as any).__QUIRE_MOBILE__.openSettings(s), phone ? null : 'appearance');
    await expect(page.locator('[data-testid=mobile-settings]:visible')).toBeVisible();
    await shot('settings');
    if (phone) await pressBack(page);

    await page.evaluate((p) => (globalThis as any).__QUIRE__.openDocument(p), 'reflow/epub3.epub');
    await expect(page.getByTestId('mobile-reader')).toHaveAttribute('data-status', 'ready', { timeout: 20_000 });
    await annotationsReady(page);
    await chapter(page, 0);
    await shownChrome(page);
    await shot('reader-chrome');
    await exec(page, 'reader.openTheme');
    await shot('reader-theme');
    await pressBack(page);
    await chapter(page, 0);
    await selectEpub(page, 'It is a truth universally acknowledged');
    await expect(page.getByTestId('selection-menu')).toBeVisible();
    await shot('selection-menu');
    await page.getByTestId('selection-menu').getByRole('button', { name: /yellow/i }).click();
    await exec(page, 'reader.openNotes');
    await shot('notes');
  });
}
