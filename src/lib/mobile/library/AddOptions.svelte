<script lang="ts">
  // "Add books" (DESIGN.md §5.1.6): Import files (copies them into Quire), Add a folder (read in place, rescanned on
  // resume), Pair with a Quire Server (unpaired only), and the folders Quire already checks, each removable.
  import { commands } from '../../commands';
  import { lib } from '../../library/library.svelte';
  import { paired } from '../../sync/sync.svelte';
  import { IconButton, ListRow } from '../ui';
  import { openSync } from '../nav.svelte';
  import { folderName, removeFolder } from './state.svelte';

  let { onpick }: { onpick: () => void } = $props();
  const go = (fn: () => unknown) => () => {
    onpick();
    void fn();
  };
</script>

<div class="add" data-testid="add-options">
  <ListRow label="Import files" description="Copies them into Quire" icon="import" testid="add-import" onclick={go(() => commands.execute('library.import'))} />
  <ListRow label="Add a folder" description="Reads books in place" icon="folder" testid="add-folder" onclick={go(() => commands.execute('library.addFolder'))} />
  {#if !paired()}
    <ListRow label="Pair with a Quire Server" description="One library on every device" icon="cloud" testid="add-pair" onclick={go(openSync)} />
  {/if}
  {#if lib.folders.length}
    <h3 class="m-caps label">Folders Quire checks</h3>
    {#each lib.folders as f (f)}
      <ListRow label={folderName(f)} icon="folder" testid="watched-folder">
        {#snippet trailing()}<IconButton icon="close" label="Stop checking {folderName(f)}" size="row" onclick={() => void removeFolder(f)} />{/snippet}
      </ListRow>
    {/each}
  {/if}
</div>

<style>
  .add { padding-bottom: 8px; }
  .label { margin: 12px 0 0; padding: 8px var(--gutter) 4px; }
</style>
