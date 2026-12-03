<script lang="ts">
  // Pairing code (DESIGN.md §5.7): 8 single-character boxes in two groups of 4. One real input sits over the boxes,
  // so typing, paste (fills all), backspace and the IME behave natively; the boxes only draw its value.
  // Upper case; characters the server never uses (0 O 1 I L U) are still accepted and sent as typed (it normalises).

  let { value = $bindable(''), invalid = false, onenter }: { value?: string; invalid?: boolean; onenter?: () => void } = $props();
  let focused = $state(false);

  const clean = (v: string) => v.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 8);
  function oninput(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    value = clean(input.value);
    input.value = value;
  }
  const cells = $derived(Array.from({ length: 8 }, (_, i) => value[i] ?? ''));
  const cur = $derived(Math.min(value.length, 7));
</script>

<div class="code" class:invalid>
  <input
    type="text"
    {value}
    {oninput}
    onfocus={() => (focused = true)}
    onblur={() => (focused = false)}
    onkeydown={(e) => e.key === 'Enter' && onenter?.()}
    maxlength="9"
    autocomplete="one-time-code"
    autocapitalize="characters"
    autocorrect="off"
    spellcheck="false"
    enterkeyhint="go"
    aria-label="Pairing code, 8 characters"
    aria-invalid={invalid || undefined}
    data-testid="pair-code"
  />
  <div class="cells" aria-hidden="true">
    {#each cells as c, i (i)}
      {#if i === 4}<i></i>{/if}
      <span class:cur={focused && i === cur && !(value.length === 8 && i === 7 && c)} class:filled={!!c}>{c}</span>
    {/each}
  </div>
</div>

<style>
  .code { position: relative; }
  input {
    position: absolute;
    inset: 0;
    width: 100%;
    opacity: 0;
    font-size: 16px; /* no IME zoom */
    caret-color: transparent;
    z-index: 1;
  }
  .cells { display: flex; align-items: center; gap: 6px; }
  span {
    flex: 1 1 0; /* fill the field width on a phone, like the inputs above and below */
    max-width: 52px;
    min-width: 0;
    height: 52px;
    border-radius: var(--radius-sm);
    background: var(--surface-2);
    border: 1px solid var(--border-soft);
    display: grid;
    place-items: center;
    font-family: var(--font-mono);
    font-size: 22px;
    font-weight: 500;
    color: var(--text);
    transition: border-color var(--dur-fast) var(--ease-out), box-shadow var(--dur-fast) var(--ease-out);
  }
  span.cur { border-color: var(--accent); box-shadow: 0 0 0 1px var(--accent); }
  span.cur:not(.filled)::after { content: ''; width: 2px; height: 24px; background: var(--accent); animation: blink 1s steps(1) infinite; }
  @keyframes blink { 50% { opacity: 0; } }
  @media (prefers-reduced-motion: reduce) { span.cur::after { animation: none; } }
  i { flex: none; width: 10px; height: 2px; margin: 0 2px; background: var(--border-strong); }
  .invalid span { border-color: color-mix(in oklab, var(--danger) 55%, var(--border-soft)); }
</style>
