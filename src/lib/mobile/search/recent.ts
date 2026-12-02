/** The last 8 searches (DESIGN.md §5.2 "RECENT"). Per device, never synced: kept in this webview's localStorage. */
const KEY = 'quire.mobile.recentSearches';
const MAX = 8;

export function loadRecent(): string[] {
  try {
    const v: unknown = JSON.parse(localStorage.getItem(KEY) ?? '[]');
    return Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string').slice(0, MAX) : [];
  } catch {
    return [];
  }
}

function save(list: string[]): string[] {
  try {
    localStorage.setItem(KEY, JSON.stringify(list));
  } catch {
    /* private mode / quota: recent searches are a convenience */
  }
  return list;
}

/** Most recent first, case-insensitive de-duplication. */
export function addRecent(q: string): string[] {
  const t = q.trim();
  if (!t) return loadRecent();
  return save([t, ...loadRecent().filter((x) => x.toLowerCase() !== t.toLowerCase())].slice(0, MAX));
}

export const removeRecent = (q: string): string[] => save(loadRecent().filter((x) => x !== q));
