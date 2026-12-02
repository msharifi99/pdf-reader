<script lang="ts">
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

<form class="pair" onsubmit={(e) => (e.preventDefault(), void pair())} data-testid="sync-pair" data-always hidden={!search.matches('pair sync server code device quire')}>
  <div class="intro">
    <div class="art"><Icon name="devices" size={28} /></div>
    <h2>One library on every device</h2>
    <p>Pair this {device} with your Quire Server to see every book, and to keep your place, highlights and notes in step with your other devices. Reading never needs the network.</p>
  </div>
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
