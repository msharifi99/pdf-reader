/**
 * Touch for the PDF engine: swipe-to-turn in paginated flow (the neighbouring page slides in under the finger), pan and
 * fling when zoomed past fit, pinch and double-tap zoom. Scrolled flow keeps the browser's native momentum scrolling
 * (`touch-action: pan-x pan-y`); only the pinch is ours there.
 */
import { fling, recognise, reducedMotion, swipeVerdict, tween } from '../touch';
import type { TouchOptions } from '../types';

export interface PdfTouchHost {
  root: HTMLElement;
  opts(): TouchOptions;
  paginated(): boolean;
  rtl(): boolean;
  /** Rows of the layout: index of the one under the viewport centre, and the number of rows. */
  curRow(): number;
  rowCount(): number;
  rowTop(r: number): number;
  rowHeight(r: number): number;
  /** Width of the pages of row `r` side by side, CSS px. */
  rowWidth(r: number): number;
  /** The mounted row element, if any. */
  rowEl(r: number): HTMLElement | undefined;
  /** Show row `r` (instant) as a page turn. */
  commitRow(r: number): void;
  zoom(): number;
  /** Zoom of the fit mode the reader is in (the 1x of the pinch range). */
  fitZoom(): number;
  /** Set the zoom, keeping the content point that was under `from` under `at`. */
  zoomTo(z: number, at: { x: number; y: number }, from?: { x: number; y: number }): void;
  /** Go back to the fit mode (after pinching out). */
  restoreFit(): void;
  hasSelection(): boolean;
  /** Report the gesture (the engine emits `pinch`). */
  pinchEvent(phase: 'start' | 'change' | 'end', scale: number, x: number, y: number): void;
}

export class PdfTouch {
  private swipe: { c: number; dx: number; anim?: { cancel: () => void } } | null = null;
  private stopFling: () => void = () => {};
  private pz: { z0: number; last: { x: number; y: number }; raf: number; pending?: { z: number; x: number; y: number } } | null = null;

  constructor(
    private readonly h: PdfTouchHost,
    signal: AbortSignal,
  ) {
    const { root } = h;
    recognise(root, {
      claim: (axis, dx, dy) => this.claim(axis, dx, dy),
      swipeMove: (dx) => this.swipeMove(dx),
      swipeEnd: (dx, vx) => this.swipeEnd(dx, vx),
      pan: (dx, dy) => this.pan(dx, dy),
      panEnd: (vx, vy) => {
        this.stopFling = fling(vx, vy, (dx, dy) => this.pan(dx, dy));
      },
      pinchStart: (x, y) => this.pinchStart(x, y),
      pinchMove: (s, x, y) => this.pinchMove(s, x, y),
      pinchEnd: () => this.pinchEnd(),
      hasSelection: () => h.hasSelection(),
    }, signal);
    root.addEventListener('pointerdown', () => this.stopFling(), { signal, capture: true });
    this.refresh();
    signal.addEventListener('abort', () => this.stopFling(), { once: true });
  }

  /** Re-derive `touch-action` after a flow/zoom/layout change. */
  refresh(): void {
    this.h.root.style.touchAction = this.h.paginated() ? 'none' : 'pan-x pan-y';
  }

  private canPanX(dir: number): boolean {
    const r = this.h.root;
    const max = r.scrollWidth - r.clientWidth;
    // the scroll range also covers the widest page of the book: only the current row's own width says "zoomed"
    if (this.h.rowWidth(this.h.curRow()) <= r.clientWidth + 4 || max < 1) return false;
    // dir > 0: finger moves right, content scrolls left
    return dir > 0 ? r.scrollLeft > 1 : r.scrollLeft < max - 1;
  }

  private rowRoom(dir: number): boolean {
    const { root } = this.h;
    const c = this.h.curRow();
    const top = this.h.rowTop(c);
    const max = top + this.h.rowHeight(c) - root.clientHeight;
    return dir > 0 ? root.scrollTop > top + 1 : root.scrollTop < max - 1;
  }

  private claim(axis: 'x' | 'y', dx: number, dy: number): 'swipe' | 'pan' | null {
    if (!this.h.paginated()) return null; // native scrolling owns one-finger drags
    this.reset();
    if (axis === 'x') {
      if (this.canPanX(dx)) return 'pan';
      return this.h.opts().swipe ? 'swipe' : null;
    }
    return this.rowRoom(dy) ? 'pan' : null;
  }

  /** Move the content with the finger inside the current row. Returns false once it can go no further. */
  private pan(dx: number, dy: number): boolean {
    const { root } = this.h;
    const c = this.h.curRow();
    const top = this.h.rowTop(c);
    const max = top + this.h.rowHeight(c) - root.clientHeight;
    const l = root.scrollLeft;
    const t = root.scrollTop;
    root.scrollLeft = l - dx;
    root.scrollTop = Math.min(Math.max(t - dy, top), Math.max(top, max));
    return root.scrollLeft !== l || root.scrollTop !== t;
  }

  // ---- swipe to turn -------------------------------------------------------------------------

  private place(c: number, dx: number): void {
    const W = this.h.root.scrollWidth; // rows are centred in the full scroll range, so neighbours sit one range away
    const sign = this.h.rtl() ? -1 : 1;
    const st = this.h.root.scrollTop;
    for (const r of [c - 1, c, c + 1]) {
      const el = this.h.rowEl(r);
      if (!el) continue;
      el.style.willChange = 'transform';
      el.style.transform = `translate(${dx + (r - c) * W * sign}px, ${st - this.h.rowTop(r)}px)`;
    }
  }

