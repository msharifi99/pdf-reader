<script lang="ts">
  // Keyboard (listed once a hardware keyboard has been used): the desktop shortcuts editor, unchanged; it captures
  // keys from the attached keyboard the same way.
  import Shortcuts from '../../../settings/sections/Keyboard.svelte';
  import { useSearch } from '../../../settings/search.svelte';

  const search = useSearch();
</script>

<div class="kb" data-always hidden={!search.matches('keyboard shortcuts keys bindings cheat sheet')}><Shortcuts /></div>

<style>
  .kb { padding-top: var(--space-2); }
  .kb[hidden] { display: none; }
</style>
