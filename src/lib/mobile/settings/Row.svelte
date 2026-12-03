<script lang="ts">
  // One settings row (DESIGN.md §5.6): label 16 + description 14 muted on the left, the control on the right.
  // `block` puts the control under the text when the row is narrower than 520 dp (phones, and a portrait tablet's
  // detail pane, where a segmented control beside the label squeezed it to four lines); wider rows keep it on the right.
  // With `onclick` the whole row is a button (pickers, navigation) and shows `value` + a chevron.
  // Rows hide themselves while a settings search doesn't match them (the desktop SettingsSearch context).
  import type { Snippet } from 'svelte';
  import Icon from '../../ui/Icon.svelte';
  import type { IconName } from '../../ui/icons';
  import { useSearch } from '../../settings/search.svelte';

  interface Props {
    label: string;
    description?: string;
    /** extra search terms */
    keywords?: string;
    icon?: IconName;
    value?: string;
    block?: boolean;
    danger?: boolean;
    disabled?: boolean;
    onclick?: () => void;
    testid?: string;
    children?: Snippet;
  }
  let { label, description, keywords, icon, value, block = false, danger = false, disabled = false, onclick, testid, children }: Props = $props();
  const search = useSearch();
  const visible = $derived(search.matches(label, description, keywords));
</script>

{#snippet text()}
  {#if icon}<Icon name={icon} size={20} class="lead" />{/if}
  <span class="text">
    <span class="label">{label}</span>
    {#if description}<span class="desc">{description}</span>{/if}
  </span>
{/snippet}

{#if onclick}
  <button class="m-row press" class:danger hidden={!visible} {disabled} data-setting={label} data-testid={testid} {onclick}>
    {@render text()}
    {#if value}<span class="value">{value}</span>{/if}
    {#if children}{@render children()}{:else if !danger}<Icon name="chevron-right" size={20} class="chev" />{/if}
  </button>
{:else}
  <div class="m-row" class:block hidden={!visible} data-setting={label} data-testid={testid}>
    {@render text()}
    {#if value}<span class="value">{value}</span>{/if}
    {#if children}<div class="control">{@render children()}</div>{/if}
  </div>
{/if}

<style>
  .m-row {
    position: relative;
    display: flex;
    align-items: center;
    gap: var(--space-4);
    width: 100%;
    min-height: var(--row-2);
    padding: var(--space-2-5) 0;
    text-align: left;
    color: var(--text);
    isolation: isolate;
  }
  .m-row[hidden] { display: none; }
  :global(html[data-form='tablet']:not([data-window='compact'])) .m-row { gap: var(--space-6); border-bottom: 1px solid var(--border-soft); }
  :global(html[data-form='tablet']:not([data-window='compact'])) .m-row:last-child { border-bottom: 0; }
  .block { flex-wrap: wrap; row-gap: var(--space-3); container-type: inline-size; }
  @container (max-width: 519px) {
    .block > .control { flex: 1 0 100%; padding-bottom: var(--space-1-5); }
    .block > .control > :global(*) { width: 100%; }
  }
  .text { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
  .label { font-size: var(--text-md); line-height: 1.35; }
  .desc { font-size: var(--text-sm); line-height: 1.4; color: var(--muted); }
  .value { flex: none; max-width: 45%; font-size: var(--text-sm); color: var(--muted); text-align: right; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .control { flex: none; display: flex; align-items: center; gap: var(--space-2); }
  .m-row > :global(.lead) { flex: none; color: var(--muted); }
  .m-row > :global(.chev) { flex: none; color: var(--faint); margin-right: -4px; }
  .danger, .danger > :global(.lead) { color: var(--danger); }
  .danger .label { font-weight: 500; }
  /* press shape: full width, radius 8, reaching 8 past the text (§4) */
  .press::before {
    content: '';
    position: absolute;
    inset: 0 calc(var(--space-2) * -1);
    border-radius: var(--radius-sm);
    background: var(--pressed);
    opacity: 0;
    transition: opacity 120ms var(--ease-out);
    z-index: -1;
  }
  .press:active:not(:disabled)::before { opacity: 1; transition-duration: var(--dur-press); }
  .press:disabled { opacity: 0.45; }
  @media (hover: hover) and (pointer: fine) {
    .press:hover:not(:disabled)::before { opacity: 0.6; }
  }
</style>
