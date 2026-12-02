/**
 * Library-wide highlights on mobile (DESIGN.md §5.5): filter, group by book (most recent first) and export.
 * Pure: the screen feeds it `core.listAllAnnotations()` rows.
 */
import type { AnnotationWithBook } from '../../core/bindings';
import { asColor, position, toAnn, whereLabel, type Ann, type HighlightColor } from '../../annotations/model';
import { toMarkdown } from '../../annotations/markdown';

export type Filter = 'all' | 'notes' | HighlightColor;

export interface BookGroup {
  bookId: string;
  title: string;
  author: string;
  /** newest first */
  items: Ann[];
  highlights: number;
  notes: number;
  /** last change in this book (ms) */
  latest: number;
}

export const hasNote = (a: Ann): boolean => a.type === 'note' || !!a.note?.trim();

export function matches(a: Ann, f: Filter): boolean {
  if (f === 'all') return true;
  if (f === 'notes') return hasNote(a);
  return asColor(a.color) === f;
}

/** Highlights and notes (never bookmarks), grouped by book; books with the latest change first. */
export function group(rows: AnnotationWithBook[], filter: Filter = 'all', bookId: string | null = null): BookGroup[] {
  const by = new Map<string, BookGroup>();
  for (const r of rows) {
    if (r.annotation.type === 'bookmark' || r.annotation.deletedAt != null) continue;
    if (bookId && r.annotation.bookId !== bookId) continue;
    const a = toAnn(r.annotation);
    if (!matches(a, filter)) continue;
    let g = by.get(a.bookId);
    if (!g) by.set(a.bookId, (g = { bookId: a.bookId, title: r.bookTitle, author: r.bookAuthor, items: [], highlights: 0, notes: 0, latest: 0 }));
    g.items.push(a);
    g.highlights++;
    if (hasNote(a)) g.notes++;
    g.latest = Math.max(g.latest, a.updatedAt, a.createdAt);
  }
  const out = [...by.values()];
  for (const g of out) g.items.sort((x, y) => y.createdAt - x.createdAt);
  return out.sort((x, y) => y.latest - x.latest);
}

/** Every book's highlights as one Markdown file (each book its own front-matter section), in reading order. */
export function markdown(groups: BookGroup[], formats: Map<string, string>, now = new Date()): string {
  return groups
    .map((g) => {
      const items = [...g.items]
        .sort((x, y) => position(x.anchor.locator) - position(y.anchor.locator))
        .map((ann) => ({ ann, chapter: '', where: whereLabel(ann.anchor.locator) }));
      return toMarkdown({ title: g.title, author: g.author, format: formats.get(g.bookId) ?? 'epub' }, items, now);
    })
    .join('\n');
}

const daysAgo = (ms: number, now: Date): number => {
  const day = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  return Math.round((day(now) - day(new Date(ms))) / 86_400_000);
};

/** "9:12 pm" today, "yesterday", "2 Nov", "2 Nov 2024" */
export function when(ms: number, now = new Date()): string {
  const d = new Date(ms);
  const n = daysAgo(ms, now);
  if (n === 0) return d.toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' }).toLowerCase();
  if (n === 1) return 'yesterday';
  return d.toLocaleDateString(undefined, { day: 'numeric', month: 'short', ...(d.getFullYear() !== now.getFullYear() ? { year: 'numeric' } : {}) });
}

/** "today", "yesterday", "2 Nov" for a book header */
export const day = (ms: number, now = new Date()): string => (daysAgo(ms, now) === 0 ? 'today' : when(ms, now));
