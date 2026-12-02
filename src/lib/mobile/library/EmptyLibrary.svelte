<script lang="ts">
  // Empty library (DESIGN.md §5.1.5, mockup phone-library-empty-dark): three blank covers, "Bring your books", Import
  // books / Add a folder, and the pairing link. While a picked folder's first scan runs: "Looking for books…".
  import { commands } from '../../commands';
  import { Button, Icon } from '../../ui';
  import { lib } from '../../library/library.svelte';
  import { paired } from '../../sync/sync.svelte';
  import { openSync } from '../nav.svelte';
  import { device } from './state.svelte';
</script>

<div class="empty" data-testid="library-empty">
  <div class="art" aria-hidden="true">
    <span class="c l"></span><span class="c r"></span><span class="c m"><Icon name="plus" size={28} /></span>
  </div>
  {#if lib.ingest}
    <h2>Looking for books…</h2>
    <p class="tabular">{lib.ingest.done} found so far</p>
  {:else}
    <h2>Bring your books</h2>
    <p>
      {#if paired()}Your Quire library is empty. Add books here or on any device and they’ll appear everywhere.
      {:else}Import PDFs, EPUBs and comics from this {device()}, or choose a folder that Quire checks each time you open it.{/if}
    </p>
    <div class="buttons">
      <Button variant="primary" size="lg" icon="import" full onclick={() => commands.execute('library.import')} data-testid="empty-import">Import books</Button>
      <Button variant="secondary" size="lg" icon="folder" full onclick={() => commands.execute('library.addFolder')} data-testid="empty-folder">Add a folder</Button>
    </div>
    {#if !paired()}
      <p class="pair">Have a Quire Server? <button type="button" class="link" onclick={() => openSync()}>Pair this {device()}</button></p>
    {/if}
  {/if}
</div>

<style>
  .empty {
    display: flex;
    flex-direction: column;
    align-items: center;
    text-align: center;
    padding: 0 calc(var(--gutter) + 16px);
    margin: max(48px, calc(30vh - 160px)) auto 48px;
    max-width: 420px;
  }
  .art { position: relative; width: 140px; height: 110px; margin-bottom: 36px; }
  .c {
    position: absolute;
    top: 6px;
    left: 38px;
    width: 64px;
    height: 96px;
    border-radius: 8px;
    background: var(--surface-2);
    box-shadow: 0 0 0 1px var(--border), var(--shadow-2);
  }
  .l { rotate: -9deg; translate: -34px 4px; }
  .r { rotate: 8deg; translate: 34px 4px; }
  .m { top: 0; display: grid; place-items: center; background: var(--surface); color: var(--accent); box-shadow: 0 0 0 1px var(--border-strong), var(--shadow-3); }
  h2 { margin: 0; font-family: var(--font-display); font-size: var(--text-3xl); font-weight: 600; line-height: 1.15; letter-spacing: -0.015em; }
  p { margin: 14px 0 0; max-width: 340px; font-size: var(--text-md); line-height: 1.5; color: var(--muted); }
  .buttons { display: flex; flex-direction: column; gap: 10px; width: 100%; max-width: 360px; margin-top: 32px; }
  .pair { margin-top: 28px; font-size: var(--text-sm); }
  .link { color: var(--accent); font-weight: 600; padding: 12px 2px; margin: -12px 0; }
</style>
