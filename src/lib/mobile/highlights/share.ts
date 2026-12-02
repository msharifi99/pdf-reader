/**
 * Share out (DESIGN.md §6.2) through the Android share sheet (`core.androidShare`, M9).
 * The only place the mobile highlights and settings screens share from, so the transport can change in one spot.
 */
import { core } from '../../core/core';
import type { ShareRequest } from '../../core/bindings';
import { toast } from '../../ui';

export async function share(req: ShareRequest): Promise<void> {
  try {
    await core.androidShare(req);
  } catch (err) {
    console.warn('[share] failed', err);
    toast('Couldn’t share that.', { kind: 'warning' });
  }
}

export async function copy(text: string, what = 'Copied'): Promise<void> {
  try {
    await navigator.clipboard.writeText(text);
    toast(what, { duration: 1800 });
  } catch {
    toast('Couldn’t reach the clipboard.', { kind: 'warning' });
  }
}
