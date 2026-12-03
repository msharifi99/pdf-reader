// Engines cut a fixed number of characters around a search match (40 for PDF and comics), often mid-word
// ("g a neighbourhood"), which reads as a typo. These start and end the context on a word and mark the cut.
// shortcut: a context under 30 characters is taken as the real start/end of the text; an engine that cuts shorter slips through.

/** The context before the match: at most ~60 characters, starting on a whole word. */
export function lead(t: string): string {
  const s = t.replace(/^…/, '').slice(-60);
  if (s.length < 30 && s === t) return s.trimStart();
  const i = s.indexOf(' ');
  return '…' + (i >= 0 && i < s.length - 1 ? s.slice(i + 1) : s);
}

/** The context after the match: at most ~120 characters, ending on a whole word. */
export function tail(t: string): string {
  const s = t.replace(/…$/, '').slice(0, 120);
  if (s.length < 30 && s === t) return s;
  const i = s.lastIndexOf(' ');
  return (i > 0 ? s.slice(0, i) : s) + '…';
}
