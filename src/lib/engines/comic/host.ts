import type { EngineEventMap, Fit, Presentation, ReadingDirection, RelocatedEvent, Spread, TouchOptions } from '../types';
import type { Painter, TintState } from './painter';
import type { Size } from './layout';

/** What a view needs from the engine (the engine is the only implementer). */
export interface ViewHost {
  count: number;
  readonly painter: Painter;
  settings(): { rotation: 0 | 90 | 180 | 270; fit: Fit; zoom: number; spread: Spread; direction: ReadingDirection; gap: number; tint: TintState };
  dims(page: number): Size | undefined;
  /** Sync cache hit (touches LRU recency), else undefined. */
  cached(page: number): ImageBitmap | undefined;
  /** Decode (or fetch from cache) and return live bitmaps in the order asked. Never rejects: failed pages get a placeholder. */
  bitmaps(pages: number[]): Promise<ImageBitmap[]>;
  /** Warm the cache for pages around the reading position. */
  preload(pages: number[]): void;
  reduceMotion(): boolean;
  relocated(page: number, y: number, reason: RelocatedEvent['reason']): void;
  presentation(p: Partial<Presentation>): void;
  /** A click/tap. `hold` (touch only) postpones the `tap` event while a double-tap may follow. */
  pointer(ev: EngineEventMap['pointer'], kind: 'touch' | 'pen' | 'mouse', hold?: (fire: () => void) => void): void;
  touchOptions(): TouchOptions;
  /** The fit mode the reader is in when not zoomed by hand (what pinching back to 1x returns to). */
  fitMode(): Fit;
  restoreFit(): void;
  /** Report a pinch (the engine emits `pinch`, `handled: true`). */
  pinchEvent(phase: 'start' | 'change' | 'end', scale: number, x: number, y: number): void;
  layoutChanged(): void;
  /** A page box (`.q-pg`, holding the canvas) was created: the engine adds the OCR and decoration layers. */
  mounted(page: number, box: HTMLElement): void;
}

export interface PageView {
  /** Current first visible page. */
  readonly page: number;
  goTo(page: number, y: number, reason: RelocatedEvent['reason']): Promise<void>;
  next(): Promise<boolean>;
  prev(): Promise<boolean>;
  scrollBy(dy: number): void;
  /** Re-measure and redraw after a resize or a fit/zoom change. */
  relayout(): void;
  /** Redraw pixels (tint or theme changed). */
  repaint(): void;
  /** A page's real size became known. */
  onDims(page: number): void;
  /** Zoom by `factor` around a viewport point. */
  zoomAt(factor: number, clientX: number, clientY: number): void;
  /** The element that scrolls (for drag-pan). */
  scroller(): HTMLElement | null;
  /** Touch zoom: scale of the fit mode (the 1x of the pinch range), current scale, and whether zoomed past fit. */
  fitScale?(): number;
  currentScale?(): number;
  zoomed?(): boolean;
  /** Pinch: `scale` is relative to the start of the gesture. `pinchEnd` returns true when the view is back at fit. */
  pinchStart?(x: number, y: number): void;
  pinchMove?(scale: number, x: number, y: number, maxRel: number): void;
  pinchEnd?(): boolean;
  /** Paged views only: swipe to turn and pan when zoomed. */
  swipeMove?(dx: number): void;
  swipeEnd?(dx: number, vx: number, o: { turnDistance: number; turnVelocity: number; turnMs: number }): void;
  cancelSwipe?(): void;
  canPan?(axis: 'x' | 'y', dir: number): boolean;
  panBy?(dx: number, dy: number): boolean;
  stats(): Record<string, number>;
  dispose(): void;
}
