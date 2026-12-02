<script lang="ts">
  // A touch text field (DESIGN.md §2.2: 48 tall, radius 12, --surface-2, 16 text so the IME never zooms).
  import type { HTMLInputAttributes } from 'svelte/elements';
  import Icon from '../../ui/Icon.svelte';
  import type { IconName } from '../../ui/icons';

  interface Props extends Omit<HTMLInputAttributes, 'value'> {
    value?: string;
    /** accessible name; shown above the field unless `hideLabel` */
    label: string;
    hideLabel?: boolean;
    icon?: IconName;
    hint?: string;
    /** a clear button while there is text */
    clearable?: boolean;
    input?: HTMLInputElement;
    testid?: string;
  }
  let { value = $bindable(''), label, hideLabel = false, icon, hint, clearable = false, input = $bindable(), testid, ...rest }: Props = $props();
</script>

<label class="wrap">
  <span class="label" class:sr-only={hideLabel}>{label}</span>
  <span class="field">
    {#if icon}<Icon name={icon} size={20} />{/if}
    <input bind:this={input} bind:value data-testid={testid} {...rest} />
    {#if clearable && value}
      <button type="button" class="clear" aria-label="Clear" onclick={() => ((value = ''), input?.focus())}><Icon name="close" size={18} /></button>
    {/if}
  </span>
  {#if hint}<span class="hint">{hint}</span>{/if}
</label>

<style>
  .wrap { display: flex; flex-direction: column; }
  .label { margin-bottom: var(--space-2); font-size: var(--text-md); font-weight: 500; color: var(--text); }
  .field {
    display: flex;
    align-items: center;
    gap: 10px;
    height: var(--control-lg);
    padding: 0 4px 0 14px;
    border-radius: var(--radius-md);
    background: var(--surface-2);
    border: 1px solid var(--border-soft);
    color: var(--muted);
    transition: border-color var(--dur-fast) var(--ease-out), box-shadow var(--dur-fast) var(--ease-out);
  }
  .field:focus-within { border-color: var(--border-strong); box-shadow: inset 0 -2px 0 var(--accent); }
  input {
    flex: 1;
    min-width: 0;
    height: 100%;
    padding: 0;
    border: 0;
    background: none;
    outline: none;
    font: inherit;
    font-size: var(--text-md);
    color: var(--text);
  }
  input::placeholder { color: var(--faint); }
  input::-webkit-search-cancel-button { display: none; }
  .clear { display: grid; place-items: center; width: 40px; height: 40px; border-radius: 50%; color: var(--muted); }
  .clear:active { background: var(--pressed); }
  .hint { margin-top: 6px; font-size: var(--text-xs); line-height: 1.45; color: var(--muted); }
</style>
