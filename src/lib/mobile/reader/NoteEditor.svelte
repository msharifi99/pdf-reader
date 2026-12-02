<script lang="ts">
  // Note editor (DESIGN.md §5.4.12): a full-height sheet with the keyboard. Header "Note", Cancel and Save; the quote
  // with its colour bar; a multi-line field. Saving empty text removes the note but keeps the highlight. Closing with
  // changes (Back, Cancel, a fling) asks "Discard this note?".
  import { untrack } from 'svelte';
  import { onMount } from 'svelte';
  import { BottomSheet } from '../ui';
  import { Button, Dialog } from '../../ui';
  import type { Annotator } from '../../annotations/controller.svelte';
  import type { ReaderCtx } from './state.svelte';

  let { r, ctl, id }: { r: ReaderCtx; ctl: Annotator; id: string } = $props();
  const ann = $derived(ctl.store.get(id));
  const initial = untrack(() => ctl.store.get(id)?.note ?? '');
  let text = $state(initial);
  let open = $state(true);
  let saved = false;
  let confirm = $state(false);
  let field: HTMLTextAreaElement | undefined = $state();

  onMount(() => setTimeout(() => field?.focus(), 300)); // after the sheet has slid up (the IME follows the focus)

  function save() {
    saved = true;
    ctl.setNote(id, text);
    open = false;
  }
  function closed() {
    if (saved || text.trim() === initial.trim()) return void (r.noteFor = null);
    confirm = true;
  }
</script>

<BottomSheet bind:open detents={['full']} label="Note" onclose={closed} testid="note-sheet">
  {#snippet header()}
    <div class="head">
      <Button variant="subtle" onclick={() => (open = false)}>Cancel</Button>
      <h2>Note</h2>
      <Button variant="primary" onclick={save} data-testid="note-save">Save</Button>
    </div>
  {/snippet}
  {#if ann}
    <blockquote style:--c="var(--ink-{ann.color ?? 'yellow'})">{ann.anchor.quote.exact}</blockquote>
  {/if}
  <textarea bind:this={field} bind:value={text} placeholder="Add a note" aria-label="Note" data-testid="note-field"></textarea>
</BottomSheet>

{#if confirm}
  <Dialog open title="Discard this note?" size="sm" onclose={() => (confirm = false)}>
    {#snippet footer()}
      <Button variant="subtle" onclick={() => ((confirm = false), (open = true))}>Keep editing</Button>
      <Button variant="primary" onclick={() => ((confirm = false), (r.noteFor = null))} data-testid="note-discard">Discard</Button>
    {/snippet}
  </Dialog>
{/if}

<style>
  .head {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 0 var(--gutter) 8px;
  }
  h2 { flex: 1; margin: 0; text-align: center; font-size: var(--text-lg); font-weight: 600; }
  blockquote {
    margin: 8px var(--gutter) 16px;
    padding: 2px 0 2px 14px;
    border-left: 3px solid var(--c);
    font-family: var(--font-serif, 'Literata Variable', serif);
    font-style: italic;
    font-size: 15px;
    line-height: 1.5;
    color: var(--muted);
    display: -webkit-box;
    -webkit-line-clamp: 3;
    line-clamp: 3;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }
  textarea {
    display: block;
    width: calc(100% - 2 * var(--gutter));
    min-height: 40vh;
    margin: 0 var(--gutter);
    padding: 0;
    border: 0;
    resize: none;
    background: transparent;
    color: var(--text);
    font: 400 16px/1.5 var(--font-ui, 'Inter Variable', sans-serif);
    outline: none;
  }
  textarea::placeholder { color: var(--faint); }
</style>
