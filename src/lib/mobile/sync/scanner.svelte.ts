// "Scan QR code" on the pairing form: the official barcode-scanner plugin (Android/iOS only, loaded on demand so the
// desktop never touches it). Off the device the fake core can simulate a result (`__QUIRE_FAKE__.setNextScan`).
// The plugin draws the camera behind a transparent webview (`windowed`), so while `scanner.active` the page paints only
// the overlay (`html[data-scanning]`, PairForm) and Back cancels the scan.
import { back, platform } from '../../platform';

export type Scan = { text: string } | { denied: true } | null; // null: cancelled / nothing read

type Fake = { scanAvailable?: () => boolean; nextScan?: () => Scan };
const fake = (): Fake | undefined => (globalThis as { __QUIRE_FAKE__?: Fake }).__QUIRE_FAKE__;

export const scanner = $state({ active: false });
let cancelScan: (() => void) | null = null;
export const cancelScanning = (): void => cancelScan?.();

export const canScan = (): boolean => platform.android || !!fake()?.scanAvailable?.();

export async function scanQr(): Promise<Scan> {
  if (!platform.android) return fake()?.nextScan?.() ?? null;
  const p = await import('@tauri-apps/plugin-barcode-scanner');
  let perm = await p.checkPermissions();
  if (perm !== 'granted') perm = await p.requestPermissions();
  if (perm !== 'granted') return { denied: true };
  cancelScan = () => void p.cancel().catch(() => {});
  const popBack = back.push('scan', cancelScan);
  scanner.active = true;
  document.documentElement.setAttribute('data-scanning', '');
  try {
    const r = await p.scan({ windowed: true, formats: [p.Format.QRCode] });
    return r.content ? { text: r.content } : null;
  } catch {
    return null; // cancelled
  } finally {
    scanner.active = false;
    document.documentElement.removeAttribute('data-scanning');
    popBack();
    cancelScan = null;
  }
}
