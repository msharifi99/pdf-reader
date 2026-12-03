<script lang="ts">
  import { tick } from 'svelte';
  // Pairing (DESIGN.md §5.7, PRD stories 1–2): server address, the one-time code from the server's web page, and a
  // name for this device. The same core command as the desktop (`syncPair`).
  import { Button } from '../../ui';
  import Icon from '../../ui/Icon.svelte';
  import { core } from '../../core/core';
  import { sync } from '../../sync/sync.svelte';
  import { settings } from '../../stores/settings.svelte';
  import { platform, haptic } from '../../platform';
  import { useSearch } from '../../settings/search.svelte';
  import Field from '../settings/Field.svelte';
  import CodeInput from './CodeInput.svelte';
  import { applyMobileDefaults, deviceModel, nativeDeviceModel } from './defaults';
  import { host } from './status';
  import { prefill, acceptPairLink } from './pairPrefill.svelte';
  import { canScan, scanQr, scanner, cancelScanning } from './scanner.svelte';

  const search = useSearch();
  const device = platform.form === 'tablet' ? 'tablet' : 'phone';
  // svelte-ignore state_referenced_locally (prefilled once)
  let server = $state(settings.value.mobile.lastServer || host(sync.status?.serverUrl));
  let code = $state('');
  const guessed = deviceModel() ?? (device === 'tablet' ? 'My tablet' : 'My phone');
  let name = $state(guessed);
  // the native name replaces the user-agent guess unless the user already typed one
  void nativeDeviceModel().then((m) => m && name === guessed && (name = m));
  let pairing = $state(false);
  let error = $state('');
  let scanNote = $state('');
  let form: HTMLFormElement | undefined = $state();
  const scannable = canScan();

  // A pairing link or scan fills the form and puts focus on Pair; it never pairs by itself.
  $effect(() => {
    const link = prefill.link;
    if (!link) return;
    prefill.link = null;
    server = link.server;
    code = link.code;
    error = scanNote = '';
    void tick().then(() => form?.querySelector<HTMLElement>('[data-testid="pair-submit"]')?.focus());
  });

  /** Move the overlay to <body>: a pushed screen may be transformed, which would break `position: fixed`. */
  function toBody(node: HTMLElement) {
    document.body.appendChild(node);
    return { destroy: () => node.remove() };
  }

  async function scan() {
    scanNote = '';
    try {
      const r = await scanQr();
      if (!r) return;
      if ('denied' in r) scanNote = 'Quire needs the camera to scan. Allow it in Android settings, or type the code instead.';
      else scanNote = acceptPairLink(r.text) ?? '';
    } catch {
      scanNote = 'Couldn’t open the camera. Type the code instead.';
    }
  }

  const ready = $derived(server.trim().length > 2 && code.length === 8 && name.trim().length > 0);

  /** The server's error, in the words of DESIGN.md §5.7. */
  function explain(err: unknown, addr: string): string {
    const o = (err ?? {}) as { code?: unknown; message?: unknown; status?: unknown };
    const text = `${String(o.code ?? '')} ${String(o.message ?? err ?? '')}`.toLowerCase();
    if (/rate|too many|429/.test(text)) return 'Too many tries. Wait a minute.';
    if (/bad_code|code|401|unauthori[sz]ed|expired/.test(text)) return 'That code didn’t work. Codes last 10 minutes; get a new one.';
    if (/offline|network|connect|resolve|dns|timed? ?out|unreachable|refused|tls|certificate/.test(text)) return `Can’t reach ${host(addr)}. Check the address and your connection.`;
    return String(o.message ?? 'Something went wrong. Try again.');
  }

  async function pair() {
    if (!ready || pairing) return;
    error = '';
    pairing = true;
    const addr = /^[a-z]+:\/\//i.test(server.trim()) ? server.trim() : `https://${server.trim()}`;
    try {
      settings.update('mobile', (m) => ({ ...m, lastServer: host(addr) }));
      await applyMobileDefaults(); // before the first sync, so it doesn't download everything (PRD D10)
      sync.status = await core.syncPair(addr, null, code, name.trim());
      haptic('confirm');
      code = '';
    } catch (err) {
      error = explain(err, addr);
      haptic('reject');
    } finally {
      pairing = false;
    }
  }
</script>

