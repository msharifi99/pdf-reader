/**
 * Android has one webview, so the indexer runs inside the main one (desktop: hidden `indexer` window, see
 * indexer-main.ts). Same `runIndexer`, queue and `index-progress` events; it only differs in when it works:
 * never while a book is open (core reading flag) or the app is in the background, in small time slices
 * handed out by `requestIdleCallback`, one book at a time, engines disposed after each. The engines already
 * parse off-thread where they can (pdf.js worker, comic decode workers); lazy-loaded after boot.
 */
import { core, coreEvents } from '../core/core';
import { settings } from '../stores/settings.svelte';
import { PauseGate, runIndexer } from './indexer';

const START_DELAY_MS = 8000;
const RECHECK_MS = 120_000;
const SLICE_MS = 10;

const mobile = () => settings.value.mobile;
/** Settings › Library: `mobile.indexing`, and `mobile.indexOnlyWhileCharging` (needs the native charging state). */
const allowed = (charging: boolean) => mobile().indexing && (!mobile().indexOnlyWhileCharging || charging);

/** Paused while reading (core flag), while the page is hidden, or when the settings say not now. */
class AndroidGate extends PauseGate {
  private reading = false;
  private hidden = document.hidden;
  private charging = false;
  override async start(): Promise<void> {
    await super.start();
    await settings.ready;
    this.charging = (await core.androidPower().catch(() => ({ charging: true }))).charging;
    await coreEvents.onPowerChanged((p) => ((this.charging = p.charging), this.apply()));
    await coreEvents.onSettingsChanged((k) => k === 'mobile' && this.apply());
    this.reading = this.paused;
    this.apply();
    document.addEventListener('visibilitychange', () => {
      this.hidden = document.hidden;
      this.apply();
    });
  }
  override set(paused: boolean): void {
    this.reading = paused;
    this.apply();
  }
  private apply() {
    super.set(this.reading || this.hidden || !allowed(this.charging));
  }
}

const idle = () =>
  new Promise<void>((r) => (typeof requestIdleCallback === 'function' ? requestIdleCallback(() => r(), { timeout: 500 }) : setTimeout(r, 16)));

let started = false;

/** Idempotent. Call once after the UI is up. */
export function startAndroidIndexer(): void {
  if (started) return;
  started = true;
  setTimeout(() => void loop().catch((e) => console.warn('[indexer]', e)), START_DELAY_MS);
}

async function loop() {
  const gate = new AndroidGate();
  await gate.start();
  let wake: (() => void) | null = null;
  await coreEvents.onLibraryChanged(() => setTimeout(() => wake?.(), 3000));
  await coreEvents.onSettingsChanged((k) => k === 'mobile' && wake?.());
  let sliceStart = performance.now();
  const yieldNow = async () => {
    if (performance.now() - sliceStart < SLICE_MS) return;
    await idle();
    sliceStart = performance.now();
  };
  for (;;) {
    if (mobile().indexing) {
      await runIndexer({ gate, yieldNow, throttleMs: 150, betweenMs: 1500, batch: 5 });
    }
    await new Promise<void>((r) => {
      const t = setTimeout(r, RECHECK_MS);
      wake = () => (clearTimeout(t), r());
    });
  }
}
