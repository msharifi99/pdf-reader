import { test, expect, boot } from './helpers';

// Sync pairing and status (M5): pair with server + one-time code, mobile defaults written before the first sync,
// status card, storage limit, unpair.

type Page = import('@playwright/test').Page;

const setting = (page: Page, key: string) => page.evaluate(async (k) => (await (globalThis as any).__QUIRE_FAKE__.api.getAllSettings())[k], key);
const status = (page: Page) => page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.api.syncStatus());
const vis = (page: Page, id: string) => page.locator(`[data-testid=mobile-sync]:visible [data-testid=${id}]:visible`);

async function pair(page: Page) {
  await page.evaluate(() => (globalThis as any).__QUIRE_MOBILE__.openSync());
  await expect(vis(page, 'sync-pair')).toBeVisible();
  await vis(page, 'pair-server').fill('quire.example.com');
  await vis(page, 'pair-code').fill('k7qm-2xwp');
  await vis(page, 'pair-name').fill('Test device');
  await vis(page, 'pair-submit').click();
}

test('pairs, writes the mobile sync defaults, and shows the status', async ({ page, form }) => {
  await boot(page, form);
  await pair(page);
  await expect(vis(page, 'sync-status')).toBeVisible();
  await expect(vis(page, 'sync-state')).toContainText(/Up to date|Synced/);
  expect(await setting(page, 'sync.downloadEverything')).toBe(false);
  expect(await setting(page, 'sync.storageLimitMb')).toBe(4096);
  const s = await status(page);
  expect(s.serverUrl).toBe('https://quire.example.com');
  expect(s.deviceName).toBe('Test device');
});

test('a bad code shows the error and stays on the form', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(() => {
    (globalThis as any).__QUIRE_FAKE__.api.syncPair = async () => {
      throw new Error('bad_code');
    };
  });
  await pair(page);
  await expect(vis(page, 'pair-error')).toContainText('code didn’t work');
  await expect(vis(page, 'sync-status')).toHaveCount(0);
});

test('storage limit steps and unpair returns to the form', async ({ page, form }) => {
  await boot(page, form);
  await pair(page);
  await vis(page, 'storage-limit').getByRole('button').last().click();
  await expect.poll(() => setting(page, 'sync.storageLimitMb')).toBe(8192);
  await vis(page, 'unpair').click();
  await page.getByTestId('confirm-unpair').click();
  await expect(vis(page, 'sync-pair')).toBeVisible();
  expect((await status(page)).state).toBe('off');
});
