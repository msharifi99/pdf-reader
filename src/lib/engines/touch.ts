/**
 * Touch gestures shared by the engines: one-finger swipe / pan, two-finger pinch, tap and double-tap resolution, fling
 * inertia. Built on Pointer Events (Chrome 124 WebView safe) and only ever reacts to `touch` and `pen` pointers, so mouse,
 * wheel and keyboard paths on desktop are untouched. The element's CSS `touch-action` decides what the browser keeps for
 * itself (native momentum scroll); this module handles what is left (`none` or `pan-x pan-y` still deliver pinch).
 */
import type { TouchOptions } from './types';

export const reducedMotion = (): boolean => typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;

/** Finger travel before a drag is recognised, CSS px. */
const SLOP = 8;
const clamp = (v: number, a: number, b: number) => Math.min(b, Math.max(a, v));

export interface GestureSink {
  /** Which gesture a one-finger drag past the slop becomes (axis is the dominant one). `null`: leave it alone. */
  claim(axis: 'x' | 'y', dx: number, dy: number): 'swipe' | 'pan' | null;
  /** dx: distance from where the finger went down. */
  swipeMove?(dx: number): void;
  /** vx in px/ms (positive = right). `cancelled`: the browser took the pointer away. */
  swipeEnd?(dx: number, vx: number, cancelled: boolean): void;
  /** Incremental finger movement (the content should follow it). */
  pan?(dx: number, dy: number): void;
  panEnd?(vx: number, vy: number): void;
  /** Two fingers down. `x`/`y`: midpoint in client px. */
  pinchStart?(x: number, y: number): void;
  /** `scale`: finger distance / distance at start. `x`/`y`: current midpoint. */
  pinchMove?(scale: number, x: number, y: number): void;
  pinchEnd?(): void;
  /** Swallow the click that follows a gesture, or one that only dismissed a selection. */
  hasSelection?(): boolean;
}

type P = { x: number; y: number };

