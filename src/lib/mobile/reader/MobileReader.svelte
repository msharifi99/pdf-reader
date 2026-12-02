<script lang="ts">
  // PLACEHOLDER (M2). Owner: M4 (reader). DESIGN.md §5.4: immersive page, tap zones, phone tool row + scrubber,
  // tablet top bar, sheets/side panels, selection, lookup, read-aloud. The shell shows this as a full-screen layer over
  // the still-mounted library and has already pushed the 'reader' back layer (Back closes the book).
  // Until M4 lands it hosts the desktop ReaderView, so books open and read on a device.
  import { closeBook } from '../../stores/app.svelte';
  import { loadReader } from '../../reader/load';
  import { IconButton } from '../ui';

  let { bookId }: { bookId: string } = $props();
</script>

<div class="reader" data-testid="mobile-reader">
  {#await loadReader() then ReaderView}<ReaderView {bookId} />{/await}
  <div class="back"><IconButton icon="back" label="Close book" strong onclick={() => closeBook()} /></div>
</div>

<style>
  .reader { position: relative; height: 100%; display: grid; }
  .reader > :global(*) { grid-area: 1 / 1; min-width: 0; min-height: 0; }
  .back { position: absolute; top: var(--inset-top); left: var(--inset-left); z-index: var(--z-chrome); }
</style>
