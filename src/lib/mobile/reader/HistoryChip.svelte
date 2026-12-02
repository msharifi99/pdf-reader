<script lang="ts">
  // "Back to p. 12" after a jump (DESIGN.md §5.4.8); after going back it offers "Forward to p. 207".
  import { commands } from '../../commands';
  import Icon from '../../ui/Icon.svelte';
  import type { ReaderCtx } from './state.svelte';

  let { r, floating = false }: { r: ReaderCtx; floating?: boolean } = $props();
  const fwd = $derived(!r.backTo && !!r.forwardTo);
</script>

{#if r.backTo || r.forwardTo}
  <button
    class="chip"
    class:floating
    onclick={() => void commands.execute(fwd ? 'reader.historyForward' : 'reader.historyBack')}
    data-testid="history-chip"
  >
    <Icon name={fwd ? 'redo' : 'undo'} size={16} />
    {fwd ? `Forward to ${r.forwardTo}` : `Back to ${r.backTo}`}
  </button>
{/if}

<style>
  .chip {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    height: 28px;
    padding: 0 12px 0 10px;
    border: 1px solid var(--border);
    border-radius: var(--radius-full);
    color: var(--text);
    font-size: var(--text-xs);
    font-weight: 500;
    white-space: nowrap;
  }
  .floating {
    height: 36px;
    background: var(--flyout-bg);
    box-shadow: var(--shadow-3);
    font-size: var(--text-sm);
  }
</style>
