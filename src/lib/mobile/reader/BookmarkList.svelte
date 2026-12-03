<script lang="ts">
  // Bookmarks (DESIGN.md §5.4.14): 72 dp rows, "Page 211" + its name or first words, the date. Tap jumps; long-press
  // offers Rename… and Delete (with Undo).
  import { ActionSheet, longpress } from '../ui';
  import { Button, Dialog, TextField } from '../../ui';
  import { passage, type Ann } from '../../annotations/model';
  import type { Annotator } from '../../annotations/controller.svelte';

  let { ctl, onpick }: { ctl: Annotator; onpick?: () => void } = $props();
  const marks = $derived(ctl.store.items.filter((a) => a.type === 'bookmark'));
  let menuFor = $state<Ann | null>(null);
  let menuOpen = $state(false);
  let renaming = $state<Ann | null>(null);
  let name = $state('');

  const date = (a: Ann) => new Date(a.createdAt as unknown as string | number).toLocaleDateString([], { month: 'short', day: 'numeric' });
  function pick(a: Ann) {
    onpick?.();
    void ctl.jump(a);
  }
  function rename() {
    if (renaming) ctl.store.update(renaming.id, { label: name.trim() || null });
    renaming = null;
  }
</script>

{#if !marks.length}
  <div class="empty" data-testid="bookmarks-empty">
    <strong>No bookmarks yet</strong>
    <span>Tap the bookmark in the top bar to mark a page.</span>
  </div>
{:else}
  <ul class="list" data-testid="bookmark-list">
    {#each marks as a (a.id)}
      <li>
        <button
          class="row"
          onclick={() => pick(a)}
          use:longpress={{ onlongpress: () => ((menuFor = a), (menuOpen = true)) }}
          data-testid="bookmark-row"
        >
          <span class="text">
            <strong>{ctl.where(a.anchor.locator).replace(/^p\. /, 'Page ')}</strong>
            <span class="words">{a.label ?? (passage(a) || ctl.chapter(a.anchor.locator))}</span>
          </span>
          <span class="date">{date(a)}</span>
        </button>
      </li>
    {/each}
  </ul>
{/if}

<ActionSheet
  bind:open={menuOpen}
  items={[
    { id: 'rename', label: 'Rename…', icon: 'edit', onselect: () => menuFor && ((name = menuFor.label ?? ''), (renaming = menuFor)) },
    { id: 'delete', label: 'Delete', icon: 'trash', danger: true, onselect: () => menuFor && ctl.remove(menuFor.id) },
  ]}
  testid="bookmark-menu"
/>

{#if renaming}
  <Dialog open title="Rename bookmark" size="sm" onclose={() => (renaming = null)}>
    <form id="bm-name" onsubmit={(e) => (e.preventDefault(), rename())}>
      <TextField label="Name" bind:value={name} autofocus placeholder={passage(renaming).slice(0, 40)} />
    </form>
    {#snippet footer()}
      <Button variant="subtle" onclick={() => (renaming = null)}>Cancel</Button>
      <Button variant="primary" type="submit" form="bm-name">Save</Button>
    {/snippet}
  </Dialog>
{/if}

<style>
  .list { list-style: none; margin: 0; padding: 8px 0; }
  .row {
    width: calc(100% - 2 * (var(--gutter) - 8px));
    margin: 0 calc(var(--gutter) - 8px);
    min-height: 72px;
    display: flex;
    align-items: center;
    gap: 16px;
    padding: 0 8px;
    text-align: left;
    border-radius: var(--radius-sm);
  }
  .row:active { background: var(--pressed); }
  .text { flex: 1; min-width: 0; display: grid; gap: 2px; }
  strong { font-size: var(--text-md); font-weight: 500; }
  .words {
    font-family: var(--font-serif, 'Literata Variable', serif);
    font-size: 15px;
    color: var(--muted);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .date { flex: none; font-size: var(--text-xs); color: var(--muted); }
  .empty { display: grid; gap: 6px; padding: 48px 24px; text-align: center; }
  .empty strong { font-family: var(--font-serif, 'Literata Variable', serif); font-size: var(--text-lg); font-weight: 600; }
  .empty span { color: var(--muted); font-size: var(--text-sm); }
</style>
