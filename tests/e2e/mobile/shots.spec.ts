import { test, expect, boot } from './helpers';

// Screenshots of the mobile shell and primitives for review against docs/mobile/mockups.
// On demand: SHOTS=1 npx playwright test mobile/shots   (SHOTS_DIR to choose the folder)
test.skip(!process.env.SHOTS, 'screenshots only on demand (SHOTS=1)');

const OUT = process.env.SHOTS_DIR ?? 'test-results/mobile-shots';

for (const theme of ['dark', 'solarized-light']) {
  test(`shell ${theme}`, async ({ page, form }, info) => {
    test.setTimeout(120_000);
    const tag = `${info.project.name}-${theme}`;
    const shot = async (name: string) => {
      await page.waitForTimeout(400);
      await page.screenshot({ path: `${OUT}/${name}-${tag}.png` });
    };
    const insets = () => page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.setInsets({ top: 32, bottom: 24 }));
    await boot(page, form, theme);
    await insets();
    await shot('library');
    const nav = (id: string) => page.getByTestId(form === 'phone' ? `nav-${id}` : `rail-${id}`);
    await nav('highlights').click();
    await shot('highlights');
    await nav('library').click();
    if (form === 'phone') await page.getByTestId('open-settings').click();
    else await nav('settings').click();
    await expect(page.locator('[data-testid=mobile-settings]:visible')).toBeVisible();
    await shot('settings');

    await page.goto(`/?form=${form}&primitives`);
    await expect(page.getByTestId('primitives')).toBeVisible();
    await page.evaluate((t) => (globalThis as any).__QUIRE__.settings.set('theme', t), theme);
    await insets();
    await shot('primitives');
    await page.getByTestId('show-toast').click();
    await shot('snackbar');
    await page.getByTestId('open-tall-sheet').click();
    await shot('sheet-half');
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());
    await page.getByTestId('open-auto-sheet').click();
    await shot('sheet-auto');
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());
    await page.getByTestId('open-menu').click();
    await shot('action-sheet');
    await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.emitBack());
    if (form === 'tablet') {
      await page.getByTestId('open-panel').click();
      await shot('side-panel');
    }
  });
}
