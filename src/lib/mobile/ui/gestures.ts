/**
 * Pointer-based gesture helpers (touch, pen and mouse alike). Velocities are px/ms.
 *
 *   <div use:drag={{ axis: 'y', move: ({ dy }) => ..., end: ({ dy, vy }) => ... }}>
 *   <div use:longpress={{ onlongpress: (e) => openSheet(), ms: 450 }}>   // fires the LONG_PRESS haptic
 *   const v = new VelocityTracker(); v.add(t, x, y); v.velocity() -> { vx, vy }
 *
 * The element's `touch-action` decides what the browser keeps (scrolling) and what reaches these handlers:
 * set `touch-action: none` on handles, `pan-x pan-down` on a list at its top to take pulls only, and so on.
 */
import { haptic } from '../../platform';

export class VelocityTracker {
  #s: { t: number; x: number; y: number }[] = [];
  add(t: number, x: number, y: number): void {
    this.#s.push({ t, x, y });
    while (this.#s.length > 2 && t - this.#s[0]!.t > 100) this.#s.shift(); // the last ~100 ms
  }
  velocity(): { vx: number; vy: number } {
    const a = this.#s[0], b = this.#s[this.#s.length - 1];
    if (!a || !b || b.t - a.t < 1) return { vx: 0, vy: 0 };
    return { vx: (b.x - a.x) / (b.t - a.t), vy: (b.y - a.y) / (b.t - a.t) };
  }
  reset(): void {
    this.#s = [];
  }
}

export interface DragInfo {
  dx: number;
  dy: number;
  vx: number;
  vy: number;
  event: PointerEvent;
}
export interface DragOptions {
  /** 'x' or 'y': a drag that starts mostly along the other axis is ignored. Default 'both'. */
  axis?: 'x' | 'y' | 'both';
  /** Movement (px) before it counts as a drag; taps under it stay clicks. Default 8. */
  slop?: number;
  /** After the slop: take this drag? (false = leave it to the browser / children) */
  start?: (info: DragInfo) => boolean | void;
  move?: (info: DragInfo) => void;
  /** `cancelled`: the browser took the gesture over (pointercancel), or the drag never started. */
  end?: (info: DragInfo & { cancelled: boolean }) => void;
  /** Ignore presses that start on these (sliders inside a sheet, ...). */
  ignore?: string;
  disabled?: boolean;
}

export function drag(node: HTMLElement, opts: DragOptions) {
  let o = opts;
  let id: number | null = null;
  let x0 = 0, y0 = 0, active = false;
  const vt = new VelocityTracker();

  const info = (e: PointerEvent): DragInfo => ({ dx: e.clientX - x0, dy: e.clientY - y0, ...vt.velocity(), event: e });

  const down = (e: PointerEvent) => {
    if (o.disabled || id !== null || (e.pointerType === 'mouse' && e.button !== 0)) return;
    if (o.ignore && (e.target as Element).closest?.(o.ignore)) return;
    id = e.pointerId;
    x0 = e.clientX;
    y0 = e.clientY;
    active = false;
    vt.reset();
    vt.add(e.timeStamp, e.clientX, e.clientY);
    addEventListener('pointermove', move);
    addEventListener('pointerup', up);
    addEventListener('pointercancel', cancel);
  };
  const move = (e: PointerEvent) => {
    if (e.pointerId !== id) return;
    vt.add(e.timeStamp, e.clientX, e.clientY);
    const i = info(e);
    if (!active) {
      const ax = Math.abs(i.dx), ay = Math.abs(i.dy);
      if (Math.max(ax, ay) < (o.slop ?? 8)) return;
      if ((o.axis === 'y' && ax > ay) || (o.axis === 'x' && ay > ax) || o.start?.(i) === false) return stop();
      active = true;
      try {
        node.setPointerCapture(e.pointerId);
      } catch {
        /* already released */
      }
    }
    e.preventDefault();
    o.move?.(i);
  };
  const finish = (e: PointerEvent, cancelled: boolean) => {
    if (e.pointerId !== id) return;
    const was = active;
    stop();
    if (was) {
      // a drag is not a click on whatever is under the finger
      if (!cancelled) addEventListener('click', swallow, { capture: true, once: true });
      setTimeout(() => removeEventListener('click', swallow, { capture: true }), 0);
      o.end?.({ ...info(e), cancelled });
    }
  };
  const up = (e: PointerEvent) => finish(e, false);
  const cancel = (e: PointerEvent) => finish(e, true);
  const swallow = (e: Event) => {
    e.stopPropagation();
    e.preventDefault();
  };
  const stop = () => {
    id = null;
    active = false;
    removeEventListener('pointermove', move);
    removeEventListener('pointerup', up);
    removeEventListener('pointercancel', cancel);
  };

  node.addEventListener('pointerdown', down);
  return {
    update(next: DragOptions) {
      o = next;
    },
    destroy() {
      stop();
      node.removeEventListener('pointerdown', down);
    },
  };
}

export interface LongPressOptions {
  onlongpress: (e: PointerEvent) => void;
  /** Default 450 ms. */
  ms?: number;
  /** Fire the LONG_PRESS haptic. Default true. */
  haptic?: boolean;
}

/** Long-press (and right-click with a mouse, §3.6). The click that would follow a long-press is swallowed. */
export function longpress(node: HTMLElement, opts: LongPressOptions) {
  let o = opts;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let x0 = 0, y0 = 0, fired = false;
  const clear = () => clearTimeout(timer);
  const down = (e: PointerEvent) => {
    fired = false;
    if (e.pointerType === 'mouse') return; // mice use the context menu below
    x0 = e.clientX;
    y0 = e.clientY;
    clear();
    timer = setTimeout(() => {
      fired = true;
      if (o.haptic !== false) haptic('longPress');
      o.onlongpress(e);
    }, o.ms ?? 450);
  };
  const move = (e: PointerEvent) => {
    if (Math.hypot(e.clientX - x0, e.clientY - y0) > 10) clear();
  };
  const click = (e: MouseEvent) => {
    if (!fired) return;
    fired = false;
    e.preventDefault();
    e.stopPropagation();
  };
  const menu = (e: MouseEvent) => {
    e.preventDefault(); // Android's own long-press menu on links/images, and right-click
    clear();
    if (fired) return;
    fired = true;
    o.onlongpress(e as PointerEvent);
  };
  node.addEventListener('pointerdown', down);
  node.addEventListener('pointermove', move);
  node.addEventListener('pointerup', clear);
  node.addEventListener('pointercancel', clear);
  node.addEventListener('click', click, true);
  node.addEventListener('contextmenu', menu);
  return {
    update(next: LongPressOptions) {
      o = next;
    },
    destroy() {
      clear();
      node.removeEventListener('pointerdown', down);
      node.removeEventListener('pointermove', move);
      node.removeEventListener('pointerup', clear);
      node.removeEventListener('pointercancel', clear);
      node.removeEventListener('click', click, true);
      node.removeEventListener('contextmenu', menu);
    },
  };
}
