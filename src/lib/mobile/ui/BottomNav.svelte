<script lang="ts">
  // Phone bottom navigation (DESIGN.md §3.2, §4): 64 + --inset-bottom, three destinations, slides away on scroll down.
  import Icon from '../../ui/Icon.svelte';
  import type { IconName } from '../../ui/icons';

  interface Item {
    id: string;
    label: string;
    icon: IconName;
  }
  interface Props {
    items: Item[];
    current: string;
    onselect: (id: string) => void;
    hidden?: boolean;
  }
  let { items, current, onselect, hidden = false }: Props = $props();
</script>

<nav class="bottomnav" class:hidden aria-label="Main" data-testid="bottom-nav" inert={hidden}>
  {#each items as it (it.id)}
    <button
      class:on={it.id === current}
      aria-current={it.id === current ? 'page' : undefined}
      data-testid="nav-{it.id}"
      onclick={() => onselect(it.id)}
    >
      <span class="pill"><Icon name={it.icon} size={24} /></span>
      <span class="label">{it.label}</span>
    </button>
  {/each}
</nav>

<style>
  .bottomnav {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    z-index: var(--z-chrome);
    height: calc(var(--bottomnav-h) + var(--inset-bottom));
    padding: 0 var(--inset-right) var(--inset-bottom) var(--inset-left);
    display: flex;
    background: var(--chrome-bg-over);
    border-top: 1px solid var(--border-soft);
    -webkit-backdrop-filter: blur(20px);
    backdrop-filter: blur(20px);
    transition: transform 200ms var(--ease-out);
  }
  .hidden { transform: translateY(100%); }
  button {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 4px;
    color: var(--muted);
    font-size: var(--text-xs);
    font-weight: 500;
  }
  .pill {
    width: 56px;
    height: 30px;
    border-radius: 15px;
    display: grid;
    place-items: center;
    transition: background-color var(--dur-fast) var(--ease-out);
  }
  button:active .pill { background: var(--pressed); }
  .on { color: var(--text); }
  .on .pill, .on:active .pill { background: var(--accent-soft); }
  @media (prefers-reduced-motion: reduce) { .bottomnav { transition: none; } }
</style>
