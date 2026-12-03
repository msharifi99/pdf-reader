// `quire://…` links arrive through the same channel as "Open with" paths (launch files + the open-files event). The
// shell routes them here instead of opening them as documents; the mobile shell registers the one handler.
let handler: ((url: string) => void) | null = null;
const queued: string[] = [];

export const isDeepLink = (s: string | undefined): s is string => !!s && /^quire:\/\//i.test(s);

/** Route a link; held until a handler registers (cold start: the link can beat the mobile chunk). */
export function routeDeepLink(url: string): void {
  if (handler) handler(url);
  else queued.push(url);
}

export function setDeepLinkHandler(fn: (url: string) => void): () => void {
  handler = fn;
  for (const u of queued.splice(0)) fn(u);
  return () => {
    if (handler === fn) handler = null;
  };
}
