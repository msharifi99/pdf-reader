<script lang="ts">
  // Go to (DESIGN.md §5.4.19): a page number, a printed label ("xii") or a percentage ("42%"). Go is disabled while
  // the value is out of range and the subtitle says what is allowed.
  import { untrack } from 'svelte';
  import { Button, Dialog, TextField } from '../../ui';
  import type { Locator } from '../../engines/types';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  let value = $state('');
  // a snapshot: the dialog is for the place the reader was in when it opened
  const { n, labels, now } = untrack(() => ({ n: r.fixed ? r.pageCount : (r.page?.[1] ?? 0), labels: s.handle?.pageLabels, now: r.page?.[0] }));

  /** Where the text points, or null when it is not a place in this book. */
  function parse(v: string): Locator | { fraction: number } | null {
    const t = v.trim();
    if (!t) return null;
    const pct = /^(\d+(?:\.\d+)?)\s*%$/.exec(t);
    if (pct) {
      const f = Number(pct[1]) / 100;
      return f >= 0 && f <= 1 ? { fraction: f } : null;
    }
    const li = labels?.findIndex((l) => l.toLowerCase() === t.toLowerCase()) ?? -1;
    if (!/^\d+$/.test(t)) return li >= 0 ? { kind: 'fixed', page: li, y: 0 } : null;
    const p = Number(t);
    if (p < 1 || p > n) return null;
    return r.fixed ? { kind: 'fixed', page: p - 1, y: 0 } : { fraction: (p - 1) / Math.max(1, n) };
  }
  const target = $derived(parse(value));
  const bad = $derived(!!value.trim() && !target);
  const range = n ? `1–${n}` : '0–100%';

  let open = $state(true);
  function go() {
    if (!target) return;
    open = false;
    r.goTo = false;
    void s.jump(target);
  }
</script>

<Dialog bind:open title="Go to" size="sm" onclose={() => (r.goTo = false)}>
  <form id="goto-form" onsubmit={(e) => (e.preventDefault(), go())} data-testid="goto-dialog">
    <TextField
      label="Page"
      hideLabel
      bind:value
      autofocus
      inputmode={n ? 'numeric' : 'decimal'}
      placeholder={n ? 'Page, or a % like 42%' : 'A % like 42%'}
      hint={bad ? undefined : `${range}${now ? ` · now on ${now}` : ''}`}
      error={bad ? `Enter ${range}` : undefined}
      data-testid="goto-field"
    />
  </form>
  {#snippet footer()}
    <Button variant="subtle" onclick={() => ((open = false), (r.goTo = false))}>Cancel</Button>
    <Button variant="primary" type="submit" form="goto-form" disabled={!target} data-testid="goto-go">Go</Button>
  {/snippet}
</Dialog>
