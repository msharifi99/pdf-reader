/** Single / double page view: one `.q-view` per shown spread, cross-faded on a page turn. */
import { buildSpreads, spreadAt } from './pairing';
import { MAX_SCALE, MIN_SCALE, clamp, layoutSpread, type SpreadLayout } from './layout';
import type { PageView, ViewHost } from './host';
import type { RelocatedEvent } from '../types';
import { reducedMotion, swipeVerdict, tween } from '../touch';

interface Shown {
  el: HTMLElement;
  spread: HTMLElement;
  /** Logical page numbers, reading order. */
  pages: number[];
  canvases: HTMLCanvasElement[];
  boxes: HTMLElement[];
  rtl: boolean;
  layout: SpreadLayout | null;
}

export class PagedView implements PageView {
  page = 0;
  private cur: Shown | null = null;
  private token = 0;
  private dead = false;
  private sw: { cur: Shown; nb: Shown | null; pages: number[] | null; sign: 1 | -1; dx: number; anim?: { cancel: () => void } } | null = null;

  constructor(
    private readonly host: ViewHost,
    private readonly root: HTMLElement,
  ) {}

  private isDouble(): boolean {
    const s = this.host.settings().spread;
    return s === 'double' || (s === 'auto' && this.root.clientWidth >= this.root.clientHeight * 1.2);
  }
  private readonly isWide = (i: number): boolean => {
    const d = this.host.dims(i);
    return !!d && d.w > d.h;
  };
  private spreads(): number[][] {
    return buildSpreads(this.host.count, this.isWide, this.isDouble());
  }
  private known(i: number): boolean {
    return i >= this.host.count || !!this.host.dims(i);
  }

  async goTo(page: number, _y: number, reason: RelocatedEvent['reason']): Promise<void> {
    page = clamp(Math.round(page), 0, this.host.count - 1);
    const near = [page - 1, page, page + 1].filter((p) => p >= 0 && p < this.host.count && !this.host.dims(p));
    if (near.length) await this.host.bitmaps(near);
    if (this.dead) return;
    const pages = this.spreads().find((s) => s.includes(page)) ?? [page];
    await this.showPages(pages, reason, 0);
  }

  async next(): Promise<boolean> {
    const cur = this.cur;
    if (!cur) return false;
    const start = Math.max(...cur.pages) + 1;
    if (start >= this.host.count) return false;
    if (!this.known(start) || !this.known(start + 1)) await this.host.bitmaps([start, start + 1].filter((p) => p < this.host.count));
    if (this.dead) return false;
    if (await this.slide(1)) return true;
    await this.showPages(spreadAt(start, this.host.count, this.isWide, this.isDouble()), 'page-turn', 1);
    return true;
  }

  async prev(): Promise<boolean> {
    const cur = this.cur;
    if (!cur) return false;
    const end = Math.min(...cur.pages) - 1;
    if (end < 0) return false;
    const need = [end - 1, end].filter((p) => p >= 0 && !this.known(p));
    if (need.length) await this.host.bitmaps(need);
    if (this.dead) return false;
    if (await this.slide(-1)) return true;
    await this.showPages(this.spreads().find((s) => s.includes(end)) ?? [end], 'page-turn', -1);
    return true;
  }

  /** Pinch / double-tap zoom: the spread is scaled with a CSS transform while the fingers move, then laid out once. */
  private pz: { rect: DOMRect; s: number; x0: number; y0: number; lx: number; ly: number; fit: number } | null = null;

  /** Scale at which the current fit mode shows the current spread (the 1x of the pinch range). */
  fitScale(): number {
    const cur = this.cur;
    if (!cur) return 1;
    const sizes = cur.pages.map((p) => this.host.dims(p) ?? { w: 800, h: 1200 });
    return layoutSpread(sizes, this.root.clientWidth, this.root.clientHeight, this.host.fitMode(), 1).scale;
  }

  pinchStart(x: number, y: number): void {
    const cur = this.cur;
    if (!cur?.layout) return;
    this.cancelSwipe();
    this.pz = { rect: cur.spread.getBoundingClientRect(), s: 1, x0: x, y0: y, lx: x, ly: y, fit: this.fitScale() };
    cur.spread.style.transformOrigin = '0 0';
    cur.spread.style.willChange = 'transform';
  }

  /** `scale`: finger spread relative to the start; clamped to 0.85x fit .. `maxRel` x fit. */
  pinchMove(scale: number, x: number, y: number, maxRel: number): void {
    const cur = this.cur;
    const p = this.pz;
    if (!cur?.layout || !p) return;
    const z0 = cur.layout.scale;
    const s = clamp(scale, (p.fit * 0.85) / z0, (p.fit * maxRel) / z0);
    p.s = s;
    p.lx = x;
    p.ly = y;
    // the content point under the fingers at the start follows their midpoint
    const tx = x - (p.x0 - p.rect.left) * s - p.rect.left;
    const ty = y - (p.y0 - p.rect.top) * s - p.rect.top;
    cur.spread.style.transform = `translate(${tx}px, ${ty}px) scale(${s})`;
  }