/** Attach the recogniser (detach by aborting `signal`). `touch-action` on `el` is the caller's job. */
export function recognise(el: HTMLElement, sink: GestureSink, signal?: AbortSignal): void {
  const ptr = new Map<number, P>();
  let drag: { id: number; x0: number; y0: number; lx: number; ly: number; mode: 'swipe' | 'pan' | null; s: { t: number; x: number; y: number }[] } | null = null;
  let pinch: { d0: number; on: boolean } | null = null;
  let quietUntil = 0;
  let selAtDown = false;
  let downAt = 0;

  const isFinger = (e: PointerEvent) => e.pointerType === 'touch' || e.pointerType === 'pen';
  const mid = (): P & { d: number } => {
    const [a, b] = [...ptr.values()];
    return { x: (a!.x + b!.x) / 2, y: (a!.y + b!.y) / 2, d: Math.hypot(a!.x - b!.x, a!.y - b!.y) };
  };
  const velocity = (): P => {
    const s = drag?.s ?? [];
    const last = s[s.length - 1];
    if (!last || performance.now() - last.t > 120) return { x: 0, y: 0 };
    const first = s.find((q) => last.t - q.t <= 100) ?? s[0]!;
    const dt = Math.max(1, last.t - first.t);
    return { x: (last.x - first.x) / dt, y: (last.y - first.y) / dt };
  };
  const endDrag = (cancelled: boolean) => {
    const d = drag;
    drag = null;
    if (!d?.mode) return;
    quietUntil = performance.now() + 150;
    const v = velocity();
    if (d.mode === 'swipe') sink.swipeEnd?.(d.lx - d.x0, v.x, cancelled);
    else sink.panEnd?.(v.x, v.y);
  };

  const down = (e: PointerEvent) => {
    if (!isFinger(e)) return;
    if (ptr.size === 0) {
      selAtDown = !!sink.hasSelection?.();
      downAt = performance.now();
    }
    ptr.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (ptr.size === 1) {
      drag = { id: e.pointerId, x0: e.clientX, y0: e.clientY, lx: e.clientX, ly: e.clientY, mode: null, s: [] };
    } else if (ptr.size === 2) {
      // a second finger turns a swipe in progress into nothing: settle it where it is
      if (drag?.mode) endDrag(true);
      drag = null;
      pinch = { d0: Math.max(1, mid().d), on: false };
      quietUntil = performance.now() + 150;
    }
  };

  const move = (e: PointerEvent) => {
    const p = ptr.get(e.pointerId);
    if (!p) return;
    p.x = e.clientX;
    p.y = e.clientY;
    if (pinch && ptr.size === 2) {
      const m = mid();
      if (!pinch.on) {
        pinch.on = true;
        sink.pinchStart?.(m.x, m.y);
      }
      sink.pinchMove?.(m.d / pinch.d0, m.x, m.y);
      e.preventDefault?.();
      return;
    }
    const d = drag;
    if (!d || d.id !== e.pointerId) return;
    const now = performance.now();
    const dx = e.clientX - d.x0;
    const dy = e.clientY - d.y0;
    if (!d.mode) {
      if (Math.hypot(dx, dy) < SLOP) return;
      const axis = Math.abs(dx) >= Math.abs(dy) ? 'x' : 'y';
      const mode = sink.claim(axis, dx, dy);
      if (!mode) {
        drag = null;
        return;
      }
      d.mode = mode;
      d.lx = d.x0;
      d.ly = d.y0;
      try {
        el.setPointerCapture(e.pointerId);
      } catch {
        /* pointer already gone */
      }
    }
    d.s.push({ t: now, x: e.clientX, y: e.clientY });
    if (d.s.length > 12) d.s.shift();
    if (d.mode === 'swipe') {
      d.lx = e.clientX;
      sink.swipeMove?.(dx);
    } else {
      sink.pan?.(e.clientX - d.lx, e.clientY - d.ly);
      d.lx = e.clientX;
      d.ly = e.clientY;
    }
  };

  const up = (e: PointerEvent, cancelled = false) => {
    if (!ptr.delete(e.pointerId)) return;
    if (pinch) {
      if (ptr.size < 2) {
        if (pinch.on) sink.pinchEnd?.();
        pinch = null;
        quietUntil = performance.now() + 150;
        // the finger left behind must not start a drag/tap of its own
        drag = null;
      }
      return;
    }
    if (drag && drag.id === e.pointerId) endDrag(cancelled);
  };

  let lastType = 'mouse';
  const click = (e: MouseEvent) => {
    if (lastType === 'mouse') return;
    // a press held past the long-press timeout started a selection or a menu, it is not a tap
    if (performance.now() < quietUntil || selAtDown || performance.now() - downAt > 500) {
      selAtDown = false;
      e.stopImmediatePropagation();
      e.preventDefault();
    }
  };

  const o = { signal } as AddEventListenerOptions;
  // capture + registered first: later handlers on `el` never see a click that ended a gesture
  el.addEventListener('pointerdown', (e) => (lastType = e.pointerType), { signal, capture: true });
  el.addEventListener('click', click, { signal, capture: true });
  el.addEventListener('pointerdown', down, o);
  el.addEventListener('pointermove', move, { signal, passive: false });
  el.addEventListener('pointerup', (e) => up(e), o);
  el.addEventListener('pointercancel', (e) => up(e, true), o);
}

/** The pointer type of the last press on `el`, for engines that emit `tap` from `click`. */
export function trackPointerType(el: HTMLElement, signal?: AbortSignal): () => 'touch' | 'pen' | 'mouse' {
  let t: 'touch' | 'pen' | 'mouse' = 'mouse';
  el.addEventListener('pointerdown', (e) => (t = e.pointerType === 'touch' ? 'touch' : e.pointerType === 'pen' ? 'pen' : 'mouse'), { capture: true, signal });
  return () => t;
}

/**
 * Holds a page tap back while a second tap might follow (double-tap zoom). Mouse and pen clicks and disabled
 * double-tap pass straight through.
 */
export class TapResolver {
  private timer = 0;
  private first: P | null = null;

