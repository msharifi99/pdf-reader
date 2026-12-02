<script lang="ts">
  // Footnotes (DESIGN.md §5.4.8): a sheet (auto, max half, light scrim) with the note in the book's typography and
  // "Go to note". The engine hands over sanitised HTML (text and a few inline tags, no attributes or links).
  import { untrack } from 'svelte';
  import { BottomSheet } from '../ui';
  import { Button } from '../../ui';
  import { resolveFont } from '../../design/fonts';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const note = untrack(() => r.ui.footnote!);
  let open = $state(true);
  const family = $derived(resolveFont(r.session.typography.fontFamily)?.stack ?? 'inherit');

  async function go() {
    const target = note.target;
    open = false;
    if (target) await r.session.jump(target);
  }
</script>

<BottomSheet bind:open scrim="light" label="Footnote" onclose={() => (r.ui.footnote = null)} testid="footnote-sheet">
  <div class="note" style:font-family={family}>{@html note.html}</div>
  {#snippet footer()}
    {#if note.target}<div class="foot"><Button variant="subtle" onclick={go}>Go to note</Button></div>{/if}
  {/snippet}
</BottomSheet>

<style>
  .note {
    max-height: 40vh;
    padding: 4px var(--gutter) 16px;
    font-size: 17px;
    line-height: 1.6;
  }
  .note :global(p) { margin: 0 0 0.6em; }
  .foot { display: flex; justify-content: flex-end; padding: 8px var(--gutter) 12px; border-top: 1px solid var(--border-soft); }
</style>
