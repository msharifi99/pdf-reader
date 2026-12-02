<script lang="ts">
  // Hosts the book details for one tab (`owner`): phone — a bottom sheet (auto detent, max 90 %); tablet — a side panel
  // (docked in a landscape library: place this in the content's flex row; floating elsewhere). DESIGN.md §5.3.
  import type { Book } from '../../core/bindings';
  import { core } from '../../core/core';
  import { lib } from '../../library/library.svelte';
  import { wide } from '../../platform';
  import { BottomSheet, SidePanel } from '../ui';
  import BookDetails from './BookDetails.svelte';
  import { ui, type Owner } from './state.svelte';

  let { owner, docked }: { owner: Owner; docked?: boolean } = $props();

  const id = $derived(ui.sheet?.owner === owner ? ui.sheet.id : null);
  let fetched = $state<Book | null>(null);
  const known = $derived(id ? (lib.books.find((b) => b.id === id) ?? lib.continuing.find((b) => b.id === id)) : undefined);
  const book = $derived(known ?? (fetched?.id === id ? fetched : null));

  // books outside the current filter (search results): fetch, and refetch when the library changes
  $effect(() => {
    void lib.books;
    if (!id || known) return;
    let live = true;
    core.getBook(id).then((b) => live && (fetched = b), () => live && (ui.sheet = null));
    return () => void (live = false);
  });
  // removed (pending undo) while open
  $effect(() => {
    if (id && lib.pending.includes(id)) ui.sheet = null;
  });

  let open = $state(false);
  // the last book stays rendered while the sheet slides away
  let last = $state<Book | null>(null);
  $effect(() => {
    open = !!book;
    if (book) last = book;
  });
  const close = () => {
    open = false;
    if (ui.sheet?.owner === owner) ui.sheet = null;
  };
</script>

{#if wide()}
  <SidePanel bind:open title="Book details" {docked} onclose={close} testid="book-panel">
    {#if last}<BookDetails book={last} tablet onclose={close} />{/if}
  </SidePanel>
{:else if last}
  <BottomSheet bind:open label={last.title} onclose={close} testid="book-sheet">
    <BookDetails book={last} onclose={close} />
  </BottomSheet>
{/if}
