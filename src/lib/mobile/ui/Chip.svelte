<script lang="ts">
  // Chip (DESIGN.md §4): 32 tall with a 48 hit area, pill, 1 px border; selected = --accent-soft fill, no border.
  import Icon from '../../ui/Icon.svelte';
  import type { IconName } from '../../ui/icons';

  interface Props {
    label: string;
    count?: number | string;
    icon?: IconName;
    selected?: boolean;
    /** A trailing × (removable filter chip, "On this phone ×"). */
    removable?: boolean;
    /** A colour dot instead of an icon (highlight filters), e.g. 'var(--ink-yellow)'. */
    dot?: string;
    onclick?: (e: MouseEvent) => void;
    /** Only the icon or dot shows; `label` stays the accessible name (colour filters). */
    hideLabel?: boolean;
    testid?: string;
  }
  let { label, count, icon, selected = false, removable = false, dot, onclick, hideLabel = false, testid }: Props = $props();
</script>

<button class="chip" class:on={selected} class:bare={hideLabel} aria-pressed={selected} data-testid={testid} {onclick}>
  {#if dot}<span class="dot" style:background={dot}></span>{:else if icon}<Icon name={icon} size={16} />{/if}
  <span class:sr-only={hideLabel}>{label}</span>
  {#if count !== undefined}<span class="n">{count}</span>{/if}
  {#if removable}<Icon name="close" size={14} />{/if}
</button>

<style>
  .chip {
    position: relative;
    flex: none;
    height: var(--control-sm);
    padding: 0 14px;
    border-radius: var(--radius-full);
    display: inline-flex;
    align-items: center;
    gap: 6px;
    font-size: var(--text-sm);
    font-weight: 500;
    white-space: nowrap;
    color: var(--text);
    border: 1px solid var(--border);
    background: transparent;
    transition: background-color var(--dur-fast) var(--ease-out);
  }
  /* a 48 tall hit area around the 32 visible chip */
  .chip::after { content: ''; position: absolute; inset: -8px 0; }
  .chip:active { background: var(--pressed); }
  .on { background: var(--accent-soft); border-color: transparent; }
  .on:active { background: color-mix(in oklab, var(--accent) 26%, transparent); }
  .n { font-size: var(--text-xs); font-weight: 400; color: var(--muted); }
  .on .n { color: var(--text); opacity: 0.75; }
  .dot { width: 10px; height: 10px; border-radius: 50%; }
  .bare .dot { width: 14px; height: 14px; box-shadow: inset 0 0 0 1px color-mix(in oklab, var(--text) 18%, transparent); }
</style>
