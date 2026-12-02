<script lang="ts">
  // The body of Sync: pairing while unpaired, the status once paired; cross-fades between them (DESIGN.md §5.7).
  import { fade } from 'svelte/transition';
  import { sync, paired } from '../../sync/sync.svelte';
  import { reducedMotion } from '../../design/motion';
  import PairForm from './PairForm.svelte';
  import SyncStatusView from './SyncStatusView.svelte';

  const isPaired = $derived(paired());
  const t = () => ({ duration: reducedMotion() ? 0 : 200 });
</script>

{#key isPaired}
  <div class="panel" in:fade={t()}>
    {#if isPaired && sync.status}<SyncStatusView />{:else}<PairForm />{/if}
  </div>
{/key}
