<script lang="ts">
  // PLACEHOLDER (M2). Owner: M5. DESIGN.md §5.7: pairing (unpaired) or the status card, downloads, this phone, unpair.
  // Phone: a pushed screen (openSync()). Tablet: rendered inside Settings as the Sync section (pass `embedded`).
  import { back } from '../../platform';
  import { Screen } from '../ui';

  let { embedded = false }: { embedded?: boolean } = $props();
</script>

<Screen title="Sync" onback={embedded ? undefined : () => back.handle()} testid="mobile-sync">
  <p class="lead">One library on every device.</p>
</Screen>

<style>
  .lead { padding: 0 var(--gutter); color: var(--muted); font-size: var(--text-md); }
</style>
