<script lang="ts" module>
  export type Detent = 'auto' | 'half' | 'full';
</script>

<script lang="ts">
  // Bottom sheet (DESIGN.md §4): detents, drag and fling, nested scroll hand-over, scrim, Back, focus trap.
  import { tick, untrack, type Snippet } from 'svelte';
  import { back, holdSheetBars, platform } from '../../platform';
  import { contextStack } from '../../commands';
  import { reducedMotion } from '../../design/motion';
  import { drag } from './gestures';

  interface Props {
    open?: boolean;
    /** Visible title (sheet header) and accessible name. */
    title?: string;
    /** Accessible name when there is no visible title. */
    label?: string;
    /** Allowed resting heights, any of auto (content, max 90 %), half, full. Default ['auto']. */
    detents?: Detent[];
    /** The current detent (bindable); opens at the first of `detents` unless set. */
    detent?: Detent;
    /** 'light' = 18 % (lookup, footnotes: the passage stays readable). */
    scrim?: 'normal' | 'light' | 'none';
    /** Replaces the title row (tabs, a search field...). */
    header?: Snippet;
    /** Trailing actions in the title row ("Reset"). */
    actions?: Snippet;
    /** Pinned under the scrolling body (primary buttons). */
    footer?: Snippet;
    children: Snippet;
    onclose?: () => void;
    testid?: string;
  }
  let {
    open = $bindable(false),
    title,
    label,
    detents = ['auto'],
    detent = $bindable(),
    scrim = 'normal',
    header,
    actions,
    footer,
    children,
    onclose,
    testid = 'bottom-sheet',
  }: Props = $props();

  let shown = $state(false);
  let closing = false;
  let layer: HTMLElement | undefined = $state();
  let sheet: HTMLElement | undefined = $state();
  let body: HTMLElement | undefined = $state();
  let content: HTMLElement | undefined = $state();

  let H = $state(800); // layer height
  let autoH = $state(0); // natural height of the sheet
  let y = $state(0); // translateY of the sheet, 0 = its tallest detent fully up
  let dur = $state(0);
  let ease = $state('var(--ease-sheet)');
  let dragging = $state(false);
  let scrolledTop = $state(true);

  const visible = (d: Detent) =>
    d === 'full' ? H - platform.insets.top - 8 : d === 'half' ? Math.round(H * 0.5) : Math.min(autoH || H * 0.5, H * 0.9);
  const sheetH = $derived(Math.max(...detents.map(visible)));
  const at = (d: Detent) => sheetH - visible(d);
  const top = $derived(detents.reduce((a, d) => (visible(d) > visible(a) ? d : a), detents[0]!));
  const atTop = $derived(!dragging && detent === top);
  const smallest = $derived(Math.max(...detents.map(at)));
  const scrimOpacity = $derived(Math.max(0, Math.min(1, (sheetH - y) / Math.max(1, sheetH - smallest))));
  const touchAction = $derived(atTop ? (scrolledTop ? 'pan-x pan-down' : 'pan-x pan-y') : 'none');

  let unBack: (() => void) | null = null;
  let unBars: (() => void) | null = null;
  let popCtx: (() => void) | null = null;
  let restoreFocus: HTMLElement | null = null;

  $effect(() => {
    if (open && !shown) void show();
    else if (!open && shown && !closing) close();
  });
  $effect(() => () => cleanup()); // unmounted while open

  function measure() {
    if (!layer || !sheet || !body || !content) return;
    H = layer.clientHeight;
    autoH = sheet.offsetHeight - body.clientHeight + content.offsetHeight;
  }

  async function show() {
    shown = true;
    closing = false;
    detent = detent && detents.includes(detent) ? detent : detents[0];
    restoreFocus = document.activeElement as HTMLElement | null;
    unBack = back.push(`sheet:${title ?? label ?? testid}`, () => close(), { gesture: predictive });
    unBars = holdSheetBars(); // the navigation bar takes the sheet's surface
    popCtx = contextStack.push('dialog');
    await tick();
    measure();
    dur = 0;
    y = sheetH; // off screen, then slide up
    sheet?.getBoundingClientRect(); // flush, so the transition runs from here
    move(at(detent!), reducedMotion() ? 0 : 280, 'var(--ease-sheet)');
    sheet?.focus({ preventScroll: true });
    placed = true;
  }

  // `detent` set from outside while open ("More" expands a sheet to full): move there
  let placed = false;
  $effect(() => {
    const d = detent;
    if (!d || !detents.includes(d)) return;
    untrack(() => {
      if (placed && shown && !closing && !dragging && Math.abs(y - at(d)) > 1) move(at(d), reducedMotion() ? 0 : 240);
    });
  });

  function move(to: number, ms: number, e = 'var(--ease-sheet)') {
    ease = e;
    dur = ms;
    y = to;
  }

  /** Close (animated). Also what Back and the scrim do. */
  export function close(ms = reducedMotion() ? 0 : 200, e = 'var(--ease-sheet-exit)') {
    if (!shown || closing) return;
    closing = true;
    cleanup();
    move(sheetH, ms, e);
    placed = false;
    setTimeout(() => {
      shown = false;
      closing = false;
      open = false;
      onclose?.();
    }, ms);
  }

  function cleanup() {
    unBack?.();
    unBack = null;
    unBars?.();
    unBars = null;
    popCtx?.();
    popCtx = null;
    if (restoreFocus?.isConnected) restoreFocus.focus({ preventScroll: true });
    restoreFocus = null;
  }

  // Predictive back (§3.5 #4): the sheet follows the gesture toward its edge, by up to 25 % of its height.
  function predictive(phase: 'progress' | 'cancel', p: number) {
    if (!shown || closing || dragging || !detent) return;
    if (phase === 'cancel') return move(at(detent), reducedMotion() ? 0 : 160);
    dur = 0;
    y = at(detent) + p * 0.25 * visible(detent);
  }

  // ---- drag ----
  let y0 = 0;
  const dragOpts = $derived({
    axis: 'y' as const,
    ignore: 'input[type=range], [role=slider], [data-no-sheet-drag]',
    start: ({ event }: { event: PointerEvent }) => {
      // a mouse scrolls the body with its wheel; it drags the sheet by its header only
      if (event.pointerType === 'mouse' && body?.contains(event.target as Node) && atTop) return false;
      y0 = y;
      dragging = true;
      dur = 0;
      return true;
    },
    move: ({ dy }: { dy: number }) => {
      const min = at(top);
      y = Math.max(min, y0 + dy); // no overshoot above the tallest detent
    },
    end: ({ vy, cancelled }: { vy: number; cancelled: boolean }) => {
      dragging = false;
      if (cancelled) return move(at(detent!), 160);
      settle(vy);
    },
  });

  function settle(vy: number) {
    const stops = detents.map((d) => ({ d, t: at(d) })).sort((a, b) => a.t - b.t);
    const last = stops[stops.length - 1]!;
    let target: { d: Detent; t: number } | null;
    if (vy > 0.5) target = stops.find((s) => s.t > y + 1) ?? null; // fling down: next lower detent, or close
    else if (vy < -0.5) target = [...stops].reverse().find((s) => s.t < y - 1) ?? stops[0]!; // fling up
    else if (y - last.t > 0.35 * (sheetH - last.t)) target = null; // pulled most of the way down
    else target = stops.reduce((a, s) => (Math.abs(s.t - y) < Math.abs(a.t - y) ? s : a));
    const to = target ? target.t : sheetH;
    // the remaining distance at the release speed, clamped (§2.9); never an overshoot
    const ms = reducedMotion() ? 0 : Math.round(Math.min(300, Math.max(120, Math.abs(to - y) / Math.max(0.3, Math.abs(vy)))));
    if (!target) return close(ms, 'var(--ease-sheet)'); // a fling keeps its speed
    detent = target.d;
    move(to, ms);
  }

  // ---- focus trap ----
  function onkeydown(e: KeyboardEvent) {
    if (e.key !== 'Tab' || !sheet) return;
    const f = [...sheet.querySelectorAll<HTMLElement>('button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])')].filter(
      (el) => !el.hasAttribute('disabled') && el.offsetParent !== null,
    );
    if (!f.length) return e.preventDefault();
    const first = f[0]!, last = f[f.length - 1]!;
    if (e.shiftKey && (document.activeElement === first || document.activeElement === sheet)) {
      e.preventDefault();
      last.focus();
    } else if (!e.shiftKey && document.activeElement === last) {
      e.preventDefault();
      first.focus();
    }
  }

  $effect(() => {
    if (!shown || !content || !layer) return;
    const ro = new ResizeObserver(() => measure());
    ro.observe(content);
    ro.observe(layer);
    return () => ro.disconnect();
  });

  // keep a resting sheet on its detent when the window or content size changes
  $effect(() => {
    void sheetH;
    if (shown && !closing && !dragging && detent) {
      dur = 0;
      y = at(detent);
    }
  });
