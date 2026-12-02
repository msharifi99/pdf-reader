import { test, expect, boot } from './helpers';
import { seedHighlights } from './settings-helpers';

// The library-wide Highlights view (M5): grouped by book, filters and search, long-press menu
// (note, colour, delete with Undo), opening at the passage, Markdown export through the share sheet.

type Page = import('@playwright/test').Page;

async function openHighlights(page: Page, form: string) {
  await boot(page, form);
  await seedHighlights(page);
  await page.getByTestId(form === 'phone' ? 'nav-highlights' : 'rail-highlights').click();
  await expect(page.getByTestId('mobile-highlights')).toBeVisible();
  await expect(cards(page)).toHaveCount(4);
}

const cards = (page: Page) => page.locator('[data-testid=highlight-card]:visible');
const card = (page: Page, text: string) => cards(page).filter({ hasText: text });

test('groups by book, filters and searches', async ({ page, form }) => {
  await openHighlights(page, form);
  await expect(page.locator('[data-testid=highlights-book]:visible').first()).toBeVisible();
  await page.getByTestId('filter-notes').click();
  await expect(cards(page)).toHaveCount(2);
  await page.getByTestId('filter-yellow').click();
  await expect(cards(page)).toHaveCount(2);
  await page.getByTestId('filter-all').click();
  await page.getByTestId('highlights-search').fill('secluded');
  await expect(cards(page)).toHaveCount(1);
  await expect(cards(page)).toContainText('White Whale');
  await page.getByTestId('highlights-search').fill('');
  await expect(cards(page)).toHaveCount(4);
});

test('long-press menu edits the note, recolours, and deletes with Undo', async ({ page, form }) => {
  await openHighlights(page, form);
  const pride = () => card(page, 'universally acknowledged');
  const menu = page.getByTestId('highlight-menu');
  await pride().click({ button: 'right' });
  await expect(menu).toBeVisible();
  await menu.getByText('Add a note').click();
  await page.getByTestId('note-text').fill('Famous opening.');
  await page.getByTestId('note-save').click();
  await expect(pride()).toContainText('Famous opening.');

  await pride().click({ button: 'right' });
  await menu.getByText('Pink').click();
  await page.getByTestId('filter-pink').click();
  await expect(cards(page)).toHaveCount(1);
  await page.getByTestId('filter-all').click();

  await pride().click({ button: 'right' });
  await menu.getByText('Delete').click();
  await expect(cards(page)).toHaveCount(3);
  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(cards(page)).toHaveCount(4);
});

test('exports Markdown to the share sheet', async ({ page, form }) => {
  await openHighlights(page, form);
  await page.locator('[data-testid=highlights-export]:visible').first().click();
  await expect
    .poll(async () => JSON.stringify(await page.evaluate(() => (globalThis as any).__QUIRE_FAKE__.nativeCalls())))
    .toContain('White Whale');
});

test('tapping a highlight opens the book', async ({ page, form }) => {
  await openHighlights(page, form);
  await card(page, 'White Whale').click();
  await expect(page.getByTestId('mobile-reader')).toBeVisible({ timeout: 20_000 });
});
