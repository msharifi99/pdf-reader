// A pairing link (deep link or scanned QR) only PREFILLS the pairing form: a link from anywhere could point the phone at
// a stranger's server, so the user always taps Pair themselves. DESIGN.md §5.7.
import { core } from '../../core/core';
import { sync, paired } from '../../sync/sync.svelte';
import { toast } from '../../ui';
import { setDeepLinkHandler } from '../../shell/deeplink';
import { openSync } from '../nav.svelte';
import { parsePairLink, type PairLink } from './pairLink';

/** The link waiting for the form; PairForm takes it. */
export const prefill = $state({ link: null as PairLink | null });

/** Validate `raw` and queue it for the form. Returns the error text for the caller to show, or null. */
export function acceptPairLink(raw: string): string | null {
  const link = parsePairLink(raw);
  if (!link) return 'That isn’t a Quire pairing link.';
  prefill.link = link;
  return null;
}

/** Deep links while the mobile shell is up (also the ones that arrived during start-up). */
export function installPairLinks(): () => void {
  return setDeepLinkHandler(async (url) => {
    if (!sync.status) sync.status = await core.syncStatus().catch(() => null);
    if (paired()) {
      openSync();
      toast('This device is already paired. Unpair it first to use a different server.');
      return;
    }
    const err = acceptPairLink(url);
    if (err) toast(err);
    else openSync();
  });
}
