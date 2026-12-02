/** Sync state → what the card, the status screen and the rail show (DESIGN.md §5.7, copy deck §9). */
import type { SyncStatus } from '../../core/bindings';
import type { IconName } from '../../ui/icons';

export type Tone = 'success' | 'muted' | 'danger' | 'accent';

export function stateView(s: SyncStatus | null): { icon: IconName; title: string; tone: Tone } {
  switch (s?.state) {
    case 'syncing':
      return { icon: 'sync', title: 'Syncing…', tone: 'accent' };
    case 'offline':
      return { icon: 'cloud-off', title: 'Offline', tone: 'muted' };
    case 'error':
    case 'revoked':
      return { icon: 'warning', title: 'Can’t sync', tone: 'danger' };
    default:
      return { icon: 'cloud-check', title: 'Up to date', tone: 'success' };
  }
}

/** "just now", "2 min ago", "3 h ago", "yesterday", "12 Nov" */
export function ago(ms: number | null | undefined, now = Date.now()): string {
  if (!ms) return 'not yet';
  const s = Math.max(0, Math.round((now - ms) / 1000));
  if (s < 60) return 'just now';
  if (s < 3600) return `${Math.round(s / 60)} min ago`;
  if (s < 86400) return `${Math.round(s / 3600)} h ago`;
  if (s < 172800) return 'yesterday';
  return new Date(ms).toLocaleDateString(undefined, { day: 'numeric', month: 'short' });
}

/** "quire.example.com" from "https://quire.example.com/". */
export const host = (url: string | null | undefined): string => (url ?? '').replace(/^[a-z]+:\/\//i, '').replace(/\/+$/, '');

/** The route the last sync took: the address at home, or the internet one. */
export const route = (s: SyncStatus): 'LAN' | 'Internet' | null => (!s.via ? null : s.lanUrl && host(s.via) === host(s.lanUrl) ? 'LAN' : 'Internet');

export function formatBytes(n: number): string {
  if (n < 1024 * 1024) return `${Math.max(0, Math.round(n / 1024))} KB`;
  if (n < 1024 ** 3) return `${Math.round(n / 1024 ** 2)} MB`;
  return `${(n / 1024 ** 3).toFixed(1).replace(/\.0$/, '')} GB`;
}
