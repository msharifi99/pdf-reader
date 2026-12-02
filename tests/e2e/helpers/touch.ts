import type { CDPSession, Page } from '@playwright/test';

/** Real touch input through the browser's input pipeline (touch-action, native scrolling and gestures all apply). */
export class Touch {
  private constructor(private readonly c: CDPSession, private readonly page: Page) {}
  static async on(page: Page): Promise<Touch> {
    return new Touch(await page.context().newCDPSession(page), page);
  }
  private send(type: 'touchStart' | 'touchMove' | 'touchEnd' | 'touchCancel', pts: [number, number][]) {
    return this.c.send('Input.dispatchTouchEvent', { type, touchPoints: pts.map(([x, y], i) => ({ x, y, id: i + 1 })) });
  }
  async tap(x: number, y: number, holdMs = 40) {
    await this.send('touchStart', [[x, y]]);
    await this.page.waitForTimeout(holdMs);
    await this.send('touchEnd', []);
  }
  async doubleTap(x: number, y: number, gap = 80) {
    await this.tap(x, y);
    await this.page.waitForTimeout(gap);
    await this.tap(x, y);
  }
  /** One finger from a to b in `steps` moves, `stepMs` apart; `hold` waits with the finger still down before lifting. */
  async drag(a: [number, number], b: [number, number], opts: { steps?: number; stepMs?: number; hold?: number; release?: boolean } = {}) {
    const { steps = 10, stepMs = 12, hold = 0, release = true } = opts;
    await this.send('touchStart', [a]);
    for (let i = 1; i <= steps; i++) {
      await this.send('touchMove', [[a[0] + ((b[0] - a[0]) * i) / steps, a[1] + ((b[1] - a[1]) * i) / steps]]);
      await this.page.waitForTimeout(stepMs);
    }
    if (hold) await this.page.waitForTimeout(hold);
    if (release) await this.send('touchEnd', []);
  }
  async release() {
    await this.send('touchEnd', []);
  }
  /** Two fingers around (cx, cy), moving apart (factor > 1) or together, starting `d0` px apart horizontally. */
  async pinch(cx: number, cy: number, factor: number, d0 = 120, steps = 12) {
    const p = (d: number): [number, number][] => [[cx - d / 2, cy], [cx + d / 2, cy]];
    await this.send('touchStart', p(d0));
    for (let i = 1; i <= steps; i++) {
      await this.send('touchMove', p(d0 * (1 + ((factor - 1) * i) / steps)));
      await this.page.waitForTimeout(16);
    }
    await this.send('touchEnd', []);
  }
}
