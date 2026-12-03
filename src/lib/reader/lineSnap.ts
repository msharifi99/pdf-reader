/** Line guide snapping: the band frames whole lines of text instead of cutting through them. */

export interface Line {
  top: number;
  bottom: number;
}

/** Merge probe hits into distinct lines, top to bottom (hits from the same line overlap). */
export function mergeLines(hits: Line[]): Line[] {
  const sorted = hits.filter((h) => h.bottom - h.top > 2).sort((a, b) => a.top - b.top);
  const out: Line[] = [];
  for (const h of sorted) {
    const last = out[out.length - 1];
    const mid = (h.top + h.bottom) / 2;
    if (last && mid < last.bottom) {
      last.top = Math.min(last.top, h.top);
      last.bottom = Math.max(last.bottom, h.bottom);
    } else out.push({ ...h });
  }
  return out;
}

/**
 * The band moved by `top`/`height` lands on whole lines: it keeps the lines whose middle it covers (at least the one
 * nearest its centre) and fits them with a small margin, half the gap to the neighbours at most. Null: no text near.
 */
export function snapBand(lines: Line[], top: number, height: number): { top: number; height: number } | null {
  if (!lines.length) return null;
  const mid = (l: Line) => (l.top + l.bottom) / 2;
  let inside = lines.filter((l) => mid(l) >= top && mid(l) <= top + height);
  if (!inside.length) {
    const c = top + height / 2;
    inside = [lines.reduce((a, b) => (Math.abs(mid(b) - c) < Math.abs(mid(a) - c) ? b : a))];
  }
  const first = inside[0];
  const last = inside[inside.length - 1];
  const i = lines.indexOf(first);
  const j = lines.indexOf(last);
  const gapAbove = i > 0 ? first.top - lines[i - 1].bottom : Infinity;
  const gapBelow = j < lines.length - 1 ? lines[j + 1].top - last.bottom : Infinity;
  const pad = (g: number) => Math.max(0, Math.min(6, g / 2));
  const t = first.top - pad(gapAbove);
  return { top: Math.round(t), height: Math.round(last.bottom + pad(gapBelow) - t) };
}

/**
 * Line boxes of the visible text inside `root` between client y `from` and `to`, left of `right` and right of `left`
 * (other columns of a paginated section are laid out off to the side). Offset/scale map a section iframe's coordinates.
 */
function textLines(root: Element, from: number, to: number, left: number, right: number, ox = 0, oy = 0, scale = 1): Line[] {
  const doc = root.ownerDocument;
  const walk = doc.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  const range = doc.createRange();
  const out: Line[] = [];
  for (let n = walk.nextNode(); n; n = walk.nextNode()) {
    if (!n.nodeValue?.trim()) continue;
    const box = n.parentElement?.getBoundingClientRect();
    if (!box || oy + box.bottom * scale < from || oy + box.top * scale > to) continue; // cheap skip: the block is off the band
    range.selectNodeContents(n);
    for (const r of range.getClientRects()) {
      const top = oy + r.top * scale;
      const bottom = oy + r.bottom * scale;
      if (r.width > 0 && bottom >= from && top <= to && ox + r.left * scale < right && ox + r.right * scale > left) out.push({ top, bottom });
    }
  }
  return out;
}

/**
 * Text lines near the band, in client coordinates: in the section documents the engine shows in iframes (the EPUB
 * view keeps them in a closed shadow root, out of reach from the page), and in `host` itself (the PDF text layer).
 */
export function probeLines(host: Element, from: number, to: number, frames: Document[] = []): Line[] {
  const hits: Line[] = [];
  const { left, right } = host.getBoundingClientRect();
  for (const doc of frames) {
    const f = doc.defaultView?.frameElement as HTMLElement | null;
    if (!f || !doc.body) continue;
    const r = f.getBoundingClientRect();
    const scale = f.clientHeight ? r.height / f.clientHeight : 1; // fixed-layout sections can be scaled
    hits.push(...textLines(doc.body, from, to, left, right, r.left, r.top, scale));
  }
  hits.push(...textLines(host, from, to, left, right));
  return mergeLines(hits);
}
