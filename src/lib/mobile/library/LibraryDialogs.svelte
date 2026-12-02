<script lang="ts">
  // The library's sheets and dialogs for one tab (`owner`, rendered only while that tab is in front, since a hidden tab
  // pane is inert): the per-book Collections sheet, "Remove from library?", New / Rename collection, Edit details.
  import { commands } from '../../commands';
  import { Button, Dialog, Icon } from '../../ui';
  import CollectionDialog from '../../library/CollectionDialog.svelte';
  import EditBookDialog from '../../library/EditBookDialog.svelte';
  import { lib } from '../../library/library.svelte';
  import { wide } from '../../platform';
  import { BottomSheet, ListRow } from '../ui';
  import { confirmRemove, isImported, ui } from './state.svelte';

  const forBook = $derived(ui.collectionsFor ? (lib.books.find((b) => b.id === ui.collectionsFor) ?? lib.continuing.find((b) => b.id === ui.collectionsFor)) : undefined);
  let collOpen = $state(false);
  $effect(() => {
    collOpen = !!ui.collectionsFor;
  });

  let removeOpen = $state(false);
  $effect(() => {
    removeOpen = !!ui.removing;
  });
  const removing = $derived(ui.removing ?? []);
  const one = $derived(removing.length === 1 ? removing[0] : undefined);
  const removeCopy = $derived.by(() => {
    if (one?.synced) return `It moves to the server’s Trash on every device for 30 days. Highlights and notes stay with it.`;
    if (one) return isImported(one) ? 'The copy Quire imported is deleted.' : 'The file stays where it is.';
    const synced = removing.some((b) => b.synced);
    return synced ? 'Synced books move to the server’s Trash on every device for 30 days. Files in your folders are never deleted.' : 'Files in your folders stay where they are; copies Quire imported are deleted.';
  });
  const removeTitle = $derived(one ? (one.synced ? `Remove ‘${one.title}’ from your Quire library?` : `Remove ‘${one.title}’ from this library?`) : `Remove ${removing.length} books?`);
</script>

{#if ui.collectionsFor}
  <BottomSheet bind:open={collOpen} title="Collections" onclose={() => (ui.collectionsFor = null)} testid="collections-sheet">
    {#each lib.collections as c (c.id)}
      {@const on = !!forBook?.collections.includes(c.id)}
      <ListRow label={c.name} icon="collection" testid="collection-{c.name}" onclick={() => void commands.execute('library.toggleCollection', { bookId: ui.collectionsFor, collectionId: c.id })}>
        {#snippet trailing()}<span class="check" class:on aria-label={on ? 'In this collection' : undefined}>{#if on}<Icon name="check" size={20} />{/if}</span>{/snippet}
      </ListRow>
    {/each}
    <ListRow label="New collection…" icon="plus" testid="collection-new" onclick={() => void commands.execute('library.newCollection', { bookId: ui.collectionsFor })} />
  </BottomSheet>
{/if}

{#if ui.removing}
  <Dialog bind:open={removeOpen} size="sm" title={removeTitle} onclose={() => (ui.removing = null)}>
    <p class="copy" data-testid="remove-dialog">{removeCopy}</p>
    {#snippet footer()}
      <Button variant="subtle" onclick={() => (removeOpen = false)}>Cancel</Button>
      <Button variant="danger" onclick={() => void confirmRemove(removing)} data-testid="remove-confirm">Remove</Button>
    {/snippet}
  </Dialog>
{/if}

{#if lib.collectionDialog}<CollectionDialog bookId={lib.collectionDialog.bookId} rename={lib.collectionDialog.rename} />{/if}
{#if lib.editing && wide()}<EditBookDialog book={lib.editing} />{/if}

<style>
  .copy { margin: 0; color: var(--muted); font-size: var(--text-md); line-height: 1.5; }
  .check { color: var(--accent); display: grid; width: 20px; }
</style>