  private clear(c: number): void {
    for (const r of [c - 1, c, c + 1]) {
      const el = this.h.rowEl(r);
      if (el) el.style.transform = el.style.willChange = '';
    }
  }

  private swipeMove(dx: number): void {
    const s = (this.swipe ??= { c: this.h.curRow(), dx: 0 } as NonNullable<PdfTouch['swipe']>);
    // finger moving left (dx < 0) reveals the next page in LTR, the previous in RTL
    const dir = (dx < 0 ? 1 : -1) * (this.h.rtl() ? -1 : 1);
    const target = s.c + dir;
    const blocked = target < 0 || target >= this.h.rowCount();
    s.dx = blocked ? dx * 0.3 : dx; // rubber band at the ends
    this.place(s.c, s.dx);
  }

  private swipeEnd(dx: number, vx: number): void {
    const s = this.swipe;
    if (!s) return;
    const W = this.h.root.scrollWidth;
    const v = swipeVerdict(dx, vx, this.h.root.clientWidth, this.h.opts());
    const rtl = this.h.rtl();
    const dir = v === 0 ? 0 : (v < 0 ? 1 : -1) * (rtl ? -1 : 1);
    const target = s.c + dir;
    const ok = dir !== 0 && target >= 0 && target < this.h.rowCount();
    const end = ok ? (v < 0 ? -W : W) : 0;
    const left = Math.abs(end - s.dx);
    // duration scales with the remaining distance and the release speed, 120..max ms
    const base = this.h.opts().turnMs;
    const ms = reducedMotion() ? 0 : Math.min(base, Math.max(120, left / Math.max(0.6, Math.abs(vx)) )) * (ok ? 1 : 0.8);
    const t = tween(s.dx, end, ms, (x) => this.place(s.c, x));
    s.anim = t;
    void t.done.then(() => {
      if (this.swipe !== s) return;
      this.swipe = null;
      this.clear(s.c);
      if (ok) this.h.commitRow(target);
    });
  }

  /** Animated page turn for next()/prev() (`dir` +1/-1 in reading order). Resolves when the new page is committed. */
  async slide(dir: 1 | -1): Promise<void> {
    const c = this.h.curRow();
    const target = c + dir;
    if (target < 0 || target >= this.h.rowCount()) return;
    const o = this.h.opts();
    if (o.turnAnimation !== 'slide' || reducedMotion() || !this.h.rowEl(target) || this.swipe) {
      this.h.commitRow(target);
      return;
    }
    const W = this.h.root.scrollWidth;
    const end = -dir * W * (this.h.rtl() ? -1 : 1);
    const s: NonNullable<PdfTouch['swipe']> = (this.swipe = { c, dx: 0 });
    const t = tween(0, end, o.turnMs, (x) => this.place(c, x));
    s.anim = t;
    await t.done;
    if (this.swipe !== s) return;
    this.swipe = null;
    this.clear(c);
    this.h.commitRow(target);
  }

  get turning(): boolean {
    return !!this.swipe;
  }

  /** Abort a swipe in progress (layout is about to change). */
  reset(): void {
    const s = this.swipe;
    if (!s) return;
    s.anim?.cancel();
    this.swipe = null;
    this.clear(s.c);
  }

  // ---- pinch and double-tap zoom -------------------------------------------------------------

  private pinchStart(x: number, y: number): void {
    this.reset();
    this.stopFling();
    this.pz = { z0: this.h.zoom(), last: { x, y }, raf: 0 };
    this.h.pinchEvent('start', 1, x, y);
  }

  private pinchMove(scale: number, x: number, y: number): void {
    const p = this.pz;
    if (!p || !this.h.opts().pinch) return;
    const fit = this.h.fitZoom();
    const z = Math.min(Math.max(p.z0 * scale, fit * 0.85), fit * this.h.opts().maxZoom);
    p.pending = { z, x, y };
    this.h.pinchEvent('change', z / p.z0, x, y);
    p.raf ||= requestAnimationFrame(() => {
      p.raf = 0;
      this.flush();
    });
  }

  private flush(): void {
    const p = this.pz;
    if (!p?.pending) return;
    const { z, x, y } = p.pending;
    p.pending = undefined;
    this.h.zoomTo(z, { x, y }, p.last);
    p.last = { x, y };
  }

  private pinchEnd(): void {
    const p = this.pz;
    if (!p) return;
    cancelAnimationFrame(p.raf);
    this.flush();
    this.pz = null;
    this.h.pinchEvent('end', this.h.zoom() / p.z0, p.last.x, p.last.y);
    if (this.h.zoom() <= this.h.fitZoom() * 1.04) this.h.restoreFit();
    this.refresh();
  }

  /** Double-tap: back to fit when zoomed, else `doubleTapScale` x fit around the point. */
  toggleZoom(x: number, y: number): void {
    const fit = this.h.fitZoom();
    const z0 = this.h.zoom();
    const zoomedIn = z0 > fit * 1.04;
    const goal = zoomedIn ? fit : Math.min(fit * this.h.opts().doubleTapScale, fit * this.h.opts().maxZoom);
    const last = { x, y };
    const t = tween(z0, goal, reducedMotion() ? 0 : 200, (z) => {
      this.h.zoomTo(z, { x, y }, last);
    });
    void t.done.then(() => {
      if (zoomedIn) this.h.restoreFit();
      this.refresh();
    });
  }
}
