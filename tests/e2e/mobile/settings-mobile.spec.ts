import { test, expect, boot, pressBack } from './helpers';
import { openSettingsAt } from './settings-helpers';

// Mobile Settings (M5): sections, search, settings written through the shared store. Phone: pushed screens;
// tablet: master-detail. Runs in the phone, tablet-landscape and tablet-portrait projects.

const setting = (page: import('@playwright/test').Page, key: string) =>
  page.evaluate((k) => (globalThis as any).__QUIRE__.settings.get(k), key);

test('lists the sections and opens one', async ({ page, form }) => {
  await boot(page, form);
  await openSettingsAt(page);
  await expect(page.locator('[data-testid=mobile-settings]:visible')).toBeVisible();
  for (const id of ['appearance', 'reading', 'text', 'speech', 'library', 'data', 'about'])
    await expect(page.getByTestId(`settings-section-${id}`)).toBeVisible();
  await page.getByTestId('settings-section-reading').click();
  if (form === 'phone') {
    await expect(page.getByTestId('settings-section-screen')).toBeVisible();
    await expect(page.getByTestId('tap-zones')).toBeVisible();
    await pressBack(page);
    await expect(page.getByTestId('settings-section-screen')).toHaveCount(0);
    await expect(page.getByTestId('settings-section-reading')).toBeVisible();
  } else {
    await expect(page.getByTestId('settings-detail').getByTestId('tap-zones')).toBeVisible();
  }
});

test('reading switches write the mobile settings', async ({ page, form }) => {
  await boot(page, form);
  await openSettingsAt(page, 'reading');
  expect((await setting(page, 'mobile')).volumeKeys).toBe(false);
  await page.getByRole('switch', { name: 'Volume keys turn pages' }).click();
  await expect.poll(async () => (await setting(page, 'mobile')).volumeKeys).toBe(true);
  await page.getByRole('switch', { name: 'Mirror for left hand' }).click();
  await expect.poll(async () => (await setting(page, 'mobile')).mirrorTapZones).toBe(true);
});

test('text size steps the shared typography, restore resets it', async ({ page, form }) => {
  await boot(page, form);
  await openSettingsAt(page, 'text');
  const before = (await setting(page, 'typography')).fontSize;
  await page.getByTestId('text-size').getByRole('button').last().click();
  await expect.poll(async () => (await setting(page, 'typography')).fontSize).toBeGreaterThan(before);
  await page.getByTestId('typography-reset').click();
  await expect.poll(async () => (await setting(page, 'typography')).fontSize).toBe(form === 'phone' ? 17 : 20);
});

test('search finds settings across sections', async ({ page, form }) => {
  await boot(page, form);
  await openSettingsAt(page);
  const search = page.getByTestId('settings-search');
  await search.fill('volume');
  const results = page.getByTestId('settings-results');
  await expect(results.getByText('Volume keys turn pages')).toBeVisible();
  await expect(results.getByText('Mirror for left hand')).toBeHidden();
  await search.fill('zzqqx');
  await expect(results.getByText('No settings match')).toBeVisible();
  await search.fill('');
  await expect(results).toHaveCount(0);
});

test('about shows the version', async ({ page, form }) => {
  await boot(page, form);
  await openSettingsAt(page, 'about');
  await expect(page.getByTestId('about-version')).toContainText(/\d+\.\d+/);
});
