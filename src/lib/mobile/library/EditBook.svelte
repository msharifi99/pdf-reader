<script lang="ts">
  // Edit details, phone (DESIGN.md §5.3): a pushed full-screen editor. Tablets use the desktop dialog.
  // Same writes as the desktop EditBookDialog: metadata marked as the user's, a chosen image becomes the cover.
  import { onMount } from 'svelte';
  import type { Book } from '../../core/bindings';
  import { core, raw } from '../../core/core';
  import { back } from '../../platform';
  import { Button, TextField } from '../../ui';
  import { reportError } from '../../shell/errors.svelte';
  import BookCover from '../../library/BookCover.svelte';
  import { encodeCover } from '../../library/covers';
  import { reload } from '../../library/library.svelte';
  import { Screen } from '../ui';

  let { bookId }: { bookId: string } = $props();
  let book = $state<Book | null>(null);
  let title = $state('');
  let author = $state('');
  let file: File | null = $state(null);
  let preview: string | null = $state(null);
  let saving = $state(false);
  let picker: HTMLInputElement | undefined = $state();
  const error = $derived(book && !title.trim() ? 'A book needs a title.' : undefined);

  onMount(() => {
    core.getBook(bookId).then((b) => ((book = b), (title = b.title), (author = b.author)), (err) => (reportError(err), back.handle()));
    return () => void (preview && URL.revokeObjectURL(preview));
  });

  function choose(e: Event) {
    const f = (e.currentTarget as HTMLInputElement).files?.[0];
    if (!f) return;
    file = f;
    if (preview) URL.revokeObjectURL(preview);
    preview = URL.createObjectURL(f);
  }

  async function save() {
    if (!book || error || saving) return;
    saving = true;
    try {
      if (title.trim() !== book.title || author.trim() !== book.author) await core.setBookMetadata(book.id, { title: title.trim(), author: author.trim(), user: true });
      if (file) await raw.saveCover(book.id, await encodeCover(file));
      await reload();
      back.handle();
    } catch (err) {
      reportError(err, 'Couldn’t save those details.');
    } finally {
      saving = false;
    }
  }
</script>

<Screen title="Edit details" onback={() => back.handle()} testid="edit-book-screen">
  {#snippet actions()}
    <Button variant="primary" loading={saving} disabled={!book || !!error} onclick={save} data-testid="edit-save">Save</Button>
  {/snippet}
  {#if book}
    <form class="form" onsubmit={(e) => (e.preventDefault(), void save())}>
      <div class="cover">
        <span class="art"><BookCover title={title || book.title} {author} src={preview ?? book.coverUrl} /></span>
        <Button variant="secondary" icon="image" onclick={() => picker?.click()}>Choose image</Button>
        <input bind:this={picker} class="sr-only" type="file" accept="image/png,image/jpeg,image/webp,image/avif,image/gif" tabindex="-1" aria-hidden="true" onchange={choose} />
      </div>
      <TextField label="Title" bind:value={title} {error} />
      <TextField label="Author" bind:value={author} hint="Separate several authors with “&”." />
      <p class="note">Changes stay in Quire; the file itself is never modified.</p>
    </form>
  {/if}
</Screen>

<style>
  .form { display: flex; flex-direction: column; gap: 20px; padding: 8px var(--gutter) calc(32px + var(--inset-bottom)); }
  .cover { display: flex; align-items: flex-end; gap: 20px; margin-bottom: 4px; }
  .art { width: 104px; flex: none; }
  .note { margin: 0; font-size: var(--text-sm); color: var(--muted); line-height: 1.5; }
</style>
