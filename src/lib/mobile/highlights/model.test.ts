import { describe, expect, it } from 'vitest';
import type { Annotation, AnnotationWithBook } from '../../core/bindings';
import { day, group, markdown, when } from './model';

const row = (id: string, bookId: string, at: number, extra: Partial<Annotation> = {}): AnnotationWithBook => ({
  annotation: {
    id,
    bookId,
    type: 'highlight',
    color: 'yellow',
    anchor: { locator: { kind: 'fixed', page: Number(id.slice(1)) }, quote: { exact: `quote ${id}`, prefix: '', suffix: '' } },
    note: null,
    label: null,
    createdAt: at,
    updatedAt: at,
    deletedAt: null,
    ...extra,
  },
  bookTitle: bookId === 'b1' ? 'Walden' : 'Moby-Dick',
  bookAuthor: 'X',
});

const rows = [
  row('a1', 'b1', 100),
  row('a2', 'b2', 300, { color: 'blue', note: 'why' }),
  row('a3', 'b2', 200),
  row('a4', 'b1', 50, { type: 'bookmark' }),
  row('a5', 'b1', 120, { deletedAt: 130 }),
];

describe('mobile highlights model', () => {
  it('groups by book, latest book first, newest first inside, without bookmarks or deleted ones', () => {
    const g = group(rows);
    expect(g.map((x) => x.bookId)).toEqual(['b2', 'b1']);
    expect(g[0]!.items.map((a) => a.id)).toEqual(['a2', 'a3']);
    expect(g[0]).toMatchObject({ highlights: 2, notes: 1 });
    expect(g[1]!.items.map((a) => a.id)).toEqual(['a1']);
  });

  it('filters by notes, colour and book', () => {
    expect(group(rows, 'notes').flatMap((x) => x.items.map((a) => a.id))).toEqual(['a2']);
    expect(group(rows, 'blue').flatMap((x) => x.items.map((a) => a.id))).toEqual(['a2']);
    expect(group(rows, 'all', 'b1').map((x) => x.bookId)).toEqual(['b1']);
  });

  it('exports every book in reading order', () => {
    const md = markdown(group(rows), new Map([['b2', 'pdf']]), new Date(2026, 0, 2));
    expect(md).toContain('# Moby-Dick');
    expect(md).toContain('# Walden');
    expect(md.indexOf('quote a2')).toBeLessThan(md.indexOf('quote a3'));
    expect(md).toContain('why');
  });

  it('says when, relative to today', () => {
    const now = new Date(2026, 10, 12, 21, 30);
    expect(when(new Date(2026, 10, 12, 21, 12).getTime(), now)).toMatch(/9:12/);
    expect(when(new Date(2026, 10, 11, 8).getTime(), now)).toBe('yesterday');
    expect(day(new Date(2026, 10, 12, 1).getTime(), now)).toBe('today');
    expect(when(new Date(2025, 1, 2).getTime(), now)).toMatch(/2025/);
  });
});
