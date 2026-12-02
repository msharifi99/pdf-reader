import { type Page } from '@playwright/test';

/** Highlights across three fixture books (fake core), with notes and every ink. Returns the annotation ids. */
export async function seedHighlights(page: Page): Promise<string[]> {
  return page.evaluate(async () => {
    const f = (globalThis as any).__QUIRE_FAKE__;
    const books = await f.api.listBooks({});
    const by = (t: string) => books.find((b: any) => b.title === t)!.id as string;
    const make = (bookId: string, page: number, exact: string, color: string, note: string | null = null) =>
      f.api.createAnnotation({ bookId, type: 'highlight', color, anchor: { locator: { kind: 'reflow', cfi: '', fraction: page / 500 }, quote: { exact, prefix: '', suffix: '' } }, note, label: null });
    const out = [];
    out.push(await make(by('Pride and Prejudice'), 3, 'It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.', 'yellow'));
    out.push(await make(by('Middlemarch'), 40, 'What do we live for, if it is not to make life less difficult to each other?', 'green', 'The whole novel in one line.'));
    out.push(await make(by('Moby-Dick'), 206, 'the unaccompanied, secluded White Whale had haunted those uncivilized seas', 'yellow'));
    out.push(await make(by('Moby-Dick'), 207, 'the inordinate length of each separate voyage; the irregularity of the times of sailing from home', 'blue', 'Why the legend spread so slowly: whalers were out of contact for years.'));
    return out.map((a: any) => a.id as string);
  });
}

/** Pair the fake core directly (as if done earlier). */
export const pairFake = (page: Page, name = 'Pixel 8') =>
  page.evaluate(async (n) => {
    const g = globalThis as any;
    const s = await g.__QUIRE_FAKE__.api.syncPair('https://quire.homelab.rebbin.dev', 'https://quire.homelab-internal.rebbin.dev', 'K7QM2XWP', n);
    return s;
  }, name);

export const openSettingsAt = (page: Page, section: string | null = null) =>
  page.evaluate((s) => (globalThis as any).__QUIRE_MOBILE__.openSettings(s), section);