  /** Lay out once at the final zoom, then scroll so the content point lands where the fingers left it. True if back at fit. */
  pinchEnd(): boolean {
    const cur = this.cur;
    const p = this.pz;
    this.pz = null;
    if (!cur?.layout || !p) return false;
    cur.spread.style.transform = cur.spread.style.transformOrigin = cur.spread.style.willChange = '';
    if (Math.abs(p.s - 1) > 1e-3) this.zoomAt(p.s, p.x0, p.y0);
    cur.el.scrollLeft += p.x0 - p.lx;
    cur.el.scrollTop += p.y0 - p.ly;
    return (cur.layout?.scale ?? 1) <= p.fit * 1.04;
  }

  currentScale(): number {
    return this.cur?.layout?.scale ?? 1;
  }

  zoomed(): boolean {
    const cur = this.cur;
    return !!cur?.layout && cur.layout.scale > this.fitScale() * 1.04;
  }

  // ---- swipe to turn -------------------------------------------------------------------------

  /** Can the zoomed spread still be panned this way (`dir`: finger direction)? */
  canPan(axis: 'x' | 'y', dir: number): boolean {
    const el = this.cur?.el;
    if (!el) return false;
    const max = axis === 'x' ? el.scrollWidth - el.clientWidth : el.scrollHeight - el.clientHeight;
    const at = axis === 'x' ? el.scrollLeft : el.scrollTop;
    if (max < 4) return false;
    return dir > 0 ? at > 1 : at < max - 1;
  }

  panBy(dx: number, dy: number): boolean {
    const el = this.cur?.el;
    if (!el) return false;
    const l = el.scrollLeft;
    const t = el.scrollTop;
    el.scrollLeft -= dx;
    el.scrollTop -= dy;
    return el.scrollLeft !== l || el.scrollTop !== t;
  }

  /** Spread shown after turning `dir` (+1 next, -1 previous in reading order), or null at the ends / while sizes are unknown. */
  private neighbour(dir: 1 | -1): number[] | null {
    const cur = this.cur;
    if (!cur) return null;
    if (dir > 0) {
      const start = Math.max(...cur.pages) + 1;
      if (start >= this.host.count || !this.known(start) || !this.known(start + 1)) return null;
      return spreadAt(start, this.host.count, this.isWide, this.isDouble());
    }
    const end = Math.min(...cur.pages) - 1;
    if (end < 0 || !this.known(end) || (end > 0 && !this.known(end - 1))) return null;
    return this.spreads().find((s) => s.includes(end)) ?? [end];
  }

  private place(sw: NonNullable<PagedView['sw']>, dx: number): void {
    const W = this.root.clientWidth;
    sw.cur.el.style.transform = `translateX(${dx}px)`;
    if (sw.nb) sw.nb.el.style.transform = `translateX(${dx + sw.sign * W}px)`;
  }

  /** The page follows the finger. `dx`: finger travel since the touch began (negative = left). */
  swipeMove(dx: number): void {
    const cur = this.cur;
    if (!cur) return;
    const rtl = this.host.settings().direction === 'rtl';
    // finger moving left reveals the page on the right: the next one in LTR, the previous in RTL
    const sign: 1 | -1 = dx < 0 ? 1 : -1;
    const dir: 1 | -1 = rtl ? ((-sign) as 1 | -1) : sign;
    let sw = this.sw;
    if (!sw || sw.sign !== sign) {
      sw?.nb?.el.remove();
      const pages = this.neighbour(dir);
      const nb = pages ? this.build(pages) : null;
      sw = this.sw = { cur, nb, pages, sign, dx: 0 };
      cur.el.style.willChange = 'transform';
      if (nb) nb.el.style.willChange = 'transform';
    }
    sw.dx = sw.nb ? dx : dx * 0.3; // rubber band at the ends
    this.place(sw, sw.dx);
  }

  swipeEnd(dx: number, vx: number, o: { turnDistance: number; turnVelocity: number; turnMs: number }): void {
    const sw = this.sw;
    if (!sw) return;
    const W = this.root.clientWidth;
    const v = swipeVerdict(dx, vx, W, o);
    const turn = v !== 0 && sw.nb !== null && (v < 0 ? 1 : -1) === sw.sign;
    const end = turn ? -sw.sign * W : 0;
    const ms = reducedMotion() ? 0 : Math.min(o.turnMs, Math.max(120, Math.abs(end - sw.dx) / Math.max(0.6, Math.abs(vx))));
    const t = tween(sw.dx, end, ms, (x) => this.place(sw, x));
    sw.anim = t;
    void t.done.then(() => this.finishSwipe(sw, turn));
  }