</script>

{#if shown}
  <div class="layer" bind:this={layer}>
    {#if scrim !== 'none'}
      <div
        class="scrim"
        class:light={scrim === 'light'}
        style:opacity={scrimOpacity}
        style:transition={dragging ? 'none' : `opacity ${dur}ms ${ease}`}
        onclick={() => close()}
        aria-hidden="true"
        data-testid="{testid}-scrim"
      ></div>
    {/if}
    <div
      class="sheet"
      class:at-top={atTop}
      role="dialog"
      aria-modal="true"
      aria-label={title ?? label}
      tabindex="-1"
      data-testid={testid}
      data-detent={detent}
      bind:this={sheet}
      style:height="{sheetH}px"
      style:transform="translate3d(0, {y}px, 0)"
      style:transition={dragging ? 'none' : `transform ${dur}ms ${ease}`}
      {onkeydown}
      use:drag={dragOpts}
    >
      <div class="grab" aria-hidden="true"><div class="handle"></div></div>
      {#if header}
        <div class="head">{@render header()}</div>
      {:else if title}
        <div class="titlebar">
          <h2>{title}</h2>
          {#if actions}<div class="actions">{@render actions()}</div>{/if}
        </div>
      {/if}
      <div
        class="body"
        class:no-footer={!footer}
        bind:this={body}
        style:touch-action={touchAction}
        onscroll={() => (scrolledTop = (body?.scrollTop ?? 0) <= 0)}
      >
        <div bind:this={content}>{@render children()}</div>
      </div>
      {#if footer}<div class="footer">{@render footer()}</div>{/if}
    </div>
  </div>
{/if}

<style>
  .layer {
    position: fixed;
    inset: 0 0 var(--ime-bottom, 0px) 0;
    z-index: var(--z-modal);
    overflow: hidden;
    pointer-events: none;
  }
  .scrim {
    position: absolute;
    inset: 0;
    background: var(--scrim);
    pointer-events: auto;
  }
  .scrim.light { background: color-mix(in oklab, var(--shadow) 18%, transparent); }
  .sheet {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    margin-inline: auto;
    max-width: var(--sheet-max-w);
    display: flex;
    flex-direction: column;
    background: var(--surface);
    color: var(--text);
    border: 1px solid var(--border);
    border-bottom: 0;
    border-radius: var(--radius-xl) var(--radius-xl) 0 0;
    box-shadow: var(--shadow-4);
    pointer-events: auto;
    outline: none;
    will-change: transform;
    touch-action: none;
  }
  .grab {
    flex: none;
    height: 24px;
    display: grid;
    justify-items: center;
    padding-top: 10px;
    cursor: grab;
  }
  .handle {
    width: var(--sheet-handle-w);
    height: var(--sheet-handle-h);
    border-radius: 2px;
    background: var(--border-strong);
  }
  .head { flex: none; }
  .titlebar {
    flex: none;
    min-height: 48px;
    display: flex;
    align-items: center;
    gap: var(--space-2);
    padding: 0 calc(var(--gutter) - 4px) 0 var(--gutter);
  }
  h2 {
    flex: 1;
    margin: 0;
    font-size: var(--text-lg);
    font-weight: 600;
    line-height: 1.2;
  }
  .actions { display: flex; align-items: center; }
  .body {
    flex: 1;
    min-height: 0;
    overflow: hidden;
    overscroll-behavior: contain;
  }
  .at-top .body { overflow-y: auto; }
  .body.no-footer > div { padding-bottom: calc(var(--space-3) + var(--inset-bottom)); }
  .footer {
    flex: none;
    padding: var(--space-3) var(--gutter) calc(var(--space-3) + var(--inset-bottom));
  }
</style>
