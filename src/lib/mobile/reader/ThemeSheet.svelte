<script lang="ts">
  // Phone Theme sheet (DESIGN.md §5.4.16): auto height, the page visible above.
  import { BottomSheet } from '../ui';
  import type { ReaderCtx } from './state.svelte';
  import ThemeOptions from './ThemeOptions.svelte';

  let { r }: { r: ReaderCtx } = $props();
  let open = $state(false);
  $effect(() => void (open = r.sheet === 'theme'));
  $effect(() => {
    if (!open && r.sheet === 'theme') r.sheet = null;
  });
</script>

<BottomSheet bind:open title="Theme" scrim="light" testid="theme-sheet">
  <ThemeOptions {r} />
</BottomSheet>