  /** True when the turn was committed (false: cancelled meanwhile, or a spring back). */
  private finishSwipe(sw: NonNullable<PagedView['sw']>, turn: boolean): boolean {
    if (this.sw !== sw || this.dead) return false;
    this.sw = null;
    sw.cur.el.style.transform = sw.cur.el.style.willChange = '';
    if (!turn || !sw.nb || !sw.pages) {
      sw.nb?.el.remove();
      return false;
    }
    sw.nb.el.style.transform = sw.nb.el.style.willChange = '';
    this.token++;
    sw.cur.el.remove();
    this.cur = sw.nb;
    this.page = Math.min(...sw.pages);
    this.host.relocated(this.page, 0, 'page-turn');
    this.preload();
    return true;
  }

  /** Drop a swipe in progress without turning (the layout is about to change). */
  cancelSwipe(): void {
    const sw = this.sw;
    if (!sw) return;
    sw.anim?.cancel();
    this.sw = null;
    sw.cur.el.style.transform = sw.cur.el.style.willChange = '';
    sw.nb?.el.remove();
  }

  get swiping(): boolean {
    return !!this.sw;
  }

  /** Animated next()/prev() (turnAnimation 'slide'). False when not applicable: the caller turns on its own. */
  private async slide(dir: 1 | -1): Promise<boolean> {
    const o = this.host.touchOptions();
    const cur = this.cur;
    const pages = this.neighbour(dir);
    if (o.turnAnimation !== 'slide' || reducedMotion() || !cur || !pages || this.sw) return false;
    const rtl = this.host.settings().direction === 'rtl';
    const sign: 1 | -1 = rtl ? ((-dir) as 1 | -1) : dir;
    const sw: NonNullable<PagedView['sw']> = (this.sw = { cur, nb: this.build(pages), pages, sign, dx: 0 });
    cur.el.style.willChange = 'transform';
    sw.nb!.el.style.willChange = 'transform';
    this.place(sw, 0);
    const t = tween(0, -sign * this.root.clientWidth, o.turnMs, (x) => this.place(sw, x));
    sw.anim = t;
    await t.done;
    return this.finishSwipe(sw, true);
  }

  scrollBy(dy: number): void {
    if (this.cur) this.cur.el.scrollTop += dy;
  }

  scroller(): HTMLElement | null {
    return this.cur?.el ?? null;
  }

  onDims(): void {}

  relayout(): void {
    this.cancelSwipe();
    const cur = this.cur;
    if (!cur) return;
    // Spread mode, viewport shape or direction may change which pages share the screen.
    const want = this.spreads().find((s) => s.includes(this.page)) ?? cur.pages;
    const rtl = this.host.settings().direction === 'rtl';
    if (want.join() !== cur.pages.join() || rtl !== cur.rtl) void this.showPages(want, 'presentation', 0);
    else this.fit(cur, true);
  }

  repaint(): void {
    if (this.cur) this.fit(this.cur, true);
  }

  zoomAt(factor: number, cx: number, cy: number): void {
    const cur = this.cur;
    if (!cur?.layout) return;
    const next = clamp(cur.layout.scale * factor, MIN_SCALE, MAX_SCALE);
    if (next === cur.layout.scale) return;
    const r = cur.spread.getBoundingClientRect();
    const fx = (cx - r.left) / r.width;
    const fy = (cy - r.top) / r.height;
    this.host.presentation({ fit: 'custom', zoom: next });
    this.fit(cur, true);
    const r2 = cur.spread.getBoundingClientRect();
    cur.el.scrollLeft += r2.left + fx * r2.width - cx;
    cur.el.scrollTop += r2.top + fy * r2.height - cy;
  }

  stats(): Record<string, number> {
    return { views: this.root.querySelectorAll('.q-view').length, spreads: this.spreads().length };
  }

  dispose(): void {
    this.cancelSwipe();
    this.dead = true;
    this.token++;
    this.root.querySelectorAll('.q-view').forEach((e) => e.remove());
    this.cur = null;
  }

  // -------------------------------------------------------------------------------------------

  private async showPages(pages: number[], reason: RelocatedEvent['reason'], dir: -1 | 0 | 1): Promise<void> {
    this.cancelSwipe();
    const t = ++this.token;
    let bms = pages.map((p) => this.host.cached(p));
    if (bms.some((b) => !b)) {
      const got = await this.host.bitmaps(pages);
      if (t !== this.token || this.dead) return;
      bms = got;
    }
    this.mount(pages, dir);
    this.page = Math.min(...pages);
    this.host.relocated(this.page, 0, reason);
    this.preload();
  }

