<script lang="ts">
  // Reading ruler (story 80): everything but a band of lines is dimmed. The band follows the mouse,
  // walks with the keyboard (j/k, arrows), and is resized by dragging its lower edge. On release it snaps to
  // whole lines of text (lineSnap.ts) so it never sits between two lines.
  import type { ReadingTools } from './tools.svelte';
  import { probeLines, snapBand } from './lineSnap';

  interface Props {
    tools: ReadingTools;
  }
  let { tools }: Props = $props();
  let el: HTMLElement | undefined = $state();
  let dragging = $state(false);

  function snap() {
    const host = el?.offsetParent as HTMLElement | null;
    if (!host) return;
    const box = host.getBoundingClientRect();
    const top = box.top + tools.rulerTop;
    const reach = Math.max(24, tools.rulerHeight / 2);
    const lines = probeLines(host, top - reach, top + tools.rulerHeight + reach, tools.frameDocs());
    const to = snapBand(lines, top, tools.rulerHeight);
    if (!to) return;
    tools.rulerTop = Math.max(0, Math.min(box.height - to.height, to.top - box.top));
    if (Math.abs(to.height - tools.rulerHeight) > 1) tools.setRulerHeight(to.height);
  }
  $effect(() => {
    tools.snapRuler = snap;
    const t = setTimeout(snap, 300); // first show: onto the lines under it
    return () => {
      clearTimeout(t);
      if (tools.snapRuler === snap) tools.snapRuler = null;
    };
  });

  let drag: { y: number; h: number } | null = null;
  function down(e: PointerEvent) {
    e.stopPropagation();
    drag = { y: e.clientY, h: tools.rulerHeight };
    dragging = true;
    (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
  }
  function move(e: PointerEvent) {
    e.stopPropagation();
    if (drag) tools.setRulerHeight(drag.h + e.clientY - drag.y);
  }
  // Touch: the side handles move the whole band (a finger has no hover to follow).
  let mv: { y: number; top: number } | null = null;
  function mdown(e: PointerEvent) {
    e.stopPropagation();
    e.preventDefault();
    mv = { y: e.clientY, top: tools.rulerTop };
    dragging = true;
    (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
  }
  function mmove(e: PointerEvent) {
    e.stopPropagation();
    const max = (el?.offsetParent as HTMLElement | null)?.clientHeight ?? innerHeight;
    if (mv) tools.rulerTop = Math.max(0, Math.min(max - tools.rulerHeight, mv.top + e.clientY - mv.y));
  }
  function end() {
    if (!drag && !mv) return;
    drag = mv = null;
    dragging = false;
    snap();
  }
  function key(e: KeyboardEvent) {
    const d = { ArrowUp: -8, ArrowDown: 8 }[e.key];
    if (!d) return;
    e.preventDefault();
    tools.setRulerHeight(tools.rulerHeight + d);
  }
</script>

<div class="ruler" class:dragging bind:this={el} data-testid="reading-ruler" aria-hidden="true" style:top="{tools.rulerTop}px" style:height="{tools.rulerHeight}px">
  <!-- svelte-ignore a11y_no_static_element_interactions -->
  <div class="grip" onpointerdown={down} onpointermove={move} onpointerup={end} onpointercancel={end} onkeydown={key}></div>
  {#each ['start', 'end'] as side (side)}
    <!-- svelte-ignore a11y_no_static_element_interactions -->
    <div class="move {side}" data-testid={side === 'start' ? 'ruler-move' : 'ruler-move-end'} onpointerdown={mdown} onpointermove={mmove} onpointerup={end} onpointercancel={end}></div>
  {/each}
</div>

<style>
  .ruler {
    position: absolute;
    left: 0;
    right: 0;
    z-index: var(--z-content-overlay);
    pointer-events: none;
    box-shadow: 0 0 0 100vmax color-mix(in oklab, var(--bg) 66%, transparent);
    border-block: 1px solid color-mix(in oklab, var(--accent) 35%, transparent);
    transition: top 90ms linear, height var(--dur-fast) var(--ease-out);
  }
  .grip {
    position: absolute;
    left: 50%;
    bottom: -5px;
    width: 40px;
    height: 10px;
    margin-left: -20px;
    pointer-events: auto;
    cursor: ns-resize;
  }
  .grip::after {
    content: '';
    position: absolute;
    left: 10px;
    right: 10px;
    top: 4px;
    height: 2px;
    border-radius: 2px;
    background: color-mix(in oklab, var(--accent) 55%, transparent);
  }
  .grip, .move { touch-action: none; }
  .move { display: none; }
  .dragging { transition: none; }
  @media (pointer: coarse) {
    .grip { height: 36px; bottom: -18px; }
    .grip::after { top: 17px; }
    /* a full-height strip in each page margin, at least 48 dp tall: easy to catch with either thumb */
    .move {
      display: block;
      position: absolute;
      top: 50%;
      width: 56px;
      height: max(48px, 100%);
      transform: translateY(-50%);
      pointer-events: auto;
    }
    .move.start { left: 0; }
    .move.end { right: 0; }
    .move::after {
      content: '';
      position: absolute;
      top: 50%;
      width: 6px;
      height: min(28px, 60%);
      transform: translateY(-50%);
      border-radius: 3px;
      background: color-mix(in oklab, var(--accent) 55%, transparent);
    }
    .move.start::after { left: 10px; }
    .move.end::after { right: 10px; }
    .dragging .move::after { background: var(--accent); }
  }
  :global(:root[data-chrome-hidden]) .grip {
    opacity: 0;
  }
  @media (prefers-reduced-motion: reduce) {
    .ruler { transition: none; }
  }
  :global(:root[data-reduce-motion='on']) .ruler {
    transition: none;
  }
</style>
