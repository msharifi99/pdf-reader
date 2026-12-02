<script lang="ts">
  // What stays on the page while reading (DESIGN.md §5.4.2): the status line (two slots, a setting), the 2 dp progress
  // line, the bookmark ribbon, and (phone) the floating "Back to p. 12" chip for 6 s after a jump. Focus mode hides all.
  import { untrack } from 'svelte';
  import HistoryChip from './HistoryChip.svelte';
  import { speech } from '../../speech';
  import { prefs } from './native';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const P = $derived(prefs());

  let now = $state(new Date());
  $effect(() => {
    if (P.statusLeft !== 'clock') return;
    const t = setInterval(() => (now = new Date()), 30_000); // a clock needs no faster tick
    return () => clearInterval(t);
  });

  const left = $derived.by(() => {
    switch (P.statusLeft) {
      case 'chapterLeft': return r.chapterLeft;
      case 'bookLeft': return r.bookLeft ? `${r.bookLeft} in book` : '';
      case 'chapter': return r.chapter;
      case 'clock': return now.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
      default: return '';
    }
  });
  const right = $derived.by(() => {
    const p = r.page;
    switch (P.statusRight) {
      case 'page': return p ? `${r.pageLabel} / ${p[1]}` : `${r.percent}%`;
      case 'percent': return `${r.percent}%`;
      case 'pagesLeft': return p ? `${p[1] - p[0]} pages left` : '';
      default: return '';
    }
  });

  // the floating chip: 6 s after each jump, while the chrome is hidden (phone)
  let chip = $state(false);
  let timer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    void r.session.historyRev;
    if (!untrack(() => r.backTo || r.forwardTo)) return void (chip = false);
    chip = true;
    clearTimeout(timer);
    timer = setTimeout(() => (chip = false), 6000);
    return () => clearTimeout(timer);
  });
  const marked = $derived(!!r.ctl?.here);
</script>

{#if !r.tools.focus}
  <div class="status" data-testid="reader-status" aria-hidden={r.chrome}>
    <span class="left" data-testid="status-left">{left}</span>
    <span class="right" data-testid="status-right">{right}</span>
  </div>
  <div class="line" role="progressbar" aria-label="Book progress" aria-valuenow={r.percent} aria-valuemin={0} aria-valuemax={100} data-testid="progress-line">
    <div class="fill" style:width="{r.fraction * 100}%"></div>
  </div>
  {#if marked}<span class="ribbon" aria-label="This page is bookmarked" data-testid="bookmark-ribbon"></span>{/if}
{/if}
<!-- not under the mini players -->
{#if chip && !r.chrome && !r.tablet && !r.findBar && speech.state === 'idle' && r.tools.auto === 'off'}
  <div class="chip"><HistoryChip {r} floating /></div>
{/if}
<span class="sr-only" aria-live="polite">{r.page ? `Page ${r.page[0]} of ${r.page[1]}${r.chapter ? `, ${r.chapter}` : ''}` : ''}</span>

<style>
  .status {
    position: absolute;
    left: max(22px, var(--page-left));
    right: max(22px, var(--page-right));
    bottom: 0;
    height: var(--status-h);
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    padding-bottom: 2px;
    font-size: var(--text-xs);
    color: var(--muted);
    font-variant-numeric: tabular-nums;
    pointer-events: none;
  }
  :global(.tablet) .status { left: 48px; right: 48px; }
  .left { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .right { white-space: nowrap; }
  .line {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    height: 2px;
    background: var(--track, var(--border-soft));
    pointer-events: none;
  }
  .fill { height: 100%; background: var(--accent); transition: width 200ms var(--ease-out); }
  .ribbon {
    position: absolute;
    top: 0;
    right: 28px;
    width: 14px;
    height: 24px;
    background: var(--accent);
    clip-path: polygon(0 0, 100% 0, 100% 100%, 50% 72%, 0 100%);
    pointer-events: none;
  }
  .chip {
    position: absolute;
    left: 16px;
    bottom: calc(var(--status-h) + 8px);
    z-index: var(--z-chrome);
    animation: in 160ms var(--ease-out);
  }
  @keyframes in {
    from { opacity: 0; translate: 0 4px; }
  }
</style>
