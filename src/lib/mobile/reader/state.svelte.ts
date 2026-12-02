/**
 * One open book on a phone or tablet: the desktop reader objects (session, find, tools, annotations) plus the mobile
 * reader's own UI state. Created by MobileReader, handed to every part of the chrome as `r`.
 */
import { platform, wide } from '../../platform';
import type { Annotator } from '../../annotations/controller.svelte';
import type { FindState } from '../../reader/find.svelte';
import type { ReaderSession } from '../../reader/session.svelte';
import type { ReadingTools } from '../../reader/tools.svelte';
import type { ReaderUi } from '../../reader/ui.svelte';
import { chapterTicks, timeLeft, formatMinutes } from '../../reader/progress';
import { whereLabel } from '../../annotations/model';
import type { Locator } from '../../engines/types';

/** Phone bottom sheets (one at a time) and tablet popovers. */
export type Sheet = 'contents' | 'text' | 'theme' | 'view' | 'search' | 'player' | null;
export type ContentsTab = 'contents' | 'pages' | 'bookmarks' | 'highlights';

export class ReaderCtx {
  /** the chrome (top bar, scrubber, tools) is showing */
  chrome = $state(false);
  sheet = $state<Sheet>(null);
  tab = $state<ContentsTab>('contents');
  /** tablet side panels: Contents on the left, Notes or Search on the right */
  left = $state(false);
  right = $state<'notes' | 'search' | null>(null);
  /** phone: the find bar docked at the bottom after picking a search result */
  findBar = $state(false);
  goTo = $state(false);
  more = $state(false);
  /** the HUD for pinch text size ("18") */
  hud = $state<string | null>(null);
  rotationLocked = $state(false);
  pill = $state<string | null>(null);
  /** a highlight's note is being edited (phone sheet / tablet popover) */
  noteFor = $state<string | null>(null);
  ctl = $state.raw<Annotator | null>(null);

  constructor(
    readonly session: ReaderSession,
    readonly find: FindState,
    readonly tools: ReadingTools,
    readonly ui: ReaderUi,
  ) {}

  get tablet(): boolean {
    return wide();
  }
  get landscape(): boolean {
    return platform.orientation === 'landscape';
  }
  get handle() {
    return this.session.handle;
  }
  get fixed(): boolean {
    return this.session.kind !== 'reflow';
  }
  get title(): string {
    return this.session.handle?.metadata.title || this.session.book.title;
  }
  get chapter(): string {
    return this.session.location?.progress.chapter?.title ?? '';
  }
  get pageCount(): number {
    return this.session.handle?.pageCount ?? 1;
  }
  get fraction(): number {
    return this.session.location?.progress.fraction ?? 0;
  }
  get percent(): number {
    return Math.round(this.fraction * 100);
  }
  /** Top-level chapter starts as 0..1 (none past 60: they would turn the track into a comb). */
  get ticks(): number[] {
    const t = chapterTicks(this.session.flat, this.pageCount);
    return t.length > 60 ? [] : t;
  }
  /** [current page 1-based, count] for fixed layouts, or the paginator's location for reflow. */
  get page(): [number, number] | null {
    const p = this.session.location?.progress;
    if (p?.page) return [p.page.index + 1, p.page.count];
    if (p?.location) return [p.location.index + 1, p.location.count];
    return null;
  }
  get pageLabel(): string {
    const p = this.session.location?.progress.page;
    if (p?.label && p.label !== String(p.index + 1)) return p.label;
    return this.page ? String(this.page[0]) : '';
  }
  get minutes(): { chapter: number | null; book: number | null } {
    const loc = this.session.location;
    const h = this.session.handle;
    if (!loc || !h) return { chapter: null, book: null };
    return timeLeft({ progress: loc.progress, locator: loc.locator, flat: this.session.flat, wordCount: h.wordCount, pageCount: h.pageCount, ...this.session.speed });
  }
  get chapterLeft(): string {
    const m = this.minutes.chapter;
    return m == null ? '' : `${formatMinutes(m)} left in chapter`;
  }
  get bookLeft(): string {
    const m = this.minutes.book;
    return m == null ? '' : `${formatMinutes(m)} left`;
  }

  /** Where "Back to …" returns, as "p. 12" (or a percent for reflow), or null with no history. */
  get backTo(): string | null {
    void this.session.historyRev;
    const to = this.session.history.back.at(-1);
    return to ? this.placeLabel(to) : null;
  }
  get forwardTo(): string | null {
    void this.session.historyRev;
    const to = this.session.history.forward.at(-1);
    return to ? this.placeLabel(to) : null;
  }
  placeLabel(l: Locator): string {
    if (l.kind === 'fixed') return whereLabel(l, this.session.handle?.pageLabels);
    return `${Math.round(l.fraction * 100)}%`;
  }

  /** Close every transient layer of the chrome (sheets, menus). Panels and the find bar stay. */
  closeSheets(): void {
    this.sheet = null;
    this.more = false;
  }
}
