import { test, expect, boot } from './helpers';
import { openSettingsAt, pairFake, seedHighlights } from './settings-helpers';

// Screenshots of Settings, Highlights and Sync for review against docs/mobile/mockups (phone-settings-*,
// tablet-settings-*, phone-highlights-*, phone-sync-*). On demand: SHOTS=1 SHOTS_DIR=… npx playwright test mobile/settings-shots
test.skip(!process.env.SHOTS, 'screenshots only on demand (SHOTS=1)');

const OUT = process.env.SHOTS_DIR ?? 'test-results/mobile-shots';

for (const theme of ['dark', 'solarized-light']) {
  test(`settings, highlights, sync ${theme}`, async ({ page, form }, info) => {
    test.setTimeout(180_000);
    const tag = `${info.project.name}-${theme}`;
    const shot = async (name: string) => {
      await page.waitForTimeout(450);
      await page.screenshot({ path: `${OUT}/${name}-${tag}.png` });
    };
    await boot(page, form);
    await page.evaluate((t) => {
      const s = (globalThis as any).__QUIRE__.settings;
      s.set('followSystem', false);
      s.set('theme', t);
    }, theme);
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.setInsets({ top: 32, bottom: 24 }));
    const phone = form === 'phone';
    const settingsEl = page.locator('[data-testid=mobile-settings]:visible');

    // Sync: unpaired pairing screen
    await page.evaluate(() => (globalThis as any).__QUIRE_MOBILE__.openSync());
    await expect(page.getByTestId('sync-pair').first()).toBeVisible();
    await page.getByTestId('pair-server').first().fill('quire.homelab.rebbin.dev');
    await page.getByTestId('pair-code').first().fill('K7QM2X');
    await page.getByTestId('pair-code').first().focus();
    await shot('sync-pair');
    if (phone) await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());

    // Settings root (unpaired card on the phone), then paired
    await pairFake(page);
    await seedHighlights(page);
    await openSettingsAt(page, phone ? null : 'reading');
    await expect(settingsEl).toBeVisible();
    await shot('settings');
    if (!phone) {
      await page.getByTestId('settings-section-appearance').click();
      await shot('settings-appearance');
      await page.getByTestId('settings-section-text').click();
      await shot('settings-text');
      await page.getByTestId('settings-section-sync').click();
      await shot('sync-status');
      await page.getByTestId('settings-search').fill('dark');
      await shot('settings-search');
      return void (await highlights());
    }
    await page.getByTestId('settings-search').fill('page');
    await shot('settings-search');
    await page.getByTestId('settings-search').fill('');
    for (const id of ['appearance', 'reading', 'text', 'library', 'data', 'about']) {
      await page.getByTestId(`settings-section-${id}`).click();
      await expect(page.getByTestId('settings-section-screen')).toBeVisible();
      await shot(`settings-${id}`);
      await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());
      await expect(page.getByTestId('settings-section-screen')).toHaveCount(0);
    }
    await page.getByTestId('sync-card').click();
    await expect(page.getByTestId('sync-status').last()).toBeVisible();
    await shot('sync-status');
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());
    await highlights();

    async function highlights() {
      await page.getByTestId(phone ? 'nav-highlights' : 'rail-highlights').click();
      await expect(page.getByTestId('highlight-card').first()).toBeVisible();
      await shot('highlights');
      await page.getByTestId('highlight-card').first().click({ button: 'right' });
      await expect(page.getByTestId('highlight-menu')).toBeVisible();
      await shot('highlights-menu');
    }
  });
}
