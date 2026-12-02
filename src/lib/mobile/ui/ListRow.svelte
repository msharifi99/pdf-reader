<script lang="ts">
  // List row (DESIGN.md §4 ActionList): 56 one-line, 72 with a description. A 20 icon at the gutter, 16 gap,
  // label --text-md; trailing value, chevron, or any control (a Switch). Destructive rows: --danger.
  import type { Snippet } from 'svelte';
  import Icon from '../../ui/Icon.svelte';
  import type { IconName } from '../../ui/icons';

  interface Props {
    label: string;
    description?: string;
    icon?: IconName;
    /** Trailing text (--text-sm muted), e.g. "Fiction, Classics" or a count. */
    value?: string;
    chevron?: boolean;
    danger?: boolean;
    /** Current item in a master list (tablet settings): --selected + the accent pill. */
    selected?: boolean;
    disabled?: boolean;
    /** Makes the row a button. Without it the row is static (put a control in `trailing`). */
    onclick?: (e: MouseEvent) => void;
    /** Leading slot instead of `icon` (a cover, a colour dot). */
    leading?: Snippet;
    /** Trailing slot (a Switch, a check). */
    trailing?: Snippet;
    testid?: string;
  }
  let { label, description, icon, value, chevron = false, danger = false, selected = false, disabled = false, onclick, leading, trailing, testid }: Props = $props();
</script>

{#snippet inner()}
  {#if leading}{@render leading()}{:else if icon}<Icon name={icon} size={20} class="lead" />{/if}
  <span class="text">
    <span class="label">{label}</span>
    {#if description}<span class="desc">{description}</span>{/if}
  </span>
  {#if value}<span class="value">{value}</span>{/if}
  {#if trailing}{@render trailing()}{/if}
  {#if chevron}<Icon name="chevron-right" size={20} class="chev" />{/if}
{/snippet}

{#if onclick}
  <button class="row" class:two={!!description} class:danger class:selected {disabled} aria-current={selected || undefined} data-testid={testid} {onclick}>
    {@render inner()}
  </button>
{:else}
  <div class="row" class:two={!!description} class:danger class:selected data-testid={testid}>{@render inner()}</div>
{/if}

<style>
  .row {
    position: relative;
    width: 100%;
    min-height: var(--row-1);
    padding: var(--space-2) var(--gutter);
    display: flex;
    align-items: center;
    gap: 16px;
    text-align: left;
    color: var(--text);
    font-size: var(--text-md);
    isolation: isolate;
  }
  .two { min-height: var(--row-2); }
  button.row::before {
    content: '';
    position: absolute;
    inset: 0 8px;
    border-radius: var(--radius-sm);
    background: var(--pressed);
    opacity: 0;
    transition: opacity 120ms var(--ease-out);
    z-index: -1;
  }
  button.row:active:not(:disabled)::before { opacity: 1; transition-duration: var(--dur-press); }
  button.row:disabled { opacity: 0.45; }
  .selected::before { opacity: 1 !important; background: var(--selected) !important; }
  .selected::after {
    content: '';
    position: absolute;
    left: 8px;
    top: 50%;
    width: 3px;
    height: 20px;
    margin-top: -10px;
    border-radius: 2px;
    background: var(--accent);
  }
  .row > :global(.lead) { color: var(--muted); }
  .text { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; line-height: 1.35; }
  .label { overflow: hidden; text-overflow: ellipsis; }
  .desc { font-size: var(--text-sm); color: var(--muted); }
  .value { flex: none; max-width: 50%; font-size: var(--text-sm); color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .row > :global(.chev) { color: var(--faint); }
  .danger, .danger > :global(.lead) { color: var(--danger); }
  @media (hover: hover) and (pointer: fine) {
    button.row:hover:not(:disabled)::before { opacity: 0.6; }
  }
</style>
