<script lang="ts">
  // A menu as an auto-height bottom sheet (phone long-press menus, "More"). Takes the same MenuItem[] as the desktop
  // Menu (src/lib/ui/menu.ts), so one item list serves both; on a tablet prefer the anchored ui Menu/Popover.
  import BottomSheet from './BottomSheet.svelte';
  import ListRow from './ListRow.svelte';
  import Icon from '../../ui/Icon.svelte';
  import { isAction, type MenuItem } from '../../ui/menu';

  interface Props {
    open?: boolean;
    title?: string;
    items: MenuItem[];
    onclose?: () => void;
    testid?: string;
  }
  let { open = $bindable(false), title, items, onclose, testid = 'action-sheet' }: Props = $props();
  let sheet: BottomSheet | undefined = $state();

  function pick(run?: () => void) {
    sheet?.close();
    run?.(); // runs now; the sheet slides away meanwhile
  }
</script>

<BottomSheet bind:this={sheet} bind:open {title} label={title ?? 'Actions'} {onclose} {testid}>
  <div class="items" role="menu">
    {#each items as it, i (i)}
      {#if isAction(it)}
        <ListRow label={it.label} icon={it.icon} danger={it.danger} disabled={it.disabled} testid="{testid}-{it.id}" onclick={() => pick(it.onselect)}>
          {#snippet trailing()}{#if it.checked}<Icon name="check" size={20} class="check" />{/if}{/snippet}
        </ListRow>
      {:else if it.type === 'separator'}
        <div class="divider" role="separator"></div>
      {:else}
        <div class="m-caps label">{it.label}</div>
      {/if}
    {/each}
  </div>
</BottomSheet>

<style>
  .items { padding-bottom: var(--space-2); }
  .items :global(.check) { color: var(--accent); }
  .divider { height: 1px; background: var(--border-soft); margin: var(--space-1) var(--gutter); }
  .label { padding: var(--space-3) var(--gutter) var(--space-1); }
</style>
