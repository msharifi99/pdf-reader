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

// QR pairing: a quire://pair link or a scan only prefills the form; nothing is sent until Pair is tapped.
const LINK = 'quire://pair?server=https%3A%2F%2Fquire.example.com&code=K7QM2XWP';
const emitLink = (page: Page, url: string) => page.evaluate((u) => (globalThis as any).__QUIRE_FAKE__.emitOpenFiles([u]), url);
const pairCalls = (page: Page) => page.evaluate(() => (globalThis as any).__pairCalls as number);
async function countPairs(page: Page) {
  await page.evaluate(() => {
    const api = (globalThis as any).__QUIRE_FAKE__.api;
    const orig = api.syncPair;
    (globalThis as any).__pairCalls = 0;
    api.syncPair = (...a: unknown[]) => (((globalThis as any).__pairCalls += 1), orig(...a));
  });
}

test('a pair link prefills the form, focuses Pair and sends nothing until tapped', async ({ page, form }) => {
  await boot(page, form);
  await countPairs(page);
  await emitLink(page, LINK);
  await expect(vis(page, 'sync-pair')).toBeVisible();
  await expect(vis(page, 'pair-server')).toHaveValue('https://quire.example.com');
  await expect(vis(page, 'pair-code')).toHaveValue('K7QM2XWP');
  await expect(vis(page, 'pair-submit')).toBeFocused();
  expect(await pairCalls(page)).toBe(0);
  expect((await status(page)).state).toBe('off');
  await vis(page, 'pair-submit').click();
  await expect(vis(page, 'sync-status')).toBeVisible();
  expect(await pairCalls(page)).toBe(1);
});

test('an invalid link shows an error and changes nothing', async ({ page, form }) => {
  await boot(page, form);
  await emitLink(page, 'quire://pair?server=javascript%3Aalert(1)&code=K7QM2XWP');
  await expect(page.getByText('That isn’t a Quire pairing link.')).toBeVisible();
  await expect(page.getByTestId('mobile-sync')).toHaveCount(0);
});

test('a pair link on a paired phone opens Sync with a note and does not re-pair', async ({ page, form }) => {
  await boot(page, form);
  await pair(page);
  await expect(vis(page, 'sync-status')).toBeVisible();
  await countPairs(page);
  await emitLink(page, LINK);
  await expect(page.getByText(/already paired/)).toBeVisible();
  await expect(vis(page, 'sync-status')).toBeVisible();
  expect(await pairCalls(page)).toBe(0);
});

test('Scan QR code prefills from a scan result; denied camera shows a message', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.setNextScan({ denied: true }));
  await page.evaluate(() => (globalThis as any).__QUIRE_MOBILE__.openSync());
  await vis(page, 'pair-scan').click();
  await expect(vis(page, 'pair-scan-note')).toContainText('camera');
  await page.evaluate((u) => (globalThis as any).__QUIRE_FAKE__.setNextScan({ text: u }), LINK);
  await vis(page, 'pair-scan').click();
  await expect(vis(page, 'pair-code')).toHaveValue('K7QM2XWP');
  await expect(vis(page, 'pair-submit')).toBeFocused();
});

test('no Scan button without a scanner (fake core, desktop-like)', async ({ page, form }) => {
  await boot(page, form);
  await page.evaluate(() => (globalThis as any).__QUIRE_MOBILE__.openSync());
  await expect(vis(page, 'sync-pair')).toBeVisible();
  await expect(vis(page, 'pair-scan')).toHaveCount(0);
});
