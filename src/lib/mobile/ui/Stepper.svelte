<script lang="ts">
  // Stepper (DESIGN.md §4): − / value / +, 40 tall, cells 52 wide, hairline separators. Holding repeats every 120 ms.
  import Icon from '../../ui/Icon.svelte';
  import { haptic } from '../../platform';

  interface Props {
    value: number;
    min?: number;
    max?: number;
    step?: number;
    /** Accessible name ("Text size"). */
    label: string;
    /** What the middle cell shows (default: the number). */
    format?: (v: number) => string;
    onchange?: (v: number) => void;
    testid?: string;
  }
  let { value = $bindable(), min = -Infinity, max = Infinity, step = 1, label, format = (v) => String(v), onchange, testid = 'stepper' }: Props = $props();

  let timer: ReturnType<typeof setTimeout> | undefined;
  let repeated = false;
  function bump(dir: 1 | -1): boolean {
    const next = Math.min(max, Math.max(min, +(value + dir * step).toFixed(6)));
    if (next === value) return false;
    value = next;
    haptic('tick');
    onchange?.(next);
    return true;
  }
  function press(dir: 1 | -1) {
    stop();
    repeated = false;
    timer = setTimeout(function again() {
      repeated = true;
      if (bump(dir)) timer = setTimeout(again, 120);
    }, 450);
  }
  const stop = () => clearTimeout(timer);
  // a hold already stepped; the click that ends it must not step once more
  const click = (dir: 1 | -1) => (repeated ? (repeated = false) : bump(dir));
</script>

<div class="stepper" role="group" aria-label={label} data-testid={testid}>
  <button aria-label="Decrease" disabled={value <= min} onclick={() => click(-1)} onpointerdown={() => press(-1)} onpointerup={stop} onpointerleave={stop} onpointercancel={stop}>
    <Icon name="minus" size={20} />
  </button>
  <output aria-live="polite">{format(value)}</output>
  <button aria-label="Increase" disabled={value >= max} onclick={() => click(1)} onpointerdown={() => press(1)} onpointerup={stop} onpointerleave={stop} onpointercancel={stop}>
    <Icon name="plus" size={20} />
  </button>
</div>

<style>
  .stepper {
    display: inline-flex;
    height: var(--control-md);
    border-radius: var(--radius-md);
    background: var(--surface-2);
    border: 1px solid var(--border-soft);
    overflow: hidden;
  }
  button, output { width: 52px; display: grid; place-items: center; }
  button { color: var(--text); }
  button:active:not(:disabled) { background: var(--pressed); }
  button:disabled { color: var(--faint); }
  output { font-size: var(--text-md); font-weight: 500; font-variant-numeric: tabular-nums; border-inline: 1px solid var(--border-soft); }
</style>
