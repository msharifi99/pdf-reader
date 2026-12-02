<script lang="ts" generics="T extends string">
  // A settings row whose value is one of a list: shows the current choice, opens an action sheet of the options.
  import { ActionSheet } from '../ui';
  import Row from './Row.svelte';

  interface Props {
    label: string;
    description?: string;
    keywords?: string;
    options: { value: T; label: string }[];
    value: T;
    onchange: (v: T) => void;
    testid?: string;
  }
  let { label, description, keywords, options, value, onchange, testid }: Props = $props();
  let open = $state(false);
  const current = $derived(options.find((o) => o.value === value)?.label ?? '');
</script>

<Row {label} {description} {keywords} value={current} {testid} onclick={() => (open = true)} />
<ActionSheet
  bind:open
  title={label}
  testid={testid ? `${testid}-sheet` : undefined}
  items={options.map((o) => ({ id: o.value, label: o.label, checked: o.value === value, onselect: () => onchange(o.value) }))}
/>
