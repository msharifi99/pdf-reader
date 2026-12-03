// `quire://pair?server=<origin>&code=<code>` (DESIGN.md §5.7): from the server's Devices page, as a QR code or a link.
// A link can come from anywhere, so this only parses and validates; the caller PREFILLS the form and never pairs.

/** Same alphabet as the server's pairing codes (sync/quire-server/src/api.rs): upper case, no 0/O/1/I/L/U. */
const CODE = /^[2-9A-HJKMNP-TV-Z]{8}$/;

export type PairLink = { server: string; code: string };

export function parsePairLink(raw: string): PairLink | null {
  // by hand: older WebViews give non-special URLs (quire://) an empty hostname
  const m = /^quire:\/\/pair\/?\?([^#]*)/i.exec(raw.trim());
  if (!m) return null;
  const q = new URLSearchParams(m[1]);
  const server = q.get('server')?.trim() ?? '';
  const code = (q.get('code') ?? '').replace(/[\s-]/g, '').toUpperCase();
  if (!CODE.test(code)) return null;
  let s: URL;
  try {
    s = new URL(server);
  } catch {
    return null;
  }
  if ((s.protocol !== 'https:' && s.protocol !== 'http:') || !s.hostname || s.username || s.password) return null;
  return { server: s.origin, code };
}
