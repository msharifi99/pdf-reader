<script lang="ts" module>
  import type { IconName } from '../../ui/icons';
  export interface RailItem {
    id: string;
    label: string;
    icon: IconName;
    /** A small dot on the icon (green after a sync that brought changes, red on error). */
    dot?: 'success' | 'danger' | null;
    /** Muted icon colour override (sync error = danger). */
    tone?: 'danger';
  }
</script>

<script lang="ts">
  // Tablet navigation rail (DESIGN.md §3.3): 80 wide, the app mark, the destinations, and a footer (sync status, Settings).
  import type { Snippet } from 'svelte';
  import Icon from '../../ui/Icon.svelte';

  interface Props {
    items: RailItem[];
    /** Items pinned to the bottom. */
    footer?: RailItem[];
    current: string;
    onselect: (id: string) => void;
    extra?: Snippet;
  }
  let { items, footer = [], current, onselect, extra }: Props = $props();
</script>

{#snippet item(it: RailItem)}
  <button
    class:on={it.id === current}
    class:danger={it.tone === 'danger'}
    aria-current={it.id === current ? 'page' : undefined}
    data-testid="rail-{it.id}"
    onclick={() => onselect(it.id)}
  >
    <span class="pill"><Icon name={it.icon} size={24} />{#if it.dot}<span class="dot {it.dot}"></span>{/if}</span>
    <span class="label">{it.label}</span>
  </button>
{/snippet}

<nav class="rail" aria-label="Main" data-testid="nav-rail">
  <svg class="mark" viewBox="0 0 36 36" aria-hidden="true">
    <rect width="36" height="36" rx="9" fill="var(--accent)" />
    <path d="M11 10.5h11.5a2.5 2.5 0 0 1 2.5 2.5v9.5L20 26.5H11a1 1 0 0 1-1-1v-14a1 1 0 0 1 1-1z" fill="none" stroke="var(--on-accent)" stroke-width="2" stroke-linejoin="round" />
    <path d="M19.5 22.5l5 4" stroke="var(--on-accent)" stroke-width="2" stroke-linecap="round" />
  </svg>
  {#each items as it (it.id)}{@render item(it)}{/each}
  <span class="sp"></span>
  {@render extra?.()}
  {#each footer as it (it.id)}{@render item(it)}{/each}
</nav>

<style>
  .rail {
    flex: none;
    width: calc(var(--rail-w) + var(--inset-left));
    height: 100%;
    padding: calc(var(--inset-top) + 20px) 0 calc(var(--inset-bottom) + 16px) var(--inset-left);
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 6px;
    background: var(--bg);
    border-right: 1px solid var(--border-soft);
  }
  .mark { width: 36px; height: 36px; margin-bottom: 18px; flex: none; }
  .sp { flex: 1; }
  button {
    width: 72px;
    min-height: var(--touch);
    padding: 4px 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 4px;
    color: var(--muted);
    font-size: var(--text-xs);
    font-weight: 500;
  }
  .pill {
    position: relative;
    width: 56px;
    height: 32px;
    border-radius: 16px;
    display: grid;
    place-items: center;
    transition: background-color var(--dur-fast) var(--ease-out);
  }
  button:active .pill { background: var(--pressed); }
  .on { color: var(--text); }
  .on .pill, .on:active .pill { background: var(--accent-soft); }
  .danger .pill { color: var(--danger); }
  .dot { position: absolute; top: 2px; right: 13px; width: 8px; height: 8px; border-radius: 50%; }
  .dot.success { background: var(--success); }
  .dot.danger { background: var(--danger); }
  @media (hover: hover) and (pointer: fine) {
    button:hover:not(.on) .pill { background: var(--hover); }
  }
</style>
