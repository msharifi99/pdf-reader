/**
 * Sync download rules live in core settings (`sync.*`, read by the Rust sync engine). The engine's defaults are the
 * desktop's (download everything, no limit); a phone or tablet starts with DESIGN.md §5.7's instead. They are
 * written before the first sync (pairing) and whenever Sync opens on a device that has none yet.
 */
import { core, isTauri } from '../../core/core';

export const SYNC_DEFAULTS = {
  'sync.downloadEverything': false,
  'sync.readElsewhere': true,
  'sync.storageLimitMb': 4096,
  /** mobile addition: automatic downloads wait for an unmetered network (opening a book always downloads) */
  'sync.wifiOnly': true,
} as const;
export type SyncKey = keyof typeof SYNC_DEFAULTS;

/** Write the mobile defaults for keys that were never set. Returns every key's value. */
export async function applyMobileDefaults(): Promise<Record<SyncKey, boolean | number>> {
  const all = await core.getAllSettings();
  const out = {} as Record<SyncKey, boolean | number>;
  for (const [k, def] of Object.entries(SYNC_DEFAULTS) as [SyncKey, boolean | number][]) {
    const v = all[k];
    if (typeof v === typeof def) out[k] = v as boolean | number;
    else {
      out[k] = def;
      await core.setSetting(k, def);
    }
  }
  return out;
}

/** The native Build.MANUFACTURER/MODEL name on Android, else the user agent's (null when neither has one). */
export async function nativeDeviceModel(): Promise<string | null> {
  return (isTauri() ? await core.androidDeviceName().catch(() => null) : null) || deviceModel();
}

/** "Pixel 8" from the WebView's user agent (Build.MODEL); null when it isn't there. */
export function deviceModel(ua = typeof navigator === 'undefined' ? '' : navigator.userAgent): string | null {
  const m = ua.match(/Android [\d.]+; ([^;)]+?)(?: Build\/[^;)]*)?[;)]/);
  const model = m?.[1]?.trim();
  return model && model !== 'K' && !/^wv$/i.test(model) ? model : null;
}
