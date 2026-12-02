<script lang="ts">
  // PLACEHOLDER (M2). Owner: M3 (library + search). Replace freely: header with greeting and icons, Continue reading,
  // collections, grid/list, Book sheet / side panel, import, pull to sync (DESIGN.md §5.1). Phone and tablet layouts
  // branch on `wide()` (or split into PhoneLibrary/TabletLibrary in this folder).
  // Until then it lists the books so the shell, the reader layer and Back can be tried on a device.
  import { onMount } from 'svelte';
  import type { Book } from '../../core/bindings';
  import { core, coreEvents } from '../../core/core';
  import { commands } from '../../commands';
  import { greeting } from '../../library/format';
  import { openLibraryBook } from '../../library/library.svelte';
  import { wide } from '../../platform';
  import { AppBar, IconButton, ListRow } from '../ui';

  let books = $state<Book[]>([]);
  const load = () => void core.listBooks({ sort: 'recent' }).then((b) => (books = b), () => {});
  onMount(() => {
    load();
    let un: (() => void) | undefined;
    void coreEvents.onLibraryChanged(load).then((u) => (un = u));
    return () => un?.();
  });
</script>

<section class="lib" data-testid="mobile-library">
  <AppBar title="Library" large>
    {#snippet largeTitle()}<h1 class="greet">{greeting()}</h1>{/snippet}
    {#snippet actions()}
      {#if !wide()}<IconButton icon="settings" label="Settings" data-testid="open-settings" onclick={() => commands.execute('app.settings')} />{/if}
    {/snippet}
  </AppBar>
  <div class="m-caps label">Library · {books.length}</div>
  {#each books as b (b.id)}
    <ListRow label={b.title} description={b.author || undefined} icon="book-open" onclick={() => openLibraryBook(b)} testid="mobile-book" />
  {/each}
</section>

<style>
  .lib { height: 100%; overflow-y: auto; padding-bottom: var(--content-bottom, 0px); }
  .greet { margin: 0; font-family: var(--font-display); font-size: var(--text-2xl); font-weight: 600; letter-spacing: -0.01em; }
  .label { padding: var(--space-4) var(--gutter) var(--space-2); }
</style>
