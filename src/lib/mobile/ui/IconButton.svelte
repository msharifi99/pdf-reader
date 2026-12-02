<script lang="ts">
  // Touch icon button (DESIGN.md §2.2): a 48 × 48 hit area, a 24 icon in bars (20 in rows), a 40 circle pressed state.
  import type { HTMLButtonAttributes } from 'svelte/elements';
  import Icon from '../../ui/Icon.svelte';
  import type { IconName } from '../../ui/icons';

  interface Props extends HTMLButtonAttributes {
    icon: IconName;
    /** Required: the aria-label (TalkBack). */
    label: string;
    /** 'bar' = 24 icon (app bars, nav), 'row' = 20 icon (rows, chips). Default 'bar'. */
    size?: 'bar' | 'row';
    /** Toggle state: aria-pressed and the accent colour. */
    pressed?: boolean;
    /** A small accent dot (a filter is active, a sync brought changes). */
    dot?: boolean;
    /** Normal text colour instead of muted. */
    strong?: boolean;
  }
  let { icon, label, size = 'bar', pressed, dot = false, strong = false, type = 'button', class: cls = '', ...rest }: Props = $props();
</script>

<button {type} class="mib {cls}" class:strong aria-label={label} aria-pressed={pressed} {...rest}>
  <Icon name={icon} size={size === 'bar' ? 24 : 20} />
  {#if dot}<span class="dot" aria-hidden="true"></span>{/if}
</button>

<style>
  .mib {
    position: relative;
    flex: none;
    display: inline-grid;
    place-items: center;
    width: var(--touch);
    height: var(--touch);
    border-radius: var(--radius-full);
    color: var(--muted);
    isolation: isolate;
  }
  .mib::before {
    content: '';
    position: absolute;
    inset: 4px;
    border-radius: inherit;
    background: var(--pressed);
    opacity: 0;
    transition: opacity 120ms var(--ease-out);
    z-index: -1;
  }
  .mib:active:not(:disabled)::before { opacity: 1; transition-duration: var(--dur-press); }
  .mib:active:not(:disabled) :global(.icon) { scale: 0.94; }
  .mib:disabled { opacity: 0.4; }
  .strong { color: var(--text); }
  .mib[aria-pressed='true'] { color: var(--accent); }
  .dot {
    position: absolute;
    top: 11px;
    right: 11px;
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--accent);
  }
  @media (hover: hover) and (pointer: fine) {
    .mib:hover:not(:disabled)::before { opacity: 0.6; }
  }
</style>