{#if scanner.active}
  <div class="scan-overlay" use:toBody data-testid="scan-overlay">
    <div class="top"><Button variant="ghost" icon="close" onclick={cancelScanning} data-testid="scan-cancel">Cancel</Button></div>
    <div class="frame" aria-hidden="true"></div>
    <p class="aim">Point the camera at the QR code on your server’s Devices page.</p>
  </div>
{/if}

<form class="pair" bind:this={form} onsubmit={(e) => (e.preventDefault(), void pair())} data-testid="sync-pair" data-always hidden={!search.matches('pair sync server code device quire')}>
  <div class="intro">
    <div class="art"><Icon name="devices" size={28} /></div>
    <h2>One library on every device</h2>
    <p>Pair this {device} with your Quire Server to see every book, and to keep your place, highlights and notes in step with your other devices. Reading never needs the network.</p>
  </div>
  {#if scannable}
    <div class="f scan">
      <Button variant="subtle" size="lg" full icon="qr" type="button" onclick={scan} data-testid="pair-scan">Scan QR code</Button>
      {#if scanNote}<p class="error" role="alert" data-testid="pair-scan-note"><Icon name="warning" size={16} />{scanNote}</p>{/if}
    </div>
  {/if}
  <div class="f">
    <Field label="Server" icon="globe" bind:value={server} placeholder="quire.example.com" inputmode="url" autocapitalize="off" autocomplete="url" spellcheck={false} enterkeyhint="next" testid="pair-server" />
  </div>
  <div class="f">
    <span class="label" id="code-label">Pairing code</span>
    <CodeInput bind:value={code} invalid={!!error} onenter={() => void pair()} />
    {#if error}
      <p class="error" role="alert" data-testid="pair-error"><Icon name="warning" size={16} />{error}</p>
    {:else}
      <p class="hint">In the server’s web page, open Devices › Pair a device. Codes last 10 minutes.</p>
    {/if}
  </div>
  <div class="f">
    <Field label="Name this {device}" bind:value={name} autocomplete="off" enterkeyhint="go" testid="pair-name" />
  </div>
  <div class="cta">
    <Button variant="primary" size="lg" full type="submit" loading={pairing} disabled={!ready} data-testid="pair-submit">
      {pairing ? 'Pairing…' : `Pair this ${device}`}
    </Button>
  </div>
</form>

<style>
  /* the camera sits behind a transparent webview while scanning: paint nothing but the overlay */
  :global(html[data-scanning]), :global(html[data-scanning] body) { background: transparent !important; }
  :global(html[data-scanning] body *) { visibility: hidden !important; }
  :global(html[data-scanning] .scan-overlay), :global(html[data-scanning] .scan-overlay *) { visibility: visible !important; }
  :global(.scan-overlay) { position: fixed; inset: 0; z-index: 2000; display: grid; grid-template-rows: auto 1fr auto; justify-items: center; color: #fff; }
  :global(.scan-overlay .top) { justify-self: stretch; padding: calc(var(--inset-top, 0px) + 8px) 8px 24px; background: linear-gradient(rgba(0, 0, 0, 0.6), transparent); }
  :global(.scan-overlay .top .btn) { color: #fff !important; }
  :global(.scan-overlay .frame) { align-self: center; width: min(70vw, 320px); aspect-ratio: 1; border: 3px solid rgba(255, 255, 255, 0.9); border-radius: 20px; box-shadow: 0 0 0 100vmax rgba(0, 0, 0, 0.35); }
  :global(.scan-overlay .aim) { margin: 0; justify-self: stretch; padding: 24px 24px calc(var(--inset-bottom, 0px) + 32px); text-align: center; font-size: var(--text-md); background: linear-gradient(transparent, rgba(0, 0, 0, 0.6)); }
  .pair[hidden] { display: none; }
  .intro { padding: var(--space-2) 0 var(--space-6); }
  .art { display: grid; place-items: center; width: 56px; height: 56px; margin-bottom: var(--space-4); border-radius: 16px; background: var(--accent-soft); color: var(--accent); }
  h2 { margin: 0; font-family: var(--font-display); font-size: 24px; font-weight: 600; line-height: 1.2; letter-spacing: -0.01em; }
  .intro p { margin: var(--space-2) 0 0; font-size: var(--text-md); line-height: 1.5; color: var(--muted); max-width: 60ch; }
  .f { padding-bottom: var(--space-5); }
  .label { display: block; margin-bottom: var(--space-2); font-size: var(--text-md); font-weight: 500; }
  .hint, .error { margin: 6px 0 0; font-size: var(--text-xs); line-height: 1.45; color: var(--muted); }
  .error { display: flex; align-items: flex-start; gap: 6px; font-size: var(--text-sm); color: var(--text); }
  .error :global(svg) { flex: none; margin-top: 1px; color: var(--danger); }
  .cta { padding-top: var(--space-1); }
  :global(html[data-form='tablet']:not([data-window='compact'])) .pair { max-width: 480px; }
</style>
