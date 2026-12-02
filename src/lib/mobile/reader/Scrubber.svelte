<script lang="ts">
  // The scrubber (DESIGN.md §5.4.4): 4 dp track, chapter ticks, a 20 dp knob. Dragging shows where you would land
  // ("p. 230 · 42 The Whiteness of the Whale", fixed layouts on a tablet add the page thumbnail) without moving the
  // page; release jumps there (a history entry, so "Back to p. 214" appears). A tap on the track jumps too.
  import { onDestroy } from 'svelte';
  import { haptic } from '../../platform';
  import { chapterIndexAt } from '../../reader/progress';
  import type { Locator } from '../../engines/types';
  import type { ReaderCtx } from './state.svelte';

  let { r, peek = false }: { r: ReaderCtx; peek?: boolean } = $props();

  const s = $derived(r.session);
  let track: HTMLElement | undefined = $state();
  let drag = $state<number | null>(null);
  let thumb = $state<string | null>(null);
  const rtl = $derived(s.direction === 'rtl' && s.kind === 'comic');
  const value = $derived(drag ?? r.fraction);

  /** The place a fraction lands on: a page for fixed layouts, else the fraction. */
  function placeAt(f: number): Locator {
    if (r.fixed) return { kind: 'fixed', page: Math.min(r.pageCount - 1, Math.floor(f * r.pageCount)), y: 0 };
    return { kind: 'reflow', fraction: f } as Locator;
  }
  const label = $derived.by(() => {
    if (drag === null) return '';
    const at = placeAt(drag);
    const i = chapterIndexAt(s.flat, at, r.pageCount);
    const ch = i >= 0 ? s.flat[i]!.entry.title : '';
    const where = at.kind === 'fixed' ? `p. ${s.handle?.pageLabels?.[at.page] ?? at.page + 1}` : `${Math.round(drag * 100)}%`;
    return ch ? `${where} · ${ch}` : where;
  });

  // thumbnail peek: fixed layouts, the page under the knob (one render at a time, the latest wins)
  let want = -1;
  let busy = false;
  async function peekAt(f: number) {
    const e = s.engine;
    if (!peek || !r.fixed || !e?.thumbnail) return;
    want = Math.min(r.pageCount - 1, Math.floor(f * r.pageCount));
    if (busy) return;
    busy = true;
    try {
      let page = -1;
      while (page !== want && drag !== null) {
        page = want;
        const bm = await e.thumbnail(page, 168).catch(() => null);
        if (!bm || drag === null) break;
        const blob = bm instanceof Blob ? bm : await toBlob(bm);
        if (thumb) URL.revokeObjectURL(thumb);
        thumb = blob ? URL.createObjectURL(blob) : null;
      }
    } finally {
      busy = false;
    }
  }
  async function toBlob(bm: ImageBitmap): Promise<Blob | null> {
    const c = new OffscreenCanvas(bm.width, bm.height);
    c.getContext('2d')?.drawImage(bm, 0, 0);
    return c.convertToBlob({ type: 'image/png' }).catch(() => null);
  }
  onDestroy(() => thumb && URL.revokeObjectURL(thumb));

  function at(e: PointerEvent): number {
    const b = track!.getBoundingClientRect();
    const f = Math.min(1, Math.max(0, (e.clientX - b.left) / Math.max(1, b.width)));
    return rtl ? 1 - f : f;
  }
  function crossed(a: number, b: number): boolean {
    const [lo, hi] = a < b ? [a, b] : [b, a];
    return r.ticks.some((t) => t > lo && t <= hi);
  }
  function down(e: PointerEvent) {
    if (e.button !== 0 || !track) return;
    (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
    drag = at(e);
    void peekAt(drag);
  }
  function move(e: PointerEvent) {
    if (drag === null) return;
    const v = at(e);
    if (crossed(drag, v)) haptic('tick');
    drag = v;
    void peekAt(v);
  }
  function up() {
    if (drag === null) return;
    const v = drag;
    drag = null;
    void s.jump(r.fixed ? placeAt(v) : { fraction: v });
  }
  function key(e: KeyboardEvent) {
    const step = { ArrowRight: 0.01, ArrowLeft: -0.01, PageUp: 0.1, PageDown: -0.1 }[e.key];
    if (step === undefined) return;
    e.preventDefault();
    void s.jump({ fraction: Math.min(1, Math.max(0, r.fraction + (rtl ? -step : step))) });
  }
</script>

<div
  class="scrub"
  class:rtl
  class:dragging={drag !== null}
  role="slider"
  tabindex="0"
  aria-label="Position in the book"
  aria-valuemin={0}
  aria-valuemax={100}
  aria-valuenow={Math.round(value * 100)}
  aria-valuetext={r.page ? `Page ${r.page[0]} of ${r.page[1]}` : `${Math.round(value * 100)}%`}
  data-testid="scrubber"
  onpointerdown={down}
  onpointermove={move}
  onpointerup={up}
  onpointercancel={() => (drag = null)}
  onkeydown={key}
>
  <div class="track" bind:this={track}>
    <div class="fill" style:width="{value * 100}%"></div>
    {#each r.ticks as t (t)}<span class="tick" style:left="{t * 100}%"></span>{/each}
    <span class="knob" style:left="{value * 100}%">
      {#if drag !== null}
        <span class="label" class:peek={peek && thumb} data-testid="scrubber-label">
          {#if peek && thumb}<img src={thumb} alt="" />{/if}
          <span>{label}</span>
        </span>
      {/if}
    </span>
  </div>
</div>

<style>
  .scrub {
    position: relative;
    flex: 1;
    min-width: 0;
    height: 48px;
    display: flex;
    align-items: center;
    touch-action: none;
    cursor: pointer;
    outline: none;
  }
  .rtl .track { transform: scaleX(-1); }
  .rtl .label span { transform: scaleX(-1); }
  .rtl .label { transform: translateX(-50%) scaleX(-1); }
  .track {
    position: relative;
    width: 100%;
    height: 4px;
    border-radius: 2px;
    background: var(--track, var(--border));
  }
  .fill {
    position: absolute;
    inset: 0 auto 0 0;
    border-radius: inherit;
    background: var(--accent);
  }
  .tick {
    position: absolute;
    top: -3px;
    width: 2px;
    height: 10px;
    margin-left: -1px;
    border-radius: 1px;
    background: var(--border-strong);
  }
  .knob {
    position: absolute;
    top: 50%;
    width: 20px;
    height: 20px;
    margin: -10px 0 0 -10px;
    border-radius: 50%;
    background: var(--accent);
    box-shadow: 0 0 0 5px color-mix(in srgb, var(--accent) 20%, transparent);
    transition: scale 120ms var(--ease-out);
  }
  .dragging .knob { scale: 1.1; }
  .scrub:focus-visible .knob { outline: 2px solid var(--focus-ring, var(--accent)); outline-offset: 4px; }
  .label {
    position: absolute;
    bottom: 40px;
    left: 50%;
    transform: translateX(-50%);
    display: grid;
    justify-items: center;
    gap: 6px;
    padding: 8px 12px;
    max-width: min(320px, 80vw);
    background: var(--flyout-bg);
    color: var(--text);
    border: 1px solid var(--border);
    border-radius: var(--radius-md);
    box-shadow: var(--shadow-3);
    font-size: var(--text-xs);
    font-weight: 600;
    white-space: nowrap;
    pointer-events: none;
  }
  .label span { overflow: hidden; text-overflow: ellipsis; max-width: 100%; }
  .label img {
    width: 84px;
    height: 118px;
    object-fit: contain;
    border-radius: 4px;
    background: var(--surface-2);
  }
</style>
