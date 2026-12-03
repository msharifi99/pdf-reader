/**
 * Pointer input shared by both views. Mouse: Ctrl+wheel zoom, drag-to-pan, click zones. Touch and pen: swipe to turn
 * (paged views), pan + fling when zoomed, two-finger pinch, double-tap zoom, taps (webtoon keeps the browser's native
 * momentum scrolling and only adds the pinch).
 */
import { fling, recognise, reducedMotion, trackPointerType, TapResolver, tween } from '../touch';
import type { PageView, ViewHost } from './host';

export function bindInteraction(root: HTMLElement, view: () => PageView | null, host: ViewHost): () => void {
  const ac = new AbortController();
  const { signal } = ac;
  let pendingZoom = 1;
  let zoomAt = { x: 0, y: 0 };
  let raf = 0;
  const queueZoom = (factor: number, x: number, y: number) => {
    pendingZoom *= factor;
    zoomAt = { x, y };
    raf ||= requestAnimationFrame(() => {
      raf = 0;
      const f = pendingZoom;
      pendingZoom = 1;
      view()?.zoomAt(f, zoomAt.x, zoomAt.y);
    });
  };
  const onWheel = (e: WheelEvent) => {
    if (!e.ctrlKey) return;
    e.preventDefault(); // Chromium reports trackpad pinch as ctrl+wheel
    queueZoom(Math.exp(-e.deltaY * (e.deltaMode === 1 ? 0.05 : 0.0025)), e.clientX, e.clientY);
  };

  // ---- mouse: drag to pan, click zones -------------------------------------------------------
  // `text`: a mouse press on OCR text starts a text selection, not a pan (it still counts as a click if it does not move).
  let drag: { id: number; x: number; y: number; sl: number; st: number; moved: boolean; el: HTMLElement; text: boolean } | null = null;
  const onDown = (e: PointerEvent) => {
    if (e.pointerType !== 'mouse' || (e.button !== 0 && e.button !== 1)) return;
    const el = view()?.scroller();
    if (!el) return;
    const text = !!(e.target as Element | null)?.closest?.('.q-ocr span');
    drag = { id: e.pointerId, x: e.clientX, y: e.clientY, sl: el.scrollLeft, st: el.scrollTop, moved: false, el, text };
  };
  const onMove = (e: PointerEvent) => {
    if (!drag || drag.text || e.pointerId !== drag.id) return;
    const dx = e.clientX - drag.x;
    const dy = e.clientY - drag.y;
    if (!drag.moved && Math.hypot(dx, dy) < 4) return;
    if (!drag.moved) {
      drag.moved = true;
      root.setPointerCapture(e.pointerId);
      drag.el.style.cursor = 'grabbing';
    }
    drag.el.scrollLeft = drag.sl - dx;
    drag.el.scrollTop = drag.st - dy;
  };
  const onUp = (e: PointerEvent) => {
    if (!drag || e.pointerId !== drag.id) return;
    const d = drag;
    drag = null;
    d.el.style.cursor = '';
    if (d.moved || (d.text && Math.hypot(e.clientX - d.x, e.clientY - d.y) >= 4)) return;
    const r = root.getBoundingClientRect();
    const f = (e.clientX - r.left) / Math.max(1, r.width);
    host.pointer({ x: e.clientX - r.left, y: e.clientY - r.top, zone: f < 1 / 3 ? 'left' : f > 2 / 3 ? 'right' : 'center', button: e.button }, 'mouse');
  };
  const onCancel = () => {
    if (drag) drag.el.style.cursor = '';
    drag = null;
  };

  // ---- touch and pen -------------------------------------------------------------------------
  let stopFling = () => {};
  let pinchRaf = 0;
  let pinchLast: { s: number; x: number; y: number } | null = null;
  const pinchFlush = () => {
    pinchRaf = 0;
    if (pinchLast) {
      view()?.pinchMove?.(pinchLast.s, pinchLast.x, pinchLast.y, host.touchOptions().maxZoom);
      host.pinchEvent('change', pinchLast.s, pinchLast.x, pinchLast.y);
    }
  };
  const endPinch = () => {
    cancelAnimationFrame(pinchRaf);
    pinchFlush();
    const v = view();
    host.pinchEvent('end', pinchLast?.s ?? 1, pinchLast?.x ?? 0, pinchLast?.y ?? 0);
    if (v?.pinchEnd?.()) host.restoreFit();
  };
  const toggleZoom = (x: number, y: number) => {
    const v = view();
    if (!v?.pinchStart || !v.fitScale || !v.zoomed || !v.currentScale) return;
    const o = host.touchOptions();
    const fit = v.fitScale();
    const z0 = v.currentScale();
    const goal = v.zoomed() ? fit : Math.min(fit * o.doubleTapScale, fit * o.maxZoom);
    pinchLast = null; // a stale value from the last pinch would be flushed over the tween's scale in endPinch
    v.pinchStart(x, y);
    void tween(1, goal / z0, reducedMotion() ? 0 : 200, (s) => v.pinchMove?.(s, x, y, o.maxZoom)).done.then(endPinch);
  };
  const taps = new TapResolver(() => host.touchOptions(), toggleZoom);
  const kind = trackPointerType(root, signal);

  recognise(root, {
    claim: (axis, dx, dy) => {
      const v = view();
      if (!v?.swipeMove) return null; // webtoon: native scrolling
      v.cancelSwipe?.();
      if (axis === 'x') {
        if (v.canPan?.('x', dx)) return 'pan';
        return host.touchOptions().swipe ? 'swipe' : null;
      }
      return v.canPan?.('y', dy) ? 'pan' : null;
    },
    swipeMove: (dx) => view()?.swipeMove?.(dx),
    swipeEnd: (dx, vx) => view()?.swipeEnd?.(dx, vx, host.touchOptions()),
    pan: (dx, dy) => void view()?.panBy?.(dx, dy),
    panEnd: (vx, vy) => {
      stopFling = fling(vx, vy, (dx, dy) => view()?.panBy?.(dx, dy) ?? false);
    },
    pinchStart: (x, y) => {
      stopFling();
      pinchLast = null;
      view()?.pinchStart?.(x, y);
      host.pinchEvent('start', 1, x, y);
    },
    pinchMove: (s, x, y) => {
      if (!host.touchOptions().pinch) return;
      pinchLast = { s, x, y };
      pinchRaf ||= requestAnimationFrame(pinchFlush);
    },
    pinchEnd: endPinch,
    hasSelection: () => !!window.getSelection()?.toString(),
  }, signal);
  root.addEventListener('pointerdown', () => stopFling(), { signal, capture: true });
  root.addEventListener('contextmenu', (e) => kind() !== 'mouse' && e.preventDefault(), { signal });
  // a touch/pen tap is a click that no gesture swallowed (see `recognise`)
  root.addEventListener('click', (e) => {
    const k = kind();
    if (k === 'mouse') return;
    const r = root.getBoundingClientRect();
    const f = (e.clientX - r.left) / Math.max(1, r.width);
    host.pointer({ x: e.clientX - r.left, y: e.clientY - r.top, zone: f < 1 / 3 ? 'left' : f > 2 / 3 ? 'right' : 'center', button: 0 }, k, (fire) => taps.page(k, e.clientX, e.clientY, fire, host.touchOptions().holdTap?.(f, (e.clientY - r.top) / Math.max(1, r.height)) ?? true));
  }, { signal });

  root.addEventListener('wheel', onWheel, { passive: false, signal });
  root.addEventListener('pointerdown', onDown, { signal });
  root.addEventListener('pointermove', onMove, { signal });
  root.addEventListener('pointerup', onUp, { signal });
  root.addEventListener('pointercancel', onCancel, { signal });
  return () => {
    cancelAnimationFrame(raf);
    cancelAnimationFrame(pinchRaf);
    stopFling();
    taps.cancel();
    ac.abort();
  };
}