  constructor(
    private readonly opts: () => Pick<TouchOptions, 'doubleTapZoom' | 'doubleTapDelay'>,
    private readonly onDouble: (clientX: number, clientY: number) => void,
  ) {}

  /** `fire` emits the tap. Returns true if the tap was consumed as a double-tap. */
  page(pointer: 'touch' | 'pen' | 'mouse', cx: number, cy: number, fire: () => void, hold = true): boolean {
    const o = this.opts();
    // a tap the host says can never be half of a double-tap fires at once (unless one is already pending)
    if (pointer === 'mouse' || !o.doubleTapZoom || (!hold && !this.timer)) {
      fire();
      return false;
    }
    if (this.timer && this.first && Math.hypot(cx - this.first.x, cy - this.first.y) < 48) {
      clearTimeout(this.timer);
      this.timer = 0;
      this.first = null;
      this.onDouble(cx, cy);
      return true;
    }
    clearTimeout(this.timer);
    this.first = { x: cx, y: cy };
    this.timer = window.setTimeout(() => {
      this.timer = 0;
      this.first = null;
      fire();
    }, o.doubleTapDelay);
    return false;
  }

  cancel(): void {
    clearTimeout(this.timer);
    this.timer = 0;
    this.first = null;
  }
}

/** Inertial scrolling after a pan release. `step(dx,dy)` moves the content and returns false when it hit an edge. Returns cancel. */
export function fling(vx: number, vy: number, step: (dx: number, dy: number) => boolean): () => void {
  let raf = 0;
  let last = 0;
  let x = vx;
  let y = vy;
  // px/ms, decaying with a 325 ms time constant (about Android's scroller feel)
  const tick = (t: number) => {
    const dt = last ? Math.min(48, t - last) : 16;
    last = t;
    const k = Math.exp(-dt / 325);
    x *= k;
    y *= k;
    if (Math.hypot(x, y) < 0.03) return;
    // the finger moved the content by +v, scrolling is the opposite sign: callers pass finger deltas
    if (step(x * dt, y * dt) === false) return;
    raf = requestAnimationFrame(tick);
  };
  if (Math.hypot(vx, vy) >= 0.1) raf = requestAnimationFrame(tick);
  return () => cancelAnimationFrame(raf);
}

/** Tween `render(value)` from `a` to `b` with ease-out; resolves when done or cancelled. `ms` 0 jumps. */
export function tween(a: number, b: number, ms: number, render: (v: number) => void): { done: Promise<void>; cancel: () => void } {
  let raf = 0;
  let stop: () => void = () => {};
  const done = new Promise<void>((res) => {
    stop = res;
    if (ms <= 0 || a === b) {
      render(b);
      return res();
    }
    const t0 = performance.now();
    const step = (t: number) => {
      const f = clamp((t - t0) / ms, 0, 1);
      render(a + (b - a) * (1 - (1 - f) * (1 - f)));
      if (f < 1) raf = requestAnimationFrame(step);
      else res();
    };
    raf = requestAnimationFrame(step);
  });
  return {
    done,
    cancel: () => {
      cancelAnimationFrame(raf);
      stop();
    },
  };
}

/**
 * Decide a swipe release: turn when dragged past `distance` of `width` or flung faster than `velocity` px/ms in the
 * same direction. Returns -1 (finger moved left), 1 (right) or 0 (spring back).
 */
export function swipeVerdict(dx: number, vx: number, width: number, o: Pick<TouchOptions, 'turnDistance' | 'turnVelocity'>): -1 | 0 | 1 {
  const dir = dx === 0 ? Math.sign(vx) : Math.sign(dx);
  if (!dir) return 0;
  const flung = Math.abs(vx) >= o.turnVelocity && Math.sign(vx) === dir;
  const far = Math.abs(dx) >= width * o.turnDistance;
  // a fling back against the drag cancels it
  if (Math.abs(vx) >= o.turnVelocity && Math.sign(vx) !== dir) return 0;
  return flung || far ? (dir as 1 | -1) : 0;
}