  private preload(): void {
    const cur = this.cur;
    if (!cur) return;
    const hi = Math.max(...cur.pages);
    const lo = Math.min(...cur.pages);
    const want = [hi + 1, hi + 2, hi + 3, lo - 1].filter((p) => p >= 0 && p < this.host.count);
    this.host.preload(want);
  }

  /** Create and attach the DOM for a spread; `fit` paints it from cached bitmaps or as soon as they decode. */
  private build(pages: number[]): Shown {
    const rtl = this.host.settings().direction === 'rtl';
    const el = document.createElement('div');
    el.className = 'q-view';
    el.style.cssText = 'position:absolute;inset:0;overflow:auto;display:flex;scrollbar-width:none;touch-action:none;';
    const spread = document.createElement('div');
    spread.className = 'q-spread';
    // margin:auto centres small content and still lets large content scroll from its edge.
    spread.style.cssText = `flex:none;margin:auto;display:flex;flex-direction:${rtl ? 'row-reverse' : 'row'};`;
    const canvases = pages.map((p) => {
      const c = document.createElement('canvas');
      c.className = 'q-page';
      c.dataset.page = String(p);
      c.setAttribute('role', 'img');
      c.setAttribute('aria-label', `Page ${p + 1} of ${this.host.count}`);
      c.style.cssText = 'display:block;';
      return c;
    });
    const boxes = canvases.map((c) => {
      const b = document.createElement('div');
      b.className = 'q-pg';
      b.dataset.page = c.dataset.page;
      b.style.cssText = 'position:relative;flex:none;container-type:size;';
      b.append(c);
      spread.append(b);
      return b;
    });
    el.append(spread);
    const shown: Shown = { el, spread, pages, canvases, boxes, rtl, layout: null };
    this.root.append(el);
    this.fit(shown, true);
    boxes.forEach((b, i) => this.host.mounted(pages[i]!, b));
    if (rtl) el.scrollLeft = el.scrollWidth;

    return shown;
  }

  private mount(pages: number[], dir: -1 | 0 | 1): void {
    const prev = this.cur;
    const shown = this.build(pages);
    const { el, rtl } = shown;
    this.root.querySelectorAll('.q-view').forEach((e) => e !== el && e !== prev?.el && e.remove());
    this.cur = shown;
    if (prev && prev.el.isConnected) {
      if (dir && !this.host.reduceMotion()) {
        const sign = (dir > 0 ? 1 : -1) * (rtl ? -1 : 1);
        const a = el.animate([{ opacity: 0, transform: `translateX(${sign * 14}px)` }, { opacity: 1, transform: 'none' }], { duration: 150, easing: 'ease-out' });
        const drop = () => prev.el.remove();
        a.onfinish = drop;
        a.oncancel = drop;
      } else prev.el.remove();
    }
  }

  /** Size the canvases for the current fit/zoom and (optionally) redraw them from cached bitmaps. */
  private fit(shown: Shown, paint: boolean): void {
    const s = this.host.settings();
    const sizes = shown.pages.map((p) => this.host.dims(p) ?? { w: 800, h: 1200 });
    const layout = layoutSpread(sizes, this.root.clientWidth, this.root.clientHeight, s.fit, s.zoom);
    shown.layout = layout;
    shown.spread.style.width = `${layout.width}px`;
    shown.spread.style.height = `${layout.height}px`;
    shown.el.style.cursor = layout.width > this.root.clientWidth + 1 || layout.height > this.root.clientHeight + 1 ? 'grab' : 'default';
    if (s.fit !== 'custom') this.host.presentation({ zoom: layout.scale });
    const draw = (bms: ImageBitmap[]) => {
      if (this.cur !== shown && shown.el.isConnected === false) return;
      shown.canvases.forEach((c, i) => {
        shown.boxes[i]!.style.width = `${layout.pages[i]!.w}px`;
        shown.boxes[i]!.style.height = `${layout.pages[i]!.h}px`;
        const bm = bms[i];
        if (bm && bm.width > 0) this.host.painter.paint(c, bm, layout.pages[i]!.w, layout.pages[i]!.h, s.tint, s.rotation);
        else {
          c.style.width = `${layout.pages[i]!.w}px`;
          c.style.height = `${layout.pages[i]!.h}px`;
        }
      });
    };
    if (!paint) return;
    const cached = shown.pages.map((p) => this.host.cached(p));
    if (cached.every((b) => b && b.width > 0)) draw(cached as ImageBitmap[]);
    else void this.host.bitmaps(shown.pages).then(draw, (e) => console.debug('[comic] page decode failed', e));
    this.host.layoutChanged();
  }
}
